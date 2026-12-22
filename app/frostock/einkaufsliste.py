"""Anbindung an die App „Einkaufsliste“: Listen lesen und entnommene Artikel darauf setzen.

Adresse und Token kommen aus EINKAUFSLISTE_URL und EINKAUFSLISTE_TOKEN. Fehlt eines davon, ist die Anbindung aus.
Der Token darf dort nur Listen lesen und Artikel anlegen (`make frostock-token` im Projekt einkaufsliste).
"""

from __future__ import annotations

import http.client
import json
import logging
import urllib.error
import urllib.request

from . import config
from .errors import ApiError

log = logging.getLogger("frostock")


class _NoRedirect(urllib.request.HTTPRedirectHandler):
    """Weiterleitungen nicht folgen, sonst ginge der Token womöglich an eine fremde Adresse."""

    def redirect_request(self, *args, **kwargs):
        return None


_opener = urllib.request.build_opener(_NoRedirect)


def enabled() -> bool:
    return bool(config.EINKAUFSLISTE_URL and config.EINKAUFSLISTE_TOKEN)


def _call(method: str, path: str, body: dict | None = None):
    request = urllib.request.Request(
        f"{config.EINKAUFSLISTE_URL}/api/v1{path}", method=method,
        data=json.dumps(body).encode("utf-8") if body is not None else None,
        headers={"Authorization": f"Bearer {config.EINKAUFSLISTE_TOKEN}", "Content-Type": "application/json"},
    )
    try:
        with _opener.open(request, timeout=config.EINKAUFSLISTE_TIMEOUT_SECONDS) as response:
            return json.loads(response.read(config.MAX_BODY_BYTES))
    except urllib.error.HTTPError as exc:
        log.warning("Einkaufsliste antwortet mit %s", exc.code)
        message = {401: "Der Zugang zur Einkaufsliste ist gesperrt. Bitte einen neuen Token eintragen.",
                   404: "Diese Einkaufsliste gibt es nicht mehr."}.get(exc.code, "Die Einkaufsliste meldet einen Fehler.")
    except (OSError, ValueError, http.client.HTTPException) as exc:
        log.warning("Einkaufsliste nicht erreichbar: %s", type(exc).__name__)
        message = "Die Einkaufsliste ist nicht erreichbar."
    raise ApiError(502, "shopping_unavailable", message)


def lists() -> dict:
    if not enabled():
        return {"enabled": False, "lists": []}
    return {"enabled": True, "lists": [{"id": s["id"], "name": s["name"]} for s in _call("GET", "/stores")]}


def add(list_id: str, name: str) -> None:
    if not enabled():
        raise ApiError(404, "not_found", "Die Einkaufsliste ist nicht eingerichtet.")
    _call("POST", "/items", {"storeId": list_id, "name": name})
