"""Gerätekopplung und Token-Prüfung. Keine Benutzerkonten: jedes Gerät hat einen eigenen Token.

Ablauf: Auf dem Server (Log oder `python -m frostock.cli new-code`) entsteht ein sechsstelliger Code, gültig
5 Minuten. Das neue Gerät sendet ihn mit seinem Namen an POST /devices/pair und bekommt den Token. Der Token wird
nur einmal ausgegeben und als SHA-256-Hash gespeichert.
"""

from __future__ import annotations

import datetime as dt
import hashlib
import secrets
import sqlite3
import uuid

from . import config
from .db import Database
from .errors import ApiError


def _now() -> dt.datetime:
    return dt.datetime.now(dt.timezone.utc)


def _iso(value: dt.datetime) -> str:
    return value.strftime("%Y-%m-%dT%H:%M:%SZ")


def _hash(value: str) -> str:
    return hashlib.sha256(value.encode("utf-8")).hexdigest()


def create_pairing_code(db: Database) -> dict:
    code = f"{secrets.randbelow(1_000_000):06d}"
    expires = _now() + dt.timedelta(seconds=config.PAIRING_TTL_SECONDS)
    with db.tx() as conn:
        conn.execute("DELETE FROM pairing_code")  # immer nur ein gültiger Code gleichzeitig
        conn.execute("INSERT INTO pairing_code (code_hash, expires_at) VALUES (?, ?)", (_hash(code), _iso(expires)))
    return {"code": code, "expiresAt": _iso(expires)}


def pair_device(db: Database, code: str, name: str) -> dict:
    # Fehler werden erst nach dem Commit geworfen, sonst würde der Fehlversuch-Zähler zurückgerollt.
    with db.tx() as conn:
        row = conn.execute("SELECT * FROM pairing_code WHERE used = 0 ORDER BY expires_at DESC LIMIT 1").fetchone()
        if row is None or row["expires_at"] < _iso(_now()):
            expired = True
        else:
            expired = False
            if row["code_hash"] != _hash(code):
                attempts = row["attempts"] + 1
                conn.execute("UPDATE pairing_code SET attempts = ?, used = ? WHERE code_hash = ?",
                             (attempts, 1 if attempts >= config.PAIRING_MAX_ATTEMPTS else 0, row["code_hash"]))
                wrong = True
            else:
                wrong = False
                conn.execute("UPDATE pairing_code SET used = 1 WHERE code_hash = ?", (row["code_hash"],))
                token = secrets.token_urlsafe(32)
                device_id = str(uuid.uuid4())
                conn.execute(
                    "INSERT INTO device (id, name, token_hash, created_at) VALUES (?, ?, ?, ?)",
                    (device_id, name, _hash(token), _iso(_now())),
                )
    if expired:
        raise ApiError(400, "code_invalid", "Der Kopplungscode ist abgelaufen oder schon verbraucht.")
    if wrong:
        raise ApiError(400, "code_invalid", "Der Kopplungscode stimmt nicht.")
    return {"token": token, "deviceId": device_id}


def bearer_token(header: str | None) -> str | None:
    header = header or ""
    return header[7:].strip() if header.lower().startswith("bearer ") else None


def authenticate(db: Database, token: str | None) -> dict:
    """Gibt das Gerät zurück oder wirft unauthorized."""
    if not token:
        raise ApiError(401, "unauthorized", "Es fehlt die Anmeldung.")
    with db.read() as conn:
        row = conn.execute(
            "SELECT * FROM device WHERE token_hash = ? AND revoked_at IS NULL", (_hash(token),)
        ).fetchone()
    if row is None:
        raise ApiError(401, "unauthorized", "Die Anmeldung ist ungültig.")
    return {"id": row["id"], "name": row["name"], "last_seen_at": row["last_seen_at"]}


def touch_device(db: Database, device: dict) -> None:
    """„Zuletzt aktiv“ merken, aber nicht bei jeder Anfrage schreiben."""
    limit = _iso(_now() - dt.timedelta(seconds=config.LAST_SEEN_INTERVAL_SECONDS))
    if device["last_seen_at"] is not None and device["last_seen_at"] > limit:
        return
    with db.tx() as conn:
        conn.execute("UPDATE device SET last_seen_at = ? WHERE id = ?", (_iso(_now()), device["id"]))


def is_active(db: Database, device_id: str) -> bool:
    with db.read() as conn:
        return conn.execute("SELECT 1 FROM device WHERE id = ? AND revoked_at IS NULL",
                            (device_id,)).fetchone() is not None


def list_devices(db: Database) -> list[dict]:
    with db.read() as conn:
        rows = conn.execute("SELECT id, name, created_at, last_seen_at FROM device "
                            "WHERE revoked_at IS NULL ORDER BY created_at").fetchall()
        return [{"id": r["id"], "name": r["name"], "createdAt": r["created_at"], "lastSeenAt": r["last_seen_at"]}
                for r in rows]


def revoke_device(db: Database, device_id: str) -> None:
    with db.tx() as conn:
        row = conn.execute("SELECT id FROM device WHERE id = ? AND revoked_at IS NULL", (device_id,)).fetchone()
        if row is None:
            raise ApiError(404, "not_found", "Das Gerät wurde nicht gefunden.")
        conn.execute("UPDATE device SET revoked_at = ? WHERE id = ?", (_iso(_now()), device_id))


def has_devices(conn: sqlite3.Connection) -> bool:
    return conn.execute("SELECT 1 FROM device WHERE revoked_at IS NULL LIMIT 1").fetchone() is not None
