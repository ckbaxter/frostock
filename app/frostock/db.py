"""SQLite: Schema, Transaktionen und die globale Änderungsnummer (seq).

Eine Verbindung für den ganzen Prozess, Zugriffe laufen über ein Lock. Schreibende Vorgänge laufen in einer
Transaktion (db.tx), lesende in db.read. Verschachtelte Transaktionen gibt es nicht.
"""

from __future__ import annotations

import datetime as dt
import secrets
import sqlite3
import threading
import uuid
from contextlib import contextmanager
from pathlib import Path
from typing import Iterator

SCHEMA = """
CREATE TABLE IF NOT EXISTS meta (key TEXT PRIMARY KEY, value TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS settings (key TEXT PRIMARY KEY, value TEXT NOT NULL);

CREATE TABLE IF NOT EXISTS freezer (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    sort_order INTEGER NOT NULL DEFAULT 0,
    version INTEGER NOT NULL,
    seq INTEGER NOT NULL,
    updated_at TEXT NOT NULL,
    deleted_at TEXT
);

CREATE TABLE IF NOT EXISTS compartment (
    id TEXT PRIMARY KEY,
    freezer_id TEXT NOT NULL REFERENCES freezer(id),
    number INTEGER NOT NULL,
    label TEXT,
    version INTEGER NOT NULL,
    seq INTEGER NOT NULL,
    updated_at TEXT NOT NULL,
    deleted_at TEXT
);
CREATE UNIQUE INDEX IF NOT EXISTS compartment_number
    ON compartment (freezer_id, number) WHERE deleted_at IS NULL;

CREATE TABLE IF NOT EXISTS category (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    color TEXT NOT NULL,
    parent_id TEXT REFERENCES category(id),
    sort_order INTEGER NOT NULL DEFAULT 0,
    version INTEGER NOT NULL,
    seq INTEGER NOT NULL,
    updated_at TEXT NOT NULL,
    deleted_at TEXT
);

CREATE TABLE IF NOT EXISTS article (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    packs INTEGER NOT NULL,
    grams INTEGER,
    portions INTEGER,
    opened INTEGER NOT NULL DEFAULT 0,
    frozen_on TEXT NOT NULL,
    best_before TEXT NOT NULL,
    note TEXT,
    compartment_id TEXT NOT NULL REFERENCES compartment(id),
    version INTEGER NOT NULL,
    seq INTEGER NOT NULL,
    updated_at TEXT NOT NULL,
    deleted_at TEXT
);

CREATE TABLE IF NOT EXISTS article_category (
    article_id TEXT NOT NULL REFERENCES article(id),
    category_id TEXT NOT NULL REFERENCES category(id),
    PRIMARY KEY (article_id, category_id)
);

CREATE TABLE IF NOT EXISTS movement (
    id TEXT PRIMARY KEY,
    article_id TEXT,
    article_name TEXT NOT NULL,
    kind TEXT NOT NULL,
    field TEXT,
    delta INTEGER,
    from_compartment_id TEXT,
    to_compartment_id TEXT,
    device TEXT,
    at TEXT NOT NULL,
    seq INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS device (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    token_hash TEXT NOT NULL UNIQUE,
    created_at TEXT NOT NULL,
    last_seen_at TEXT,
    revoked_at TEXT
);

CREATE TABLE IF NOT EXISTS pairing_code (
    code_hash TEXT PRIMARY KEY,
    expires_at TEXT NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    used INTEGER NOT NULL DEFAULT 0
);
"""


# Standardkategorien nach Frizor (Hauptkategorie, Unterkategorien). Farben sind Näherungen aus dem Screenshot
# und lassen sich in der App jederzeit ändern. Angelegt wird einmal beim ersten Start einer Datenbank.
DEFAULT_CATEGORIES = [
    ("Vorspeisen", "#2196F3", []),
    ("Gemüse", "#3D8B40", [("Kräuter", "#1B5E20")]),
    ("Fleisch", "#B91C1C", [
        ("Schweinefleisch", "#F7B98B"), ("Rindfleisch", "#F9A95A"), ("Geflügel", "#FF9F30"),
        ("Anderes Fleisch", "#FF8000"), ("Grillfleisch", "#FF00FF"),
    ]),
    ("Fische", "#F0A0A0", []),
    ("Beilagen", "#8B4513", []),
    ("Einzelne Gerichte", "#800080", []),
    ("Desserts", "#008080", []),
    ("Vielfältig", "#888888", []),
]


def _insert_category(conn: sqlite3.Connection, name: str, color: str, parent_id: str | None, sort_order: int) -> str:
    seq = int(conn.execute("SELECT value FROM meta WHERE key = 'seq'").fetchone()[0]) + 1
    conn.execute("UPDATE meta SET value = ? WHERE key = 'seq'", (str(seq),))
    cat_id = str(uuid.uuid4())
    now = dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    conn.execute(
        "INSERT INTO category (id, name, color, parent_id, sort_order, version, seq, updated_at, deleted_at) "
        "VALUES (?, ?, ?, ?, ?, 1, ?, ?, NULL)",
        (cat_id, name, color, parent_id, sort_order, seq, now),
    )
    return cat_id


def seed_default_categories(conn: sqlite3.Connection) -> None:
    if conn.execute("SELECT 1 FROM meta WHERE key = 'categories_seeded'").fetchone():
        return
    order = 0
    for name, color, subs in DEFAULT_CATEGORIES:
        parent = _insert_category(conn, name, color, None, order)
        order += 1
        for sub_name, sub_color in subs:
            _insert_category(conn, sub_name, sub_color, parent, order)
            order += 1
    conn.execute("INSERT INTO meta (key, value) VALUES ('categories_seeded', '1')")


class Database:
    def __init__(self, path: Path):
        path.parent.mkdir(parents=True, exist_ok=True)
        self.path = path
        self.lock = threading.RLock()
        self.conn = sqlite3.connect(path, check_same_thread=False, isolation_level=None)
        self.conn.row_factory = sqlite3.Row
        self.conn.execute("PRAGMA foreign_keys = ON")
        self.conn.execute("PRAGMA journal_mode = WAL")
        self._drop_shopping_list()
        self.conn.executescript(SCHEMA)
        self._add_opened()
        self.conn.execute("INSERT OR IGNORE INTO meta (key, value) VALUES ('seq', '0')")
        self.conn.execute("INSERT OR IGNORE INTO meta (key, value) VALUES ('epoch', ?)", (secrets.token_hex(8),))
        self.conn.execute("INSERT OR IGNORE INTO settings (key, value) VALUES ('soonDays', '30')")
        seed_default_categories(self.conn)

    def _drop_shopping_list(self) -> None:
        """Bis Version 1.2 gab es eine eigene Einkaufsliste. Vor dem Entfernen bleibt einmalig eine Sicherung liegen."""
        if not self.conn.execute("SELECT 1 FROM sqlite_master WHERE name = 'shopping_item'").fetchone():
            return
        if self.conn.execute("SELECT 1 FROM shopping_item WHERE deleted_at IS NULL LIMIT 1").fetchone():
            target = self.path.with_name("vor-einkaufsliste.db")
            if not target.exists():
                self.conn.execute("VACUUM INTO ?", (str(target),))
        self.conn.execute("DROP TABLE shopping_item")

    def _add_opened(self) -> None:
        """Bis Version 1.5 ließ sich nicht markieren, ob eine Packung angebrochen ist."""
        if any(col["name"] == "opened" for col in self.conn.execute("PRAGMA table_info(article)")):
            return
        self.conn.execute("ALTER TABLE article ADD COLUMN opened INTEGER NOT NULL DEFAULT 0")
        # Laufende Clients sollen das neue Feld gleich bekommen: Beim nächsten Abruf gelten alle Artikel als geändert
        self.conn.execute("DELETE FROM meta WHERE key = 'status_day'")

    @contextmanager
    def tx(self) -> Iterator[sqlite3.Connection]:
        with self.lock:
            self.conn.execute("BEGIN IMMEDIATE")
            try:
                yield self.conn
            except BaseException:
                self.conn.execute("ROLLBACK")
                raise
            else:
                self.conn.execute("COMMIT")

    @contextmanager
    def read(self) -> Iterator[sqlite3.Connection]:
        with self.lock:
            yield self.conn

    def current_seq(self) -> int:
        with self.lock:
            return int(self.conn.execute("SELECT value FROM meta WHERE key = 'seq'").fetchone()[0])

    def current_epoch(self) -> str:
        with self.lock:
            return self.conn.execute("SELECT value FROM meta WHERE key = 'epoch'").fetchone()[0]
