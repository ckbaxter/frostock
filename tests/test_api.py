"""Tests der API: Kopplung, Bestand, Versionen, Sync, Export und Import."""

import datetime as dt
import json

from frostock import auth, colors, dates
from frostock.main import create_app


def _iso(days: int) -> str:
    return (dt.date.today() + dt.timedelta(days=days)).isoformat()


# ---------- Kopplung und Anmeldung ----------

def test_health_ohne_anmeldung(client):
    client.headers.pop("Authorization")
    r = client.get("/api/v1/health")
    assert r.status_code == 200
    assert r.json()["status"] == "ok"


def test_api_ohne_token_ist_unauthorized(client):
    client.headers.pop("Authorization")
    r = client.get("/api/v1/freezers")
    assert r.status_code == 401
    assert r.json()["error"] == "unauthorized"


def test_kopplungscode_nur_einmal_verwendbar(client):
    app = client.app
    code = auth.create_pairing_code(app.state.db)["code"]
    client.headers.pop("Authorization")
    assert client.post("/api/v1/devices/pair", json={"code": code, "name": "A"}).status_code == 201
    r = client.post("/api/v1/devices/pair", json={"code": code, "name": "B"})
    assert r.status_code == 400
    assert r.json()["error"] == "code_invalid"


def test_falscher_code_wird_nach_fuenf_versuchen_ungueltig(client):
    app = client.app
    real = auth.create_pairing_code(app.state.db)["code"]
    wrong = "000000" if real != "000000" else "111111"
    client.headers.pop("Authorization")
    for _ in range(5):
        assert client.post("/api/v1/devices/pair", json={"code": wrong, "name": "X"}).status_code == 400
    assert client.post("/api/v1/devices/pair", json={"code": real, "name": "X"}).status_code == 400


def test_geraet_kann_abgemeldet_werden(client):
    devices = client.get("/api/v1/devices").json()
    assert devices and "tokenHash" not in devices[0]
    own = devices[0]["id"]
    assert client.delete(f"/api/v1/devices/{own}").status_code == 204
    assert client.get("/api/v1/freezers").status_code == 401


# ---------- Gefrierschränke, Fächer, Kategorien ----------

def test_fach_nummer_ist_je_geraet_eindeutig(client, seeded):
    r = client.post("/api/v1/compartments", json={"freezerId": seeded["freezer"]["id"], "number": 1})
    assert r.status_code == 422
    assert "number" in r.json()["fields"]


def test_gefrierschrank_mit_artikeln_nicht_loeschbar(client, seeded):
    r = client.delete(f"/api/v1/freezers/{seeded['freezer']['id']}?version=1")
    assert r.status_code == 409
    assert r.json()["error"] == "in_use"


def test_leerer_gefrierschrank_wird_mit_faechern_geloescht(client):
    freezer = client.post("/api/v1/freezers", json={"name": "Leer"}).json()
    client.post("/api/v1/compartments", json={"freezerId": freezer["id"], "number": 1})
    assert client.delete(f"/api/v1/freezers/{freezer['id']}?version=1").status_code == 204
    assert all(f["id"] != freezer["id"] for f in client.get("/api/v1/freezers").json())


def test_kategorien_hoechstens_zwei_ebenen(client, seeded):
    r = client.post("/api/v1/categories", json={"name": "Unter-Unter", "color": "#111111",
                                                "parentId": seeded["rind"]["id"]})
    assert r.status_code == 422


def test_hauptkategorie_mit_unterkategorien_nicht_loeschbar(client, seeded):
    r = client.delete(f"/api/v1/categories/{seeded['fleisch']['id']}?version=1")
    assert r.status_code == 409


def test_kategorie_loeschen_entfernt_nur_zuordnung(client, seeded):
    assert client.delete(f"/api/v1/categories/{seeded['gemuese']['id']}?version=1").status_code == 204
    erbsen = client.get(f"/api/v1/articles/{seeded['erbsen']['id']}").json()
    assert erbsen["categoryIds"] == []
    assert erbsen["name"] == "Erbsen"


# ---------- Artikel, Haltbarkeit, Farben ----------

def test_haltbarkeit_standard_sechs_monate(client, seeded):
    lasagne = seeded["lasagne"]
    assert lasagne["bestBefore"] == "2027-06-20"
    assert dates.add_months(dt.date(2026, 8, 31), 6) == dt.date(2027, 2, 28)


def test_farbe_folgt_unterkategorie(client, seeded):
    lasagne = seeded["lasagne"]
    assert lasagne["color"] == "#F9A95A"
    assert lasagne["textColor"] == "#000000"
    assert seeded["erbsen"]["color"] == "#3D8B40"


def test_textfarbe_nach_kontrast():
    assert colors.text_color_for("#B91C1C") == "#FFFFFF"
    assert colors.text_color_for("#F5B07A") == "#000000"


def test_textfarbe_auf_grau_ist_weiss():
    assert colors.text_color_for("#888888") == "#FFFFFF"
    assert colors.text_color_for("#6B7280") == "#FFFFFF"
    assert colors.text_color_for("#CCCCCC") == "#000000"
    assert colors.text_color_for("#F9A95A") == "#000000"


def test_textfarbe_auf_gemuese_gruen_ist_weiss(client, seeded):
    assert colors.text_color_for("#3D8B40") == "#FFFFFF"
    assert colors.text_color_for("#1B5E20") == "#FFFFFF"
    assert seeded["erbsen"]["textColor"] == "#FFFFFF"
    # Hellere Farben bleiben bei schwarzer Schrift.
    assert colors.text_color_for("#2196F3") == "#000000"
    assert colors.text_color_for("#FF00FF") == "#000000"


def test_status_bald_und_abgelaufen(client, seeded):
    comp = seeded["comp1"]["id"]
    bald = client.post("/api/v1/articles", json={
        "name": "Bald", "frozenOn": _iso(-170), "bestBefore": _iso(10), "compartmentId": comp}).json()
    alt = client.post("/api/v1/articles", json={
        "name": "Alt", "frozenOn": _iso(-400), "bestBefore": _iso(-1), "compartmentId": comp}).json()
    assert bald["status"] == "soon"
    assert alt["status"] == "expired"
    assert alt["daysLeft"] == -1


def test_filter_status_und_kategorie(client, seeded):
    expired = client.post("/api/v1/articles", json={
        "name": "Abgelaufen", "frozenOn": _iso(-400), "bestBefore": _iso(-1),
        "compartmentId": seeded["comp1"]["id"]}).json()
    # Erbsen wurde im Januar eingefroren, die Haltbarkeit von sechs Monaten ist also schon abgelaufen
    expired_names = sorted(a["name"] for a in client.get("/api/v1/articles?status=expired").json())
    assert expired_names == ["Abgelaufen", "Erbsen"]

    # Hauptkategorie Fleisch zählt die Unterkategorie Rindfleisch mit
    fleisch = [a["name"] for a in client.get(f"/api/v1/articles?categoryId={seeded['fleisch']['id']}").json()]
    assert fleisch == ["Lasagne"]

    mehrere = [a["name"] for a in client.get(
        f"/api/v1/articles?categoryId={seeded['fleisch']['id']}&categoryId={seeded['gemuese']['id']}").json()]
    assert sorted(mehrere) == ["Erbsen", "Lasagne"]

    suche = [a["name"] for a in client.get("/api/v1/articles?q=erb").json()]
    assert suche == ["Erbsen"]
    assert expired["id"] not in [a["id"] for a in client.get("/api/v1/articles?status=soon").json()]


def test_menge_nie_unter_null(client, seeded):
    lasagne = seeded["lasagne"]
    r = client.post(f"/api/v1/articles/{lasagne['id']}/adjust",
                    json={"field": "packs", "delta": -10, "version": lasagne["version"]})
    assert r.status_code == 200
    assert r.json()["packs"] == 0
    assert r.json()["version"] == lasagne["version"] + 1


def test_entnahme_mit_dem_feld_alter_apps(client, seeded):
    lasagne = seeded["lasagne"]
    r = client.post(f"/api/v1/articles/{lasagne['id']}/adjust",
                    json={"field": "packs", "delta": -1, "version": lasagne["version"], "addToShopping": True})
    assert r.status_code == 200 and r.json()["packs"] == lasagne["packs"] - 1


def test_umbuchen_protokolliert_verlauf(client, seeded):
    lasagne = seeded["lasagne"]
    moved = client.post(f"/api/v1/articles/{lasagne['id']}/move",
                        json={"compartmentId": seeded["comp2"]["id"], "version": lasagne["version"]}).json()
    assert moved["compartmentId"] == seeded["comp2"]["id"]
    kinds = [m["kind"] for m in client.get(f"/api/v1/movements?articleId={lasagne['id']}").json()]
    assert kinds[0] == "move"
    assert "create" in kinds


# ---------- Versionen und Konflikte ----------

def test_veraltete_version_gibt_konflikt_mit_aktuellem_stand(client, seeded):
    lasagne = seeded["lasagne"]
    client.patch(f"/api/v1/articles/{lasagne['id']}", json={"version": lasagne["version"], "note": "A"})
    r = client.patch(f"/api/v1/articles/{lasagne['id']}", json={"version": lasagne["version"], "note": "B"})
    assert r.status_code == 409
    body = r.json()
    assert body["error"] == "version_conflict"
    assert body["current"]["note"] == "A"
    assert body["current"]["version"] == lasagne["version"] + 1


def test_null_bei_pflichtfeld_wird_abgelehnt(client, seeded):
    r = client.patch(f"/api/v1/articles/{seeded['lasagne']['id']}",
                     json={"version": 1, "bestBefore": None})
    assert r.status_code == 422


def test_unbekanntes_feld_wird_abgelehnt(client, seeded):
    r = client.post("/api/v1/freezers", json={"name": "X", "wasAuchImmer": 1})
    assert r.status_code == 422


# ---------- Sync ----------

def test_sync_liefert_aenderungen_und_loeschungen(client, seeded):
    first = client.get("/api/v1/sync?since=0").json()
    assert len(first["articles"]) == 2
    cursor = first["cursor"]

    erbsen = seeded["erbsen"]
    client.delete(f"/api/v1/articles/{erbsen['id']}?version={erbsen['version']}")
    second = client.get(f"/api/v1/sync?since={cursor}").json()
    assert [a["id"] for a in second["articles"]] == [erbsen["id"]]
    assert second["articles"][0]["deletedAt"] is not None
    assert second["cursor"] > cursor
    assert second["movements"], "Löschungen erscheinen im Verlauf"


def test_sync_epoch_aendert_sich_nach_import(client, seeded):
    epoch = client.get("/api/v1/sync?since=0").json()["epoch"]
    exported = client.get("/api/v1/export").json()
    exported["confirm"] = "ERSETZEN"
    assert client.post("/api/v1/import", json=exported).status_code == 200
    assert client.get("/api/v1/sync?since=0").json()["epoch"] != epoch


# ---------- Ereignisse ----------

def test_events_braucht_anmeldung(client):
    client.headers.pop("Authorization")
    assert client.get("/api/v1/events").status_code == 401


# ---------- Export und Import ----------

def test_export_enthaelt_alles_ohne_tombstones(client, seeded):
    erbsen = seeded["erbsen"]
    client.delete(f"/api/v1/articles/{erbsen['id']}?version={erbsen['version']}")
    data = client.get("/api/v1/export").json()
    assert data["format"] == "frostock"
    assert data["formatVersion"] == 1
    names = [a["name"] for a in data["articles"]]
    assert names == ["Lasagne"]


def test_import_ohne_bestaetigung_wirkungslos(client, seeded):
    data = client.get("/api/v1/export").json()
    assert client.post("/api/v1/import", json=data).status_code == 422
    assert len(client.get("/api/v1/articles").json()) == 2


def test_import_ersetzt_und_stellt_wieder_her(client, seeded, tmp_path):
    data = client.get("/api/v1/export").json()
    client.delete(f"/api/v1/articles/{seeded['erbsen']['id']}?version={seeded['erbsen']['version']}")
    data["confirm"] = "ERSETZEN"
    assert client.post("/api/v1/import", json=data).status_code == 200
    names = sorted(a["name"] for a in client.get("/api/v1/articles").json())
    assert names == ["Erbsen", "Lasagne"]
    assert list((client.app.state.db.path.parent).glob("backup-*.db")), "Sicherung vor dem Import"


def test_import_unbekanntes_format(client):
    r = client.post("/api/v1/import", json={"format": "anders", "formatVersion": 1, "confirm": "ERSETZEN"})
    assert r.status_code == 422


# ---------- Einstellungen ----------

def test_schwelle_bald_faellig_ist_einstellbar(client, seeded):
    client.patch("/api/v1/settings", json={"soonDays": 3})
    assert client.get("/api/v1/settings").json()["soonDays"] == 3
    assert seeded["lasagne"]["status"] == "ok"


# ---------- Weboberfläche ----------

def test_weboberflaeche_wird_ausgeliefert(client):
    r = client.get("/")
    assert r.status_code == 200
    assert "<html" in r.text.lower()
    assert client.get("/manifest.webmanifest").headers["content-type"].startswith("application/manifest+json")


def test_oberflaeche_wird_immer_neu_geprueft(client) -> None:
    """Nach einem Update darf der Browser keine alte Oberfläche aus dem Cache holen."""
    for path in ("/", "/app.js", "/sw.js"):
        r = client.get(path)
        assert r.status_code == 200
        assert r.headers["cache-control"] == "no-cache"


def test_mengen_nachtraeglich_setzen_und_protokollieren(client, seeded):
    lasagne = seeded["lasagne"]
    r = client.patch(f"/api/v1/articles/{lasagne['id']}",
                     json={"version": lasagne["version"], "packs": 3, "grams": 450, "portions": 6})
    assert r.status_code == 200
    body = r.json()
    assert (body["packs"], body["grams"], body["portions"]) == (3, 450, 6)
    moves = client.get(f"/api/v1/movements?articleId={lasagne['id']}").json()
    adjusts = {m["field"]: m["delta"] for m in moves if m["kind"] == "adjust"}
    assert adjusts == {"packs": 3 - lasagne["packs"], "grams": 450 - (lasagne["grams"] or 0),
                       "portions": 6 - (lasagne["portions"] or 0)}
    r = client.patch(f"/api/v1/articles/{lasagne['id']}", json={"version": body["version"], "grams": None})
    assert r.status_code == 200
    assert r.json()["grams"] is None


def _kinds(client, article):
    return [m["kind"] for m in client.get(f"/api/v1/movements?articleId={article['id']}").json()]


def test_angebrochen_markieren_und_aufheben(client, seeded):
    lasagne = seeded["lasagne"]
    url = f"/api/v1/articles/{lasagne['id']}"
    assert lasagne["opened"] is False
    a = client.patch(url, json={"version": 1, "opened": True}).json()
    assert (a["opened"], a["packs"], a["version"]) == (True, 2, 2)
    a = client.patch(url, json={"version": 2, "opened": True, "name": "Lasagne neu"}).json()  # schon markiert
    a = client.patch(url, json={"version": a["version"], "opened": False}).json()
    assert a["opened"] is False
    assert _kinds(client, lasagne) == ["close", "open", "create"]
    assert client.patch(url, json={"version": a["version"], "opened": None}).status_code == 422


def test_entnahme_hebt_angebrochen_auf(client, seeded):
    lasagne = seeded["lasagne"]
    url = f"/api/v1/articles/{lasagne['id']}"
    client.patch(url, json={"version": 1, "opened": True})
    # Mehr Packungen, andere Mengen und Umbuchen ändern nichts daran
    client.post(f"{url}/adjust", json={"field": "packs", "delta": 1, "version": 2})
    client.post(f"{url}/adjust", json={"field": "portions", "delta": -1, "version": 3})
    a = client.post(f"{url}/move", json={"compartmentId": seeded["comp2"]["id"], "version": 4}).json()
    assert (a["opened"], a["packs"]) == (True, 3)
    a = client.post(f"{url}/adjust", json={"field": "packs", "delta": -1, "version": 5}).json()
    assert (a["opened"], a["packs"]) == (False, 2)
    assert "close" not in _kinds(client, lasagne)
    # Ebenso, wenn die Zahl direkt eingegeben wird
    client.patch(url, json={"version": 6, "opened": True})
    a = client.patch(url, json={"version": 7, "packs": 1}).json()
    assert (a["opened"], a["packs"]) == (False, 1)


def test_ohne_packung_nicht_angebrochen(client, seeded):
    url = f"/api/v1/articles/{seeded['lasagne']['id']}"
    client.patch(url, json={"version": 1, "packs": 0})
    assert client.patch(url, json={"version": 2, "opened": True}).status_code == 422
    assert client.get(url).json()["opened"] is False


def test_datenbank_ohne_angebrochen_wird_ergaenzt(tmp_path):
    from frostock import service
    from frostock.db import Database

    old = Database(tmp_path / "alt.db")
    freezer = service.create_freezer(old, {"name": "Truhe"})
    comp = service.create_compartment(old, {"freezer_id": freezer["id"], "number": 1})
    article = service.create_article(old, {"name": "Erbsen", "frozen_on": dt.date(2026, 12, 1),
                                           "compartment_id": comp["id"]}, None)
    cursor = service.sync_since(old, 0)["cursor"]
    old.conn.execute("ALTER TABLE article DROP COLUMN opened")
    old.conn.close()

    synced = []
    for _ in range(2):
        db = Database(tmp_path / "alt.db")
        synced.append(service.sync_since(db, cursor))
        cursor = synced[-1]["cursor"]
        db.conn.close()
    # Nach dem Update kommen alle Artikel einmal neu, beim nächsten Start nichts mehr
    assert [(a["id"], a["opened"], a["version"]) for a in synced[0]["articles"]] == [(article["id"], False, 1)]
    assert synced[1]["articles"] == []


def test_packungen_duerfen_nicht_null_sein(client, seeded):
    lasagne = seeded["lasagne"]
    r = client.patch(f"/api/v1/articles/{lasagne['id']}", json={"version": lasagne["version"], "packs": None})
    assert r.status_code == 422
