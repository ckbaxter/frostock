"""Härtung: Größenlimit, Sicherheits-Header, Prüfung der Importdatei, Abmelden und abgeleitete Werte im Sync."""

import datetime as dt
import json
import re
import shutil
import subprocess
from pathlib import Path

import pytest

from frostock import auth, config, service

WEB_JS = Path(__file__).resolve().parents[1] / "web" / "app.js"


# ---------- Größenlimit ----------

def test_grosse_anfrage_wird_abgelehnt(client):
    big = "x" * (config.MAX_BODY_BYTES + 1)
    r = client.post("/api/v1/devices/pair", json={"code": "123456", "name": big})
    assert r.status_code == 413
    assert r.json()["error"] == "too_large"


def test_grosse_anfrage_ohne_laengenangabe_wird_abgelehnt(client):
    chunks = (b"x" * 1024 for _ in range(config.MAX_BODY_BYTES // 1024 + 2))
    r = client.post("/api/v1/freezers", content=chunks, headers={"Content-Type": "application/json"})
    assert r.status_code == 413


def test_anfrage_ohne_laengenangabe_kommt_vollstaendig_an(client):
    r = client.post("/api/v1/freezers", content=iter([b'{"name": ', b'"Brot"}']),
                    headers={"Content-Type": "application/json"})
    assert r.status_code == 201
    assert r.json()["name"] == "Brot"


def test_import_prueft_die_anmeldung_vor_dem_lesen(client):
    client.headers.pop("Authorization")
    r = client.post("/api/v1/import", content=b"[" * (config.MAX_BODY_BYTES + 1))
    assert r.status_code == 401


def test_import_darf_groesser_sein(client, seeded):
    data = client.get("/api/v1/export").json()
    data["confirm"] = "ERSETZEN"
    data["hinweis"] = "x" * (config.MAX_BODY_BYTES * 2)
    assert client.post("/api/v1/import", json=data).status_code == 200


# ---------- Header ----------

@pytest.mark.parametrize("path", ["/", "/app.js", "/api/v1/health", "/api/v1/devices", "/gibt-es-nicht"])
def test_sicherheits_header(client, path):
    headers = client.get(path).headers
    assert "script-src 'self';" in headers["content-security-policy"]
    assert headers["x-content-type-options"] == "nosniff"
    assert headers["referrer-policy"] == "no-referrer"
    if path.startswith("/api/"):
        assert headers["cache-control"] == "no-store"


# ---------- Eingaben ----------

@pytest.mark.parametrize("path, body", [
    ("/freezers", {"name": "x", "sortOrder": 2**70}),
    ("/articles", {"name": "x", "frozenOn": "9999-12-31", "compartmentId": "x"}),
    ("/categories", {"name": "x", "color": "#112233", "parentId": "x" * 65}),
])
def test_unsinnige_werte_geben_422(client, path, body):
    assert client.post(f"/api/v1{path}", json=body).status_code == 422


def test_version_ausserhalb_des_bereichs(client, seeded):
    assert client.delete(f"/api/v1/articles/{seeded['lasagne']['id']}?version={2**70}").status_code == 422


# ---------- Import ----------

def _set(section, field, value):
    return lambda d: d[section][0].update({field: value})


@pytest.mark.parametrize("change, place", [
    (_set("articles", "bestBefore", "31.12.2026"), "Artikel Nr. 1, Feld bestBefore"),
    (_set("articles", "packs", -5), "Artikel Nr. 1, Feld packs"),
    (_set("articles", "name", "x" * 81), "Artikel Nr. 1, Feld name"),
    (lambda d: d["articles"][0].pop("packs"), "Artikel Nr. 1, Feld packs"),
    (_set("categories", "color", "red"), "Kategorie Nr. 1, Feld color"),
    (_set("compartments", "number", "<b>1</b>"), "Fach Nr. 1, Feld number"),
    (_set("freezers", "id", "<b>"), "Gefrierschrank Nr. 1, Feld id"),
    (_set("movements", "field", "<b>"), "Verlauf Nr. 1, Feld field"),
    (_set("categories", "parentId", "fehlt"), "Kategorie Nr. 1 gehört zu keiner Hauptkategorie"),
    (_set("articles", "compartmentId", "fehlt"), "nicht konsistent"),
    (lambda d: d.update(articles={"length": 1}), "Artikel"),
])
def test_fehlerhafte_importdatei_aendert_nichts(client, seeded, change, place):
    data = client.get("/api/v1/export").json()
    data["confirm"] = "ERSETZEN"
    change(data)
    r = client.post("/api/v1/import", json=data)
    assert r.status_code == 422
    assert place in r.json()["message"]
    assert client.get("/api/v1/sync").status_code == 200
    assert len(client.get("/api/v1/articles").json()) == 2


def test_export_laesst_sich_unveraendert_wieder_einlesen(client, seeded):
    lasagne = seeded["lasagne"]
    client.post(f"/api/v1/articles/{lasagne['id']}/adjust", json={"field": "packs", "delta": 1, "version": 1})
    client.post(f"/api/v1/articles/{lasagne['id']}/move", json={"compartmentId": seeded["comp2"]["id"], "version": 2})
    client.patch(f"/api/v1/articles/{lasagne['id']}", json={"opened": True, "version": 3})
    before = client.get("/api/v1/export").json()
    assert client.post("/api/v1/import", json={**before, "confirm": "ERSETZEN"}).status_code == 200
    after = client.get("/api/v1/export").json()

    def plain(value):
        if isinstance(value, dict):
            return {k: plain(v) for k, v in value.items() if k not in ("seq", "exportedAt")}
        if isinstance(value, list):  # bei gleichem sortOrder ist die Reihenfolge nicht festgelegt
            return sorted((plain(v) for v in value), key=str)
        return value

    assert plain(after) == plain(before)
    assert [a["name"] for a in after["articles"] if a["opened"]] == ["Lasagne"]


def test_import_ohne_angabe_ist_nicht_angebrochen(client, seeded):
    data = client.get("/api/v1/export").json()
    for article in data["articles"]:  # Export aus Version 1.5
        del article["opened"]
    assert client.post("/api/v1/import", json={**data, "confirm": "ERSETZEN"}).status_code == 200
    assert {a["opened"] for a in client.get("/api/v1/articles").json()} == {False}


# ---------- Geräte ----------

def test_geraet_meldet_sich_selbst_ab(client):
    assert client.delete("/api/v1/devices/me").status_code == 204
    assert client.get("/api/v1/devices").status_code == 401


def test_abgemeldetes_geraet_ist_nicht_mehr_aktiv(client):
    db = client.app.state.db
    device = client.get("/api/v1/devices").json()[0]
    assert auth.is_active(db, device["id"])
    client.delete("/api/v1/devices/me")
    assert not auth.is_active(db, device["id"])


def test_zuletzt_aktiv_wird_nicht_bei_jeder_anfrage_geschrieben(client):
    db = client.app.state.db
    client.get("/api/v1/devices")
    changes = db.conn.total_changes
    client.get("/api/v1/devices")
    assert db.conn.total_changes == changes
    db.conn.execute("UPDATE device SET last_seen_at = '2026-01-01T00:00:00Z'")
    client.get("/api/v1/devices")
    assert client.get("/api/v1/devices").json()[0]["lastSeenAt"] > "2026-01-01T00:00:00Z"


# ---------- Abgeleitete Werte im Sync ----------

def test_neue_schwelle_schickt_den_status_neu(client, seeded):
    cursor = client.get("/api/v1/sync").json()["cursor"]
    client.patch("/api/v1/settings", json={"soonDays": 365})
    items = {a["name"]: a for a in client.get(f"/api/v1/sync?since={cursor}").json()["articles"]}
    assert set(items) == {"Erbsen", "Lasagne"}
    assert items["Lasagne"]["version"] == seeded["lasagne"]["version"], "sonst gäbe es falsche Konflikte"


def test_neue_kategoriefarbe_schickt_artikel_neu(client, seeded):
    cursor = client.get("/api/v1/sync").json()["cursor"]
    rind = seeded["rind"]
    client.patch(f"/api/v1/categories/{rind['id']}", json={"version": rind["version"], "color": "#112233"})
    items = client.get(f"/api/v1/sync?since={cursor}").json()["articles"]
    assert [(a["name"], a["color"]) for a in items] == [("Lasagne", "#112233")]


def test_neuer_tag_schickt_alle_artikel_einmal_neu(client, seeded, monkeypatch):
    first = client.get("/api/v1/sync").json()
    assert client.get(f"/api/v1/sync?since={first['cursor']}").json()["articles"] == []

    best_before = dt.date.fromisoformat(seeded["lasagne"]["bestBefore"])
    monkeypatch.setattr(service, "_today", lambda: best_before + dt.timedelta(days=1))
    second = client.get(f"/api/v1/sync?since={first['cursor']}").json()
    assert {a["name"]: a["status"] for a in second["articles"]}["Lasagne"] == "expired"
    assert client.get(f"/api/v1/sync?since={second['cursor']}").json()["articles"] == []


# ---------- Weboberfläche ----------

@pytest.mark.skipif(shutil.which("node") is None, reason="node fehlt")
def test_verlauf_gibt_keine_fremden_tags_aus():
    source = WEB_JS.read_text(encoding="utf-8")
    parts = [re.search(p, source, re.M | re.S).group(0) for p in (
        r"^const esc = .*?\}\[c\]\)\);$", r"^const FIELD_LABEL = .*?;$", r"^function movementText\(m\) \{.*?^\}$")]
    moves = [{"kind": kind, "field": "<i>", "delta": "<i>", "device": "<i>"} for kind in ("create", "adjust")]
    script = "\n".join(parts) + f"\nconsole.log({json.dumps(moves)}.map(movementText).join('|'));"
    out = subprocess.run(["node", "-e", script], check=True, capture_output=True, text=True).stdout
    assert "<" not in out and "&lt;i&gt;" in out
