"""Schutz vor den Routen: Größenlimit für Anfragen und Sicherheits-Header für alle Antworten."""

from __future__ import annotations

from starlette.concurrency import run_in_threadpool
from starlette.datastructures import Headers, MutableHeaders
from starlette.responses import JSONResponse
from starlette.types import ASGIApp, Message, Receive, Scope, Send

from . import auth, config
from .db import Database
from .errors import ApiError

IMPORT_PATH = "/api/v1/import"

# Styles: Die Oberfläche setzt Farben über style-Attribute, deshalb 'unsafe-inline' nur dort, nie für Scripts.
CSP = ("default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; "
       "object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'")


def _error(status: int, code: str, message: str) -> JSONResponse:
    return JSONResponse({"error": code, "message": message}, status_code=status)


class BodyLimit:
    """Liest den Body höchstens bis zum Limit, bevor FastAPI ihn auswertet.

    FastAPI wertet JSON vor der Anmeldung aus. Ohne Limit könnte daher auch ein unbekanntes Gerät den Speicher füllen.
    Das hohe Limit für den Import gilt nur mit gültigem Token.
    """

    def __init__(self, app: ASGIApp, db: Database):
        self.app = app
        self.db = db

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        if scope["type"] != "http":
            return await self.app(scope, receive, send)
        headers = Headers(scope=scope)
        length = headers.get("content-length")
        if length is None and "transfer-encoding" not in headers:
            return await self.app(scope, receive, send)

        limit = config.MAX_BODY_BYTES
        if scope["path"] == IMPORT_PATH:
            try:
                await run_in_threadpool(auth.authenticate, self.db, auth.bearer_token(headers.get("authorization")))
            except ApiError as exc:
                return await _error(exc.status, exc.code, exc.message)(scope, receive, send)
            limit = config.MAX_IMPORT_BYTES

        too_large = _error(413, "too_large", "Die Anfrage ist zu groß.")
        if length is not None and length.isdigit() and int(length) > limit:
            return await too_large(scope, receive, send)

        body = bytearray()
        more = True
        while more:
            message = await receive()
            if message["type"] != "http.request":
                return  # Verbindung vor dem Ende der Anfrage abgebrochen
            body += message.get("body", b"")
            more = message.get("more_body", False)
            if len(body) > limit:
                return await too_large(scope, receive, send)

        sent = False

        async def replay() -> Message:
            nonlocal sent
            if sent:
                return await receive()
            sent = True
            return {"type": "http.request", "body": bytes(body), "more_body": False}

        await self.app(scope, replay, send)


class SecurityHeaders:
    def __init__(self, app: ASGIApp):
        self.app = app

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        if scope["type"] != "http":
            return await self.app(scope, receive, send)

        async def send_with_headers(message: Message) -> None:
            if message["type"] == "http.response.start":
                headers = MutableHeaders(scope=message)
                headers["Content-Security-Policy"] = CSP
                headers["X-Content-Type-Options"] = "nosniff"
                headers["X-Frame-Options"] = "DENY"
                headers["Referrer-Policy"] = "no-referrer"
                if scope["path"].startswith("/api/"):
                    headers.setdefault("Cache-Control", "no-store")
            await send(message)

        await self.app(scope, receive, send_with_headers)
