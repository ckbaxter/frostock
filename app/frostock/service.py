"""Geschäftslogik: Anlegen, Ändern, Löschen, Mengen, Umbuchen, Sync, Export und Import.

Jede schreibende Funktion läuft in genau einer Transaktion. Jede Änderung bekommt eine neue seq-Nummer, Löschungen
bleiben als Tombstone (deleted_at gesetzt). Ändern oder Löschen mit veralteter version antwortet mit version_conflict.
"""

from __future__ import annotations

import datetime as dt
import sqlite3
import uuid
from typing import Any

from pydantic import ValidationError

from . import config
from .colors import text_color_for
from .db import Database
from .dates import default_best_before
from .errors import ApiError
from .schemas import ImportFile, ImportRecord

TABLES_WITH_VERSION = ("freezer", "compartment", "category", "article", "shopping_item")


def _now() -> str:
    return dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def _new_id() -> str:
    return str(uuid.uuid4())


def _today() -> dt.date:
    return dt.date.today()


def _bump_seq(conn: sqlite3.Connection) -> int:
    row = conn.execute("UPDATE meta SET value = CAST(value AS INTEGER) + 1 WHERE key = 'seq' RETURNING value").fetchone()
    return int(row[0])


def _soon_days(conn: sqlite3.Connection) -> int:
    return int(conn.execute("SELECT value FROM settings WHERE key = 'soonDays'").fetchone()[0])


def _row(conn: sqlite3.Connection, table: str, row_id: str, include_deleted: bool = False) -> sqlite3.Row:
    row = conn.execute(f"SELECT * FROM {table} WHERE id = ?", (row_id,)).fetchone()
    if row is None or (row["deleted_at"] and not include_deleted):
        raise ApiError(404, "not_found", "Der Datensatz wurde nicht gefunden.")
    return row


def _check_version(conn: sqlite3.Connection, table: str, row: sqlite3.Row, version: int) -> None:
    if version != row["version"]:
        raise ApiError(
            409,
            "version_conflict",
            "Der Datensatz wurde inzwischen geändert.",
            current=_out(conn, table, row),
        )


def _insert(conn: sqlite3.Connection, table: str, values: dict[str, Any]) -> sqlite3.Row:
    seq = _bump_seq(conn)
    row = {"id": _new_id(), **values, "version": 1, "seq": seq, "updated_at": _now(), "deleted_at": None}
    cols = ", ".join(row)
    marks = ", ".join("?" for _ in row)
    conn.execute(f"INSERT INTO {table} ({cols}) VALUES ({marks})", list(row.values()))
    return _row(conn, table, row["id"])


def _update(conn: sqlite3.Connection, table: str, row_id: str, version: int, changes: dict[str, Any]) -> sqlite3.Row:
    row = _row(conn, table, row_id)
    _check_version(conn, table, row, version)
    seq = _bump_seq(conn)
    sets = ", ".join(f"{col} = ?" for col in changes)
    sql = f"UPDATE {table} SET {sets}{', ' if sets else ''}version = ?, seq = ?, updated_at = ? WHERE id = ?"
    conn.execute(sql, [*changes.values(), row["version"] + 1, seq, _now(), row_id])
    return _row(conn, table, row_id)


def _delete(conn: sqlite3.Connection, table: str, row_id: str, version: int) -> None:
    row = _row(conn, table, row_id)
    _check_version(conn, table, row, version)
    seq = _bump_seq(conn)
    conn.execute(
        f"UPDATE {table} SET deleted_at = ?, version = ?, seq = ?, updated_at = ? WHERE id = ?",
        (_now(), row["version"] + 1, seq, _now(), row_id),
    )


def _touch(conn: sqlite3.Connection, table: str, row_id: str) -> None:
    """Nur seq erhöhen, damit Clients die Änderung per Sync bekommen (z. B. wenn eine Kategorie entfällt)."""
    seq = _bump_seq(conn)
    conn.execute(f"UPDATE {table} SET seq = ? WHERE id = ?", (seq, row_id))


def _log(
    conn: sqlite3.Connection,
    article: sqlite3.Row,
    kind: str,
    device: str | None,
    field: str | None = None,
    delta: int | None = None,
    from_compartment: str | None = None,
    to_compartment: str | None = None,
) -> None:
    seq = _bump_seq(conn)
    conn.execute(
        "INSERT INTO movement (id, article_id, article_name, kind, field, delta, from_compartment_id, "
        "to_compartment_id, device, at, seq) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        (_new_id(), article["id"], article["name"], kind, field, delta, from_compartment, to_compartment,
         device, _now(), seq),
    )


# ---------- Serialisierung ----------

def _freezer_out(row: sqlite3.Row) -> dict:
    return _common(row, {"name": row["name"], "sortOrder": row["sort_order"]})


def _compartment_out(row: sqlite3.Row) -> dict:
    return _common(row, {"freezerId": row["freezer_id"], "number": row["number"], "label": row["label"]})


def _category_out(row: sqlite3.Row) -> dict:
    return _common(row, {"name": row["name"], "color": row["color"], "parentId": row["parent_id"],
                         "sortOrder": row["sort_order"]})


def _shopping_out(row: sqlite3.Row) -> dict:
    return _common(row, {"name": row["name"], "note": row["note"], "done": bool(row["done"])})


def _movement_out(row: sqlite3.Row) -> dict:
    return {
        "id": row["id"],
        "articleId": row["article_id"],
        "articleName": row["article_name"],
        "kind": row["kind"],
        "field": row["field"],
        "delta": row["delta"],
        "fromCompartmentId": row["from_compartment_id"],
        "toCompartmentId": row["to_compartment_id"],
        "device": row["device"],
        "at": row["at"],
        "seq": row["seq"],
    }


def _common(row: sqlite3.Row, extra: dict) -> dict:
    return {
        "id": row["id"],
        **extra,
        "version": row["version"],
        "seq": row["seq"],
        "updatedAt": row["updated_at"],
        "deletedAt": row["deleted_at"],
    }


def _display_color(categories: list[sqlite3.Row]) -> str:
    subs = [c for c in categories if c["parent_id"]]
    mains = [c for c in categories if not c["parent_id"]]
    pick = subs or mains
    return pick[0]["color"] if pick else config.DEFAULT_COLOR


def _article_out(conn: sqlite3.Connection, row: sqlite3.Row, soon: int, day: dt.date) -> dict:
    categories = conn.execute(
        "SELECT c.* FROM article_category ac JOIN category c ON c.id = ac.category_id "
        "WHERE ac.article_id = ? AND c.deleted_at IS NULL ORDER BY c.sort_order, c.name",
        (row["id"],),
    ).fetchall()
    days_left = (dt.date.fromisoformat(row["best_before"]) - day).days
    status = "expired" if days_left < 0 else ("soon" if days_left <= soon else "ok")
    color = _display_color(categories)
    return _common(row, {
        "name": row["name"],
        "packs": row["packs"],
        "grams": row["grams"],
        "portions": row["portions"],
        "frozenOn": row["frozen_on"],
        "bestBefore": row["best_before"],
        "note": row["note"],
        "compartmentId": row["compartment_id"],
        "categoryIds": [c["id"] for c in categories],
        "status": status,
        "daysLeft": days_left,
        "color": color,
        "textColor": text_color_for(color),
    })


def _out(conn: sqlite3.Connection, table: str, row: sqlite3.Row) -> dict:
    if table == "article":
        return _article_out(conn, row, _soon_days(conn), _today())
    return {
        "freezer": _freezer_out,
        "compartment": _compartment_out,
        "category": _category_out,
        "shopping_item": _shopping_out,
    }[table](row)


# ---------- Gefrierschränke ----------

def list_freezers(db: Database) -> list[dict]:
    with db.read() as conn:
        rows = conn.execute("SELECT * FROM freezer WHERE deleted_at IS NULL ORDER BY sort_order, name").fetchall()
        return [_freezer_out(r) for r in rows]


def create_freezer(db: Database, data: dict) -> dict:
    with db.tx() as conn:
        return _freezer_out(_insert(conn, "freezer", {"name": data["name"], "sort_order": data.get("sort_order", 0)}))


def update_freezer(db: Database, freezer_id: str, version: int, changes: dict) -> dict:
    with db.tx() as conn:
        return _freezer_out(_update(conn, "freezer", freezer_id, version, changes))


def delete_freezer(db: Database, freezer_id: str, version: int) -> None:
    with db.tx() as conn:
        row = _row(conn, "freezer", freezer_id)
        _check_version(conn, "freezer", row, version)
        in_use = conn.execute(
            "SELECT 1 FROM article a JOIN compartment c ON c.id = a.compartment_id "
            "WHERE c.freezer_id = ? AND a.deleted_at IS NULL AND c.deleted_at IS NULL LIMIT 1",
            (freezer_id,),
        ).fetchone()
        if in_use:
            raise ApiError(409, "in_use", "Im Gefrierschrank liegen noch Artikel. Erst umbuchen oder entnehmen.")
        for comp in conn.execute("SELECT id FROM compartment WHERE freezer_id = ? AND deleted_at IS NULL",
                                 (freezer_id,)).fetchall():
            _delete_empty_compartment(conn, comp["id"])
        _delete(conn, "freezer", freezer_id, version)


# ---------- Fächer ----------

def list_compartments(db: Database, freezer_id: str | None = None) -> list[dict]:
    with db.read() as conn:
        if freezer_id:
            rows = conn.execute("SELECT * FROM compartment WHERE deleted_at IS NULL AND freezer_id = ? "
                                "ORDER BY number", (freezer_id,)).fetchall()
        else:
            rows = conn.execute("SELECT * FROM compartment WHERE deleted_at IS NULL ORDER BY freezer_id, number").fetchall()
        return [_compartment_out(r) for r in rows]


def create_compartment(db: Database, data: dict) -> dict:
    with db.tx() as conn:
        _row(conn, "freezer", data["freezer_id"])
        _validate_number_free(conn, data["freezer_id"], data["number"])
        return _compartment_out(_insert(conn, "compartment", {
            "freezer_id": data["freezer_id"], "number": data["number"], "label": data.get("label"),
        }))


def update_compartment(db: Database, comp_id: str, version: int, changes: dict) -> dict:
    with db.tx() as conn:
        row = _row(conn, "compartment", comp_id)
        if "number" in changes and changes["number"] != row["number"]:
            _validate_number_free(conn, row["freezer_id"], changes["number"])
        return _compartment_out(_update(conn, "compartment", comp_id, version, changes))


def delete_compartment(db: Database, comp_id: str, version: int) -> None:
    with db.tx() as conn:
        row = _row(conn, "compartment", comp_id)
        _check_version(conn, "compartment", row, version)
        if _compartment_has_articles(conn, comp_id):
            raise ApiError(409, "in_use", "Im Fach liegen noch Artikel. Erst umbuchen oder entnehmen.")
        _delete(conn, "compartment", comp_id, version)


def _compartment_has_articles(conn: sqlite3.Connection, comp_id: str) -> bool:
    return conn.execute("SELECT 1 FROM article WHERE compartment_id = ? AND deleted_at IS NULL LIMIT 1",
                        (comp_id,)).fetchone() is not None


def _delete_empty_compartment(conn: sqlite3.Connection, comp_id: str) -> None:
    row = _row(conn, "compartment", comp_id)
    _delete(conn, "compartment", comp_id, row["version"])


def _validate_number_free(conn: sqlite3.Connection, freezer_id: str, number: int) -> None:
    taken = conn.execute(
        "SELECT 1 FROM compartment WHERE freezer_id = ? AND number = ? AND deleted_at IS NULL", (freezer_id, number)
    ).fetchone()
    if taken:
        raise ApiError(422, "validation_error", f"Fach {number} gibt es in diesem Gefrierschrank schon.",
                       fields=["number"])


# ---------- Kategorien ----------

def list_categories(db: Database) -> list[dict]:
    with db.read() as conn:
        rows = conn.execute("SELECT * FROM category WHERE deleted_at IS NULL "
                            "ORDER BY parent_id IS NOT NULL, sort_order, name").fetchall()
        return [_category_out(r) for r in rows]


def create_category(db: Database, data: dict) -> dict:
    with db.tx() as conn:
        _check_parent(conn, data.get("parent_id"), own_id=None, has_children=False)
        return _category_out(_insert(conn, "category", {
            "name": data["name"], "color": data["color"], "parent_id": data.get("parent_id"),
            "sort_order": data.get("sort_order", 0),
        }))


def update_category(db: Database, cat_id: str, version: int, changes: dict) -> dict:
    with db.tx() as conn:
        row = _row(conn, "category", cat_id)
        if "parent_id" in changes:
            has_children = _has_subcategories(conn, cat_id)
            _check_parent(conn, changes["parent_id"], own_id=cat_id, has_children=has_children)
        updated = _update(conn, "category", cat_id, version, changes)
        # Artikelfarben leiten sich aus den Kategorien ab, deshalb müssen betroffene Artikel neu zu den Clients
        for item in conn.execute("SELECT article_id FROM article_category WHERE category_id = ?", (cat_id,)).fetchall():
            _touch(conn, "article", item["article_id"])
        return _category_out(updated)


def delete_category(db: Database, cat_id: str, version: int) -> None:
    with db.tx() as conn:
        row = _row(conn, "category", cat_id)
        _check_version(conn, "category", row, version)
        if _has_subcategories(conn, cat_id):
            raise ApiError(409, "in_use", "Die Kategorie hat noch Unterkategorien. Erst diese löschen.")
        affected = conn.execute("SELECT article_id FROM article_category WHERE category_id = ?", (cat_id,)).fetchall()
        conn.execute("DELETE FROM article_category WHERE category_id = ?", (cat_id,))
        for item in affected:
            _touch(conn, "article", item["article_id"])
        _delete(conn, "category", cat_id, version)


def _has_subcategories(conn: sqlite3.Connection, cat_id: str) -> bool:
    return conn.execute("SELECT 1 FROM category WHERE parent_id = ? AND deleted_at IS NULL LIMIT 1",
                        (cat_id,)).fetchone() is not None


def _check_parent(conn: sqlite3.Connection, parent_id: str | None, own_id: str | None, has_children: bool) -> None:
    if parent_id is None:
        return
    if parent_id == own_id:
        raise ApiError(422, "validation_error", "Eine Kategorie kann nicht ihre eigene Unterkategorie sein.",
                       fields=["parentId"])
    parent = conn.execute("SELECT * FROM category WHERE id = ? AND deleted_at IS NULL", (parent_id,)).fetchone()
    if parent is None:
        raise ApiError(422, "validation_error", "Die Hauptkategorie gibt es nicht.", fields=["parentId"])
    if parent["parent_id"] is not None:
        raise ApiError(422, "validation_error", "Es gibt nur zwei Ebenen: Unterkategorien unter Hauptkategorien.",
                       fields=["parentId"])
    if has_children:
        raise ApiError(422, "validation_error", "Eine Kategorie mit Unterkategorien kann keine Unterkategorie werden.",
                       fields=["parentId"])


# ---------- Artikel ----------

def _expand_categories(conn: sqlite3.Connection, ids: list[str]) -> list[str]:
    expanded = set(ids)
    for cat_id in ids:
        for child in conn.execute("SELECT id FROM category WHERE parent_id = ? AND deleted_at IS NULL", (cat_id,)):
            expanded.add(child["id"])
    return sorted(expanded)


def list_articles(
    db: Database,
    q: str | None = None,
    freezer_id: str | None = None,
    compartment_id: str | None = None,
    category_ids: list[str] | None = None,
    statuses: list[str] | None = None,
    sort: str = "bestBefore",
) -> list[dict]:
    with db.read() as conn:
        soon, day = _soon_days(conn), _today()
        sql = "SELECT a.* FROM article a WHERE a.deleted_at IS NULL"
        params: list[Any] = []
        if q:
            like = f"%{q.strip().lower()}%"
            sql += " AND (lower(a.name) LIKE ? OR lower(coalesce(a.note, '')) LIKE ?)"
            params += [like, like]
        if compartment_id:
            sql += " AND a.compartment_id = ?"
            params.append(compartment_id)
        if freezer_id:
            sql += " AND a.compartment_id IN (SELECT id FROM compartment WHERE freezer_id = ?)"
            params.append(freezer_id)
        if category_ids:
            ids = _expand_categories(conn, category_ids)
            marks = ", ".join("?" for _ in ids)
            sql += f" AND a.id IN (SELECT article_id FROM article_category WHERE category_id IN ({marks}))"
            params += ids
        items = [_article_out(conn, r, soon, day) for r in conn.execute(sql, params).fetchall()]

    if statuses:
        def matches(item: dict) -> bool:
            return any(s == item["status"] or (s == "empty" and item["packs"] == 0) for s in statuses)
        items = [i for i in items if matches(i)]

    keys = {
        "bestBefore": lambda i: (i["bestBefore"], i["name"].lower()),
        "frozenOn": lambda i: (i["frozenOn"], i["name"].lower()),
        "name": lambda i: i["name"].lower(),
    }
    items.sort(key=keys.get(sort, keys["bestBefore"]))
    return items


def get_article(db: Database, article_id: str) -> dict:
    with db.read() as conn:
        return _article_out(conn, _row(conn, "article", article_id), _soon_days(conn), _today())


def _check_compartment(conn: sqlite3.Connection, comp_id: str) -> sqlite3.Row:
    comp = conn.execute("SELECT * FROM compartment WHERE id = ? AND deleted_at IS NULL", (comp_id,)).fetchone()
    if comp is None:
        raise ApiError(422, "validation_error", "Das Fach gibt es nicht.", fields=["compartmentId"])
    return comp


def _check_categories(conn: sqlite3.Connection, ids: list[str]) -> None:
    for cat_id in ids:
        found = conn.execute("SELECT 1 FROM category WHERE id = ? AND deleted_at IS NULL", (cat_id,)).fetchone()
        if found is None:
            raise ApiError(422, "validation_error", "Eine Kategorie gibt es nicht.", fields=["categoryIds"])


def _set_categories(conn: sqlite3.Connection, article_id: str, ids: list[str]) -> None:
    conn.execute("DELETE FROM article_category WHERE article_id = ?", (article_id,))
    for cat_id in dict.fromkeys(ids):
        conn.execute("INSERT INTO article_category (article_id, category_id) VALUES (?, ?)", (article_id, cat_id))


def create_article(db: Database, data: dict, device: str | None) -> dict:
    with db.tx() as conn:
        _check_compartment(conn, data["compartment_id"])
        _check_categories(conn, data.get("category_ids", []))
        frozen_on: dt.date = data["frozen_on"]
        best_before = data.get("best_before") or default_best_before(frozen_on)
        row = _insert(conn, "article", {
            "name": data["name"],
            "packs": data.get("packs", 1),
            "grams": data.get("grams"),
            "portions": data.get("portions"),
            "frozen_on": frozen_on.isoformat(),
            "best_before": best_before.isoformat(),
            "note": data.get("note"),
            "compartment_id": data["compartment_id"],
        })
        _set_categories(conn, row["id"], data.get("category_ids", []))
        _log(conn, row, "create", device, field="packs", delta=row["packs"], to_compartment=row["compartment_id"])
        return _article_out(conn, row, _soon_days(conn), _today())


def update_article(db: Database, article_id: str, version: int, changes: dict, device: str | None = None) -> dict:
    """Ändert Stammdaten und Mengen. Geänderte Mengen (auch erstmals gesetzte Gramm oder Portionen) landen im Verlauf."""
    with db.tx() as conn:
        before = _row(conn, "article", article_id)
        category_ids = changes.pop("category_ids", None)
        if category_ids is not None:
            _check_categories(conn, category_ids)
        if "best_before" in changes and changes["best_before"] is None:
            raise ApiError(422, "validation_error", "Die Haltbarkeit darf nicht leer sein.", fields=["bestBefore"])
        changes = {k: (v.isoformat() if isinstance(v, dt.date) else v) for k, v in changes.items()}
        row = _update(conn, "article", article_id, version, changes)
        for field in ("packs", "grams", "portions"):
            if field in changes:
                delta = (changes[field] or 0) - (before[field] or 0)
                if delta:
                    _log(conn, row, "adjust", device, field=field, delta=delta)
        if category_ids is not None:
            _set_categories(conn, article_id, category_ids)
            _touch(conn, "article", article_id)
        return _article_out(conn, _row(conn, "article", article_id), _soon_days(conn), _today())


def delete_article(db: Database, article_id: str, version: int, device: str | None) -> None:
    with db.tx() as conn:
        row = _row(conn, "article", article_id)
        _check_version(conn, "article", row, version)
        _log(conn, row, "delete", device, field="packs", delta=-row["packs"])
        _delete(conn, "article", article_id, version)


def adjust_article(db: Database, article_id: str, data: dict, device: str | None) -> dict:
    with db.tx() as conn:
        row = _row(conn, "article", article_id)
        _check_version(conn, "article", row, data["version"])
        field = data["field"]
        current = row[field] or 0
        new_value = min(max(0, current + data["delta"]), 100_000 if field == "grams" else 9999)
        applied = new_value - current
        if applied == 0:
            return _article_out(conn, row, _soon_days(conn), _today())
        _update(conn, "article", article_id, data["version"], {field: new_value})
        _log(conn, row, "adjust", device, field=field, delta=applied)
        if data.get("add_to_shopping") and field == "packs" and applied < 0:
            _insert(conn, "shopping_item", {"name": row["name"], "note": None, "done": 0})
        return _article_out(conn, _row(conn, "article", article_id), _soon_days(conn), _today())


def move_article(db: Database, article_id: str, data: dict, device: str | None) -> dict:
    with db.tx() as conn:
        row = _row(conn, "article", article_id)
        _check_version(conn, "article", row, data["version"])
        target = _check_compartment(conn, data["compartment_id"])
        if target["id"] == row["compartment_id"]:
            return _article_out(conn, row, _soon_days(conn), _today())
        _update(conn, "article", article_id, data["version"], {"compartment_id": target["id"]})
        _log(conn, row, "move", device, from_compartment=row["compartment_id"], to_compartment=target["id"])
        return _article_out(conn, _row(conn, "article", article_id), _soon_days(conn), _today())


def list_movements(db: Database, article_id: str | None = None, limit: int = 50) -> list[dict]:
    with db.read() as conn:
        if article_id:
            rows = conn.execute("SELECT * FROM movement WHERE article_id = ? ORDER BY seq DESC LIMIT ?",
                                (article_id, limit)).fetchall()
        else:
            rows = conn.execute("SELECT * FROM movement ORDER BY seq DESC LIMIT ?", (limit,)).fetchall()
        return [_movement_out(r) for r in rows]


# ---------- Einkauf ----------

def list_shopping(db: Database) -> list[dict]:
    with db.read() as conn:
        rows = conn.execute("SELECT * FROM shopping_item WHERE deleted_at IS NULL ORDER BY done, name").fetchall()
        return [_shopping_out(r) for r in rows]


def create_shopping(db: Database, data: dict) -> dict:
    with db.tx() as conn:
        return _shopping_out(_insert(conn, "shopping_item", {"name": data["name"], "note": data.get("note"), "done": 0}))


def update_shopping(db: Database, item_id: str, version: int, changes: dict) -> dict:
    with db.tx() as conn:
        if "done" in changes:
            changes["done"] = 1 if changes["done"] else 0
        return _shopping_out(_update(conn, "shopping_item", item_id, version, changes))


def delete_shopping(db: Database, item_id: str, version: int) -> None:
    with db.tx() as conn:
        _delete(conn, "shopping_item", item_id, version)


# ---------- Einstellungen ----------

def get_settings(db: Database) -> dict:
    with db.read() as conn:
        return {"soonDays": _soon_days(conn)}


def update_settings(db: Database, soon_days: int | None) -> dict:
    with db.tx() as conn:
        if soon_days is not None and soon_days != _soon_days(conn):
            _touch_all_articles(conn)  # Status hängt von der Schwelle ab
            conn.execute("UPDATE settings SET value = ? WHERE key = 'soonDays'", (str(soon_days),))
        return {"soonDays": _soon_days(conn)}


# ---------- Sync ----------

def _touch_all_articles(conn: sqlite3.Connection) -> None:
    """Alle Artikel mit einer gemeinsamen neuen seq versehen, wenn sich abgeleitete Werte geändert haben."""
    seq = _bump_seq(conn)
    conn.execute("UPDATE article SET seq = ? WHERE deleted_at IS NULL", (seq,))


def _refresh_day(db: Database) -> None:
    """status und daysLeft hängen vom heutigen Datum ab. Beim ersten Abruf an einem neuen Tag gelten deshalb alle
    Artikel als geändert, sonst zeigen dauerhaft geöffnete Clients den Stand von gestern."""
    day = _today().isoformat()
    query = "SELECT value FROM meta WHERE key = 'status_day'"
    with db.read() as conn:
        row = conn.execute(query).fetchone()
    if row is not None and row[0] == day:
        return
    with db.tx() as conn:
        row = conn.execute(query).fetchone()
        if row is None or row[0] != day:
            _touch_all_articles(conn)
            conn.execute("INSERT OR REPLACE INTO meta (key, value) VALUES ('status_day', ?)", (day,))


def sync_since(db: Database, since: int) -> dict:
    _refresh_day(db)
    with db.read() as conn:
        soon, day = _soon_days(conn), _today()
        cursor = int(conn.execute("SELECT value FROM meta WHERE key = 'seq'").fetchone()[0])
        epoch = conn.execute("SELECT value FROM meta WHERE key = 'epoch'").fetchone()[0]
        return {
            "cursor": cursor,
            "epoch": epoch,
            "freezers": [_freezer_out(r) for r in _changed(conn, "freezer", since)],
            "compartments": [_compartment_out(r) for r in _changed(conn, "compartment", since)],
            "categories": [_category_out(r) for r in _changed(conn, "category", since)],
            "articles": [_article_out(conn, r, soon, day) for r in _changed(conn, "article", since)],
            "shoppingItems": [_shopping_out(r) for r in _changed(conn, "shopping_item", since)],
            "movements": [_movement_out(r) for r in conn.execute(
                "SELECT * FROM movement WHERE seq > ? ORDER BY seq", (since,)).fetchall()],
            "settings": {"soonDays": soon},
        }


def _changed(conn: sqlite3.Connection, table: str, since: int) -> list[sqlite3.Row]:
    return conn.execute(f"SELECT * FROM {table} WHERE seq > ? ORDER BY seq", (since,)).fetchall()


# ---------- Export und Import ----------

def export_all(db: Database) -> dict:
    with db.read() as conn:
        soon = _soon_days(conn)
        day = _today()
        return {
            "format": "frostock",
            "formatVersion": 1,
            "exportedAt": _now(),
            "settings": {"soonDays": soon},
            "freezers": [_freezer_out(r) for r in conn.execute(
                "SELECT * FROM freezer WHERE deleted_at IS NULL ORDER BY sort_order")],
            "compartments": [_compartment_out(r) for r in conn.execute(
                "SELECT * FROM compartment WHERE deleted_at IS NULL ORDER BY freezer_id, number")],
            "categories": [_category_out(r) for r in conn.execute(
                "SELECT * FROM category WHERE deleted_at IS NULL ORDER BY sort_order")],
            "articles": [_article_out(conn, r, soon, day) for r in conn.execute(
                "SELECT * FROM article WHERE deleted_at IS NULL ORDER BY name")],
            "shoppingItems": [_shopping_out(r) for r in conn.execute(
                "SELECT * FROM shopping_item WHERE deleted_at IS NULL ORDER BY name")],
            "movements": [_movement_out(r) for r in conn.execute("SELECT * FROM movement ORDER BY seq")],
        }


def _backup(db: Database) -> None:
    folder = db.path.parent
    stamp = dt.datetime.now(dt.timezone.utc).strftime("%Y%m%d-%H%M%S%f")
    target = folder / f"backup-{stamp}.db"
    with db.read() as conn:
        conn.execute("VACUUM INTO ?", (str(target),))
    backups = sorted(folder.glob("backup-*.db"))
    for old in backups[:-config.KEEP_BACKUPS]:
        old.unlink(missing_ok=True)


IMPORT_LABELS = {
    "freezers": "Gefrierschrank", "compartments": "Fach", "categories": "Kategorie", "articles": "Artikel",
    "shoppingItems": "Einkauf", "movements": "Verlauf", "settings": "Einstellungen",
}


def _parse_import(data: dict) -> ImportFile:
    """Prüft die ganze Datei, bevor irgendetwas gelöscht wird, und nennt die erste fehlerhafte Stelle."""
    try:
        parsed = ImportFile.model_validate(data)
    except ValidationError as exc:
        errors = exc.errors(include_url=False, include_context=False, include_input=False)
        loc = errors[0]["loc"]
        place = IMPORT_LABELS.get(str(loc[0]), "Datei") if loc else "Datei"
        if len(loc) > 1 and isinstance(loc[1], int):
            place += f" Nr. {loc[1] + 1}"
        if len(loc) > 2:
            place += f", Feld {loc[2]}"
        more = f" (und {len(errors) - 1} weitere Fehler)" if len(errors) > 1 else ""
        raise ApiError(422, "validation_error", f"Die Datei ist ungültig: {place}{more}. Es wurde nichts geändert.",
                       fields=[".".join(str(p) for p in e["loc"]) for e in errors[:20]]) from exc

    parents = {c.id: c.parent_id for c in parsed.categories}
    for n, c in enumerate(parsed.categories):
        if c.parent_id is not None and (c.parent_id not in parents or parents[c.parent_id] is not None):
            raise ApiError(422, "validation_error",
                           f"Die Datei ist ungültig: Kategorie Nr. {n + 1} gehört zu keiner Hauptkategorie. "
                           "Es wurde nichts geändert.", fields=[f"categories.{n}.parentId"])
    return parsed


def import_all(db: Database, data: dict, confirm: str | None) -> None:
    if confirm != "ERSETZEN":
        raise ApiError(422, "validation_error", "Zum Import muss 'confirm' auf ERSETZEN stehen.", fields=["confirm"])
    if data.get("format") != "frostock" or data.get("formatVersion") != 1:
        raise ApiError(422, "validation_error", "Unbekanntes Exportformat.", fields=["format"])
    parsed = _parse_import(data)
    _backup(db)
    try:
        with db.tx() as conn:
            for table in ("movement", "article_category", "article", "compartment", "category", "freezer",
                          "shopping_item"):
                conn.execute(f"DELETE FROM {table}")
            for f in parsed.freezers:
                _insert_raw(conn, "freezer", f, {"name": f.name, "sort_order": f.sort_order})
            for c in parsed.compartments:
                _insert_raw(conn, "compartment", c, {
                    "freezer_id": c.freezer_id, "number": c.number, "label": c.label})
            for c in sorted(parsed.categories, key=lambda c: c.parent_id is not None):
                _insert_raw(conn, "category", c, {
                    "name": c.name, "color": c.color, "parent_id": c.parent_id, "sort_order": c.sort_order})
            for a in parsed.articles:
                _insert_raw(conn, "article", a, {
                    "name": a.name, "packs": a.packs, "grams": a.grams, "portions": a.portions,
                    "frozen_on": a.frozen_on.isoformat(), "best_before": a.best_before.isoformat(), "note": a.note,
                    "compartment_id": a.compartment_id})
                _set_categories(conn, a.id, a.category_ids)
            for s in parsed.shopping_items:
                _insert_raw(conn, "shopping_item", s, {"name": s.name, "note": s.note, "done": 1 if s.done else 0})
            for m in parsed.movements:
                conn.execute(
                    "INSERT INTO movement (id, article_id, article_name, kind, field, delta, from_compartment_id, "
                    "to_compartment_id, device, at, seq) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    (m.id, m.article_id, m.article_name, m.kind, m.field, m.delta, m.from_compartment_id,
                     m.to_compartment_id, m.device, m.at, _bump_seq(conn)))
            if parsed.settings.soon_days is not None:
                conn.execute("UPDATE settings SET value = ? WHERE key = 'soonDays'", (str(parsed.settings.soon_days),))
            conn.execute("UPDATE meta SET value = ? WHERE key = 'epoch'", (uuid.uuid4().hex[:16],))
    except sqlite3.IntegrityError as exc:
        raise ApiError(422, "validation_error",
                       "Die Datei ist nicht konsistent (doppelte oder fehlende Verweise). Es wurde nichts geändert."
                       ) from exc


def _insert_raw(conn: sqlite3.Connection, table: str, source: ImportRecord, values: dict) -> None:
    seq = _bump_seq(conn)
    row = {
        "id": source.id,
        **values,
        "version": source.version,
        "seq": seq,
        "updated_at": source.updated_at or _now(),
        "deleted_at": None,
    }
    cols = ", ".join(row)
    marks = ", ".join("?" for _ in row)
    conn.execute(f"INSERT INTO {table} ({cols}) VALUES ({marks})", list(row.values()))
