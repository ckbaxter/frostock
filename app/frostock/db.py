"""SQLite: Schema, Transaktionen und die globale Änderungsnummer (seq).

Eine Verbindung für den ganzen Prozess, Zugriffe laufen über ein Lock. Schreibende Vorgänge laufen in einer
Transaktion (db.tx), lesende in db.read. Verschachtelte Transaktionen gibt es nicht.
"""

from __future__ import annotations

import secrets
import sqlite3
import threading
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

CREATE TABLE IF NOT EXISTS shopping_item (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    note TEXT,
    done INTEGER NOT NULL DEFAULT 0,
    version INTEGER NOT NULL,
    seq INTEGER NOT NULL,
    updated_at TEXT NOT NULL,
    deleted_at TEXT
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


class Database:
    def __init__(self, path: Path):
        path.parent.mkdir(parents=True, exist_ok=True)
        self.path = path
        self.lock = threading.RLock()
        self.conn = sqlite3.connect(path, check_same_thread=False, isolation_level=None)
        self.conn.row_factory = sqlite3.Row
        self.conn.execute("PRAGMA foreign_keys = ON")
        self.conn.execute("PRAGMA journal_mode = WAL")
        self.conn.executescript(SCHEMA)
        self.conn.execute("INSERT OR IGNORE INTO meta (key, value) VALUES ('seq', '0')")
        self.conn.execute("INSERT OR IGNORE INTO meta (key, value) VALUES ('epoch', ?)", (secrets.token_hex(8),))
        self.conn.execute("INSERT OR IGNORE INTO settings (key, value) VALUES ('soonDays', '30')")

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
