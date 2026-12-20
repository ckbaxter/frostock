"""Gemeinsame Testhilfen: jeder Test bekommt eine frische Datenbank in einem temporären Ordner."""

import os
import tempfile
from pathlib import Path

import pytest

# Der Modulimport legt die Standard-App an. Der Datenordner zeigt deshalb auf einen Wegwerf-Ordner.
os.environ.setdefault("FROSTOCK_DATA_DIR", tempfile.mkdtemp(prefix="frostock-test-"))

from fastapi.testclient import TestClient  # noqa: E402

from frostock.main import create_app  # noqa: E402
from frostock import auth  # noqa: E402

WEB_DIR = Path(__file__).resolve().parents[1] / "web"


@pytest.fixture()
def client(tmp_path):
    app = create_app(data_dir=tmp_path, web_dir=WEB_DIR)
    with TestClient(app) as c:
        code = auth.create_pairing_code(app.state.db)["code"]
        pairing = c.post("/api/v1/devices/pair", json={"code": code, "name": "Test-iPad"}).json()
        c.headers["Authorization"] = f"Bearer {pairing['token']}"
        yield c


@pytest.fixture()
def seeded(client):
    """Ein Gefrierschrank mit zwei Fächern, zwei Kategorien (Haupt und Unter) und drei Artikeln."""
    freezer = client.post("/api/v1/freezers", json={"name": "Truhe Test"}).json()
    comp1 = client.post("/api/v1/compartments", json={"freezerId": freezer["id"], "number": 1}).json()
    comp2 = client.post("/api/v1/compartments", json={"freezerId": freezer["id"], "number": 2}).json()
    fleisch = client.post("/api/v1/categories", json={"name": "Fleisch", "color": "#B91C1C"}).json()
    rind = client.post("/api/v1/categories", json={"name": "Rindfleisch", "color": "#F9A95A",
                                                   "parentId": fleisch["id"]}).json()
    gemuese = client.post("/api/v1/categories", json={"name": "Gemüse", "color": "#3D8B40"}).json()
    lasagne = client.post("/api/v1/articles", json={
        "name": "Lasagne", "packs": 2, "portions": 4, "frozenOn": "2026-12-20",
        "compartmentId": comp1["id"], "categoryIds": [rind["id"]]}).json()
    erbsen = client.post("/api/v1/articles", json={
        "name": "Erbsen", "packs": 1, "frozenOn": "2026-01-10", "compartmentId": comp2["id"],
        "categoryIds": [gemuese["id"]]}).json()
    return {"freezer": freezer, "comp1": comp1, "comp2": comp2, "fleisch": fleisch, "rind": rind,
            "gemuese": gemuese, "lasagne": lasagne, "erbsen": erbsen}
