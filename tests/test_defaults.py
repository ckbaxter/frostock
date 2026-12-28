"""Standardkategorien: beim ersten Start angelegt, danach nie wieder automatisch."""
import json
from pathlib import Path

from frostock.db import DEFAULT_CATEGORIES, Database


def _names(db: Database) -> set[str]:
    return {r["name"] for r in db.conn.execute("SELECT name FROM category WHERE deleted_at IS NULL")}


def test_standardkategorien_werden_angelegt(tmp_path: Path) -> None:
    db = Database(tmp_path / "frostock.db")
    expected = {n for n, _, _ in DEFAULT_CATEGORIES} | {s for _, _, subs in DEFAULT_CATEGORIES for s, _ in subs}
    assert _names(db) == expected
    fleisch = db.conn.execute("SELECT id FROM category WHERE name = 'Fleisch'").fetchone()["id"]
    rind = db.conn.execute("SELECT parent_id FROM category WHERE name = 'Rindfleisch'").fetchone()["parent_id"]
    assert rind == fleisch


def test_geloeschte_standardkategorie_kommt_nach_neustart_nicht_zurueck(tmp_path: Path) -> None:
    path = tmp_path / "frostock.db"
    db = Database(path)
    db.conn.execute("DELETE FROM category WHERE name = 'Desserts'")
    db.conn.close()

    again = Database(path)
    assert "Desserts" not in _names(again)
    count = again.conn.execute("SELECT COUNT(*) FROM category").fetchone()[0]
    assert count == sum(1 + len(subs) for _, _, subs in DEFAULT_CATEGORIES) - 1


def test_frostock_solo_hat_dieselben_standardkategorien() -> None:
    """Die App ohne Server bringt die Kategorien in einer eigenen Datei mit."""
    path = Path(__file__).resolve().parents[1] / "android/app/src/solo/assets/default_categories.json"
    solo = [(c["name"], c["color"], [(s["name"], s["color"]) for s in c["children"]])
            for c in json.loads(path.read_text(encoding="utf-8"))]
    assert solo == DEFAULT_CATEGORIES


def test_stichwortliste_ist_ueberall_gleich_und_passt_zu_den_standardkategorien() -> None:
    """Web-App und Android-App raten die Kategorie eines neuen Artikels aus derselben Liste."""
    root = Path(__file__).resolve().parents[1]
    web = (root / "web/category-keywords.json").read_text(encoding="utf-8")
    assert web == (root / "android/app/src/main/assets/category_keywords.json").read_text(encoding="utf-8")
    entries = json.loads(web)
    known = {n for n, _, _ in DEFAULT_CATEGORIES} | {s for _, _, subs in DEFAULT_CATEGORIES for s, _ in subs}
    assert {e["category"] for e in entries} - {None} <= known
    words = [w for e in entries for w in e["words"] + e["weak"]]
    assert len(words) == len(set(words))
    assert all(w == w.lower() and "ß" not in w for w in words)
