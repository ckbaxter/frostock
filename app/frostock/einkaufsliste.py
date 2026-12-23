"""Anbindung an die App „Einkaufsliste“: Listen lesen und entnommene Artikel darauf setzen.

Adresse und Token kommen aus EINKAUFSLISTE_URL und EINKAUFSLISTE_TOKEN. Fehlt eines davon, ist die Anbindung aus.
Der Token darf dort nur Listen lesen und Artikel anlegen (`make frostock-token` im Projekt einkaufsliste).
"""

from __future__ import annotations

import http.client
import json
import logging
import re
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


# Zählbare Einheiten mit ihrer Mehrzahl, wie die Einkaufsliste sie beim Eintippen erkennt
_COUNTABLE = {"stk": "stk", "stück": "stück", "st": "st", "pck": "pck", "pkg": "pkg", "päckchen": "päckchen",
              "bund": "bund", "becher": "becher", "beutel": "beutel", "packung": "packungen", "dose": "dosen",
              "flasche": "flaschen", "glas": "gläser", "kiste": "kisten", "kasten": "kästen", "tüte": "tüten",
              "rolle": "rollen"}


def increased(quantity: str | None) -> str | None:
    """Menge um eins erhöht: nichts → 2×, 2× → 3×, 1 Dose → 2 Dosen. None bei allem Unzählbaren wie „250 g“."""
    match = re.fullmatch(r"([0-9]{1,3})\s*(\D*)", (quantity or "1").strip())
    if match is None:
        return None
    number, unit = int(match[1]) + 1, match[2].strip()
    key = unit.lower()
    if key in ("", "×", "x", "mal"):
        return f"{number}×"
    if key in _COUNTABLE.values():
        return f"{number} {unit}"
    if key in _COUNTABLE:
        plural = _COUNTABLE[key]
        return f"{number} {plural.capitalize() if unit[0].isupper() else plural}"
    return None


def add(list_id: str, name: str, quantity: str | None = None) -> dict:
    """Artikel auf die Liste setzen. Stand er schon offen darauf, bleibt er unverändert, außer quantity ist angegeben."""
    if not enabled():
        raise ApiError(404, "not_found", "Die Einkaufsliste ist nicht eingerichtet.")
    item = _call("POST", "/items", {"storeId": list_id, "name": name, **({"quantity": quantity} if quantity else {})})
    # Eine ältere Einkaufsliste schickt alreadyOpen nicht mit, dann entfällt die Nachfrage
    already_open, current = bool(item.get("alreadyOpen")), item.get("quantity")
    return {"alreadyOpen": already_open, "quantity": current,
            "increasedQuantity": increased(current) if already_open else None}
