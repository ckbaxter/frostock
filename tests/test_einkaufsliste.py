"""Anbindung an die App „Einkaufsliste“, gegen einen kleinen nachgestellten Server."""

import json
import sqlite3
import threading
from http.server import BaseHTTPRequestHandler, HTTPServer

import pytest

from frostock import config
from frostock.db import Database


class Stub(BaseHTTPRequestHandler):
    def _answer(self):
        body = self.rfile.read(int(self.headers.get("Content-Length") or 0))
        self.server.seen.append((self.command, self.path, self.headers["Authorization"], json.loads(body or "null")))
        status, answer = self.server.answer
        self.send_response(status)
        if status == 302:
            self.send_header("Location", "/woanders")
        self.end_headers()
        self.wfile.write(answer.encode())

    do_GET = do_POST = _answer

    def log_message(self, *_):
        pass


@pytest.fixture()
def shop(monkeypatch):
    server = HTTPServer(("127.0.0.1", 0), Stub)
    server.seen, server.answer = [], (200, "[]")
    threading.Thread(target=server.serve_forever, daemon=True).start()
    monkeypatch.setattr(config, "EINKAUFSLISTE_URL", f"http://127.0.0.1:{server.server_port}")
    monkeypatch.setattr(config, "EINKAUFSLISTE_TOKEN", "geheim")
    yield server
    server.shutdown()
    server.server_close()


def test_ohne_einrichtung_ist_die_anbindung_aus(client, monkeypatch):
    monkeypatch.setattr(config, "EINKAUFSLISTE_URL", "")
    assert client.get("/api/v1/shopping-lists").json() == {"enabled": False, "lists": []}
    assert client.post("/api/v1/shopping-lists/x/items", json={"name": "Lasagne"}).status_code == 404


def test_listen_und_artikel(client, shop):
    shop.answer = (200, json.dumps([{"id": "r", "name": "Rewe"}]))
    assert client.get("/api/v1/shopping-lists").json() == {"enabled": True, "lists": [{"id": "r", "name": "Rewe"}]}
    shop.answer = (201, "{}")
    assert client.post("/api/v1/shopping-lists/r/items", json={"name": "Lasagne"}).status_code == 204
    assert shop.seen == [("GET", "/api/v1/stores", "Bearer geheim", None),
                         ("POST", "/api/v1/items", "Bearer geheim", {"storeId": "r", "name": "Lasagne"})]


@pytest.mark.parametrize("answer, text", [
    ((401, "{}"), "neuen Token"), ((404, "{}"), "gibt es nicht mehr"), ((500, "geheimes Detail"), "meldet einen Fehler"),
    ((200, "<html>"), "nicht erreichbar"), ((302, ""), "meldet einen Fehler"),
])
def test_fehler_der_einkaufsliste(client, shop, answer, text):
    shop.answer = answer
    r = client.get("/api/v1/shopping-lists")
    assert r.status_code == 502 and r.json()["error"] == "shopping_unavailable"
    assert text in r.json()["message"] and "geheim" not in r.text
    assert len(shop.seen) == 1, "Weiterleitungen dürfen den Token nicht weitertragen"


def test_nicht_erreichbar(client, monkeypatch):
    monkeypatch.setattr(config, "EINKAUFSLISTE_URL", "http://127.0.0.1:1")
    monkeypatch.setattr(config, "EINKAUFSLISTE_TOKEN", "x")
    assert client.get("/api/v1/shopping-lists").status_code == 502


def test_ohne_anmeldung_kein_zugriff(client, shop):
    client.headers.pop("Authorization")
    assert client.get("/api/v1/shopping-lists").status_code == 401
    assert client.post("/api/v1/shopping-lists/r/items", json={"name": "x"}).status_code == 401
    assert shop.seen == []


def test_alte_einkaufsliste_wird_entfernt_und_vorher_gesichert(tmp_path):
    path = tmp_path / "frostock.db"
    old = sqlite3.connect(path)
    old.execute("CREATE TABLE shopping_item (id TEXT, name TEXT, deleted_at TEXT)")
    old.execute("INSERT INTO shopping_item VALUES ('1', 'Brot', NULL)")
    old.commit(), old.close()
    db = Database(path)
    assert not db.conn.execute("SELECT 1 FROM sqlite_master WHERE name = 'shopping_item'").fetchone()
    saved = sqlite3.connect(tmp_path / "vor-einkaufsliste.db")
    assert saved.execute("SELECT name FROM shopping_item").fetchall() == [("Brot",)]
