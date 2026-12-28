# Frostock – Datenmodell und API

Diese Beschreibung gilt für Server (`app/`), Weboberfläche (`web/`) und Android-App (`android/`). Sie ist verbindlich: Änderungen daran zuerst hier, dann im Code.

## Grundregeln

- Basis-Pfad: `/api/v1`. Alles als JSON in UTF-8.
- Datumsangaben: `YYYY-MM-DD`. Zeitstempel: ISO 8601 in UTC, z. B. `2026-12-20T18:00:00Z`.
- IDs: UUID v4, vom Server vergeben.
- Authentifizierung: `Authorization: Bearer <token>`. Ausnahmen: `GET /health` und `POST /devices/pair`.
- Jeder gespeicherte Datensatz hat `id`, `version` (startet bei 1, steigt bei jeder Änderung), `seq` (Änderungsnummer, vom Server vergeben, global steigend), `updatedAt` und `deletedAt` (null oder Zeitstempel bei Löschung).
- Gelöschte Datensätze bleiben als Tombstone erhalten (`deletedAt` gesetzt), damit andere Geräte die Löschung mitbekommen.
- Fehler: `{"error": "<code>", "message": "<kurz, deutsch>"}` mit passendem HTTP-Status.

| Code | HTTP | Bedeutung |
|---|---|---|
| `unauthorized` | 401 | Token fehlt oder ist ungültig |
| `not_found` | 404 | Datensatz existiert nicht |
| `validation_error` | 422 | Eingabe ungültig (Feld steht in `fields`) |
| `version_conflict` | 409 | Datensatz wurde inzwischen geändert; `current` enthält den aktuellen Stand |
| `too_large` | 413 | Anfrage größer als 64 KB (Import: 32 MB) |
| `in_use` | 409 | Löschen nicht möglich, weil noch Artikel, Fächer oder Unterkategorien daran hängen |
| `shopping_unavailable` | 502 | Die App „Einkaufsliste“ ist nicht erreichbar oder lehnt ab |
| `code_invalid` | 400 | Kopplungscode falsch, verbraucht oder abgelaufen |

## Datenmodell

| Tabelle | Felder |
|---|---|
| `freezer` | `id`, `name` (1–40 Zeichen), `sortOrder` |
| `compartment` | `id`, `freezerId`, `number` (ganze Zahl ≥ 1, eindeutig je Gerät), `label` (optional) |
| `category` | `id`, `name` (1–40), `color` (`#RRGGBB`), `parentId` (null = Hauptkategorie, sonst Verweis auf Hauptkategorie), `sortOrder` |
| `article` | `id`, `name` (1–80), `packs` (≥ 0), `grams` (optional, ≥ 0), `portions` (optional, ≥ 0), `opened` (eine Packung ist angebrochen, Standard `false`), `frozenOn`, `bestBefore`, `note` (optional, ≤ 500), `compartmentId`, `categoryIds` (Liste) |
| `movement` | `id`, `articleId`, `articleName` (Kopie, bleibt nach Löschung lesbar), `kind` (`create`, `adjust`, `move`, `open` und `close` für die Markierung „angebrochen“, `delete`), `field` (bei `adjust`: `packs`, `grams` oder `portions`), `delta`, `fromCompartmentId`, `toCompartmentId`, `device`, `at` |
| `setting` | `soonDays` (Standard 30), serverweit. Der Server erzeugt beim Anlegen zudem eine Epoch-Kennung für den Sync |
| `device` | `id`, `name`, `createdAt`, `lastSeenAt` (der Token-Hash wird nie ausgegeben) |

Abgeleitete Felder (nur in Antworten, nicht gespeichert):

- Artikel: `status` (`ok`, `soon`, `expired`), `daysLeft` (Tage bis zum Haltbarkeitsdatum, negativ bei Abgelaufen), `color` (Farbe der Unterkategorie, sonst der Hauptkategorie, sonst neutrales Grau `#6B7280`), `textColor` (`#000000` oder `#FFFFFF`, je nach Kontrast, auf grauen Tönen bis mittlerer Helligkeit immer weiß; die Berechnung macht der Server, damit alle Clients gleich sind).
- `status`: `expired`, wenn `daysLeft < 0`; `soon`, wenn `daysLeft <= soonDays`; sonst `ok`.

### Regeln

- `bestBefore` ist standardmäßig `frozenOn` plus 6 Monate (Monatsende beachten, z. B. 31.08. → 28.02./29.02.). Der Client darf es beim Anlegen überschreiben.
- Eine Kategorie hat höchstens zwei Ebenen. Eine Unterkategorie darf nicht selbst Elternteil sein.
- Ein Artikel kann mehreren Kategorien zugeordnet sein. Die Kategorien müssen nicht auf einer Ebene liegen.
- Die Anzahl `packs` darf nie unter 0 fallen. Ein Artikel mit 0 Packungen bleibt bestehen und wird in der Liste als „leer“ angezeigt, bis er gelöscht wird.
- `opened` heißt: Genau eine Packung ist angebrochen, egal wie viele es sind. Sinkt `packs` (per `adjust` oder `PATCH`), wird `opened` wieder `false`, denn die offene Packung wird zuerst aufgebraucht. Bei 0 Packungen gibt `opened: true` einen Fehler 422. Beim Anlegen lässt es sich nicht setzen.
- Fach-Nummern sind je Gerät eindeutig.
- Ein Gefrierschrank mit Artikeln oder ein Fach mit Artikeln kann nicht gelöscht werden (`in_use`). Vorher umbuchen oder entnehmen. Leere Fächer eines Gefrierschranks werden beim Löschen des Schranks mit entfernt.
- Eine Hauptkategorie mit Unterkategorien kann nicht gelöscht werden (`in_use`). Beim Löschen einer Kategorie verlieren Artikel nur die Zuordnung.

## Endpunkte

### Gesundheit und Geräte

| Methode | Pfad | Zweck |
|---|---|---|
| GET | `/health` | `{"status": "ok", "version": "0.1.0"}`, ohne Anmeldung |
| POST | `/devices/codes` | Neuen Kopplungscode erzeugen (mit Token). Antwort `{"code": "123456", "expiresAt": "…"}`, gültig 5 Minuten, einmal verwendbar |
| POST | `/devices/pair` | Gerät koppeln (ohne Token). Body `{"code": "123456", "name": "iPad"}`. Antwort `{"token": "…", "deviceId": "…"}`. Der Token wird nur hier einmal ausgegeben |
| GET | `/devices` | Gekoppelte Geräte |
| DELETE | `/devices/{id}` | Gerät abmelden (Token wird ungültig). `me` steht für das anfragende Gerät |

Beim ersten Start ohne gekoppeltes Gerät schreibt der Server einen Kopplungscode ins Log. Später: `make new-code` auf dem Docker-Host oder auf einem gekoppelten Gerät unter Einstellungen, „Weiteres Gerät koppeln“. Der Code ist 5 Minuten gültig. Nach 5 Fehlversuchen wird der Code ungültig.

### Bestand

| Methode | Pfad | Zweck |
|---|---|---|
| GET | `/freezers` | Gefriergeräte |
| POST | `/freezers` | Anlegen: `{"name": "…", "sortOrder": 0}` |
| PATCH | `/freezers/{id}` | Ändern, mit `version` |
| DELETE | `/freezers/{id}?version=…` | Löschen (Tombstone), nur ohne Artikel |
| GET | `/compartments?freezerId=…` | Fächer eines Geräts |
| POST | `/compartments` | Anlegen: `{"freezerId": "…", "number": 1, "label": null}` |
| PATCH | `/compartments/{id}` | Ändern, mit `version` |
| DELETE | `/compartments/{id}?version=…` | Löschen, nur ohne Artikel |
| GET | `/articles` | Liste mit Filtern, siehe unten |
| GET | `/articles/{id}` | Einzelner Artikel |
| POST | `/articles` | Anlegen (Felder siehe Modell) |
| PATCH | `/articles/{id}` | Ändern (Name, Notiz, Einfrierdatum, Haltbarkeit, Kategorien, Mengen `packs`/`grams`/`portions`, `opened`), mit `version`. `grams` und `portions` lassen sich nachträglich setzen oder mit `null` entfernen; geänderte Mengen erscheinen im Verlauf |
| DELETE | `/articles/{id}?version=…` | Löschen (Tombstone) |
| POST | `/articles/{id}/adjust` | Menge ändern: `{"field": "packs", "delta": -1, "version": 3}`. Ergebnis: aktualisierter Artikel. Das Feld `addToShopping` älterer Apps wird angenommen, hat aber keine Wirkung mehr |
| POST | `/articles/{id}/move` | Umbuchen: `{"compartmentId": "…", "version": 3}` |
| GET | `/movements?articleId=…&limit=50` | Verlauf, neueste zuerst |

Filter für `GET /articles`:

- `q`: Suche im Namen und in der Notiz (Groß-/Kleinschreibung egal)
- `freezerId`, `compartmentId`
- `categoryId`: mehrfach möglich, z. B. `categoryId=a&categoryId=b`. Mehrere Werte wirken als ODER. Wird eine Hauptkategorie gewählt, zählen ihre Unterkategorien mit.
- `status`: mehrfach möglich (`soon`, `expired`, `ok`, `empty` für 0 Packungen)
- `sort`: `bestBefore` (Standard), `name`, `frozenOn`

### Kategorien

| Methode | Pfad | Zweck |
|---|---|---|
| GET | `/categories` | Alle Kategorien (Hauptkategorien mit Unterkategorien, flach mit `parentId`) |
| POST | `/categories` | Anlegen: `{"name": "…", "color": "#3D8B40", "parentId": null}` |
| PATCH | `/categories/{id}` | Ändern, mit `version` |
| DELETE | `/categories/{id}?version=…` | Löschen |

### Einkaufsliste

Frostock hat keine eigene Einkaufsliste mehr, sondern setzt Artikel auf Wunsch auf eine Liste der App [Einkaufsliste](https://github.com/ckbaxter/einkaufsliste). Der Server spricht mit ihr, die Geräte kennen weder Adresse noch Token. Eingerichtet wird das mit `EINKAUFSLISTE_URL` und `EINKAUFSLISTE_TOKEN`.

| Methode | Pfad | Zweck |
|---|---|---|
| GET | `/shopping-lists` | `{"enabled": true, "lists": [{"id": "…", "name": "Rewe"}]}`. Ohne Einrichtung `enabled: false` |
| POST | `/shopping-lists/{id}/items` | `{"name": "Lasagne", "quantity": null}` auf die Liste setzen → `{"alreadyOpen": true, "quantity": null, "increasedQuantity": "2×"}`. Steht der Artikel schon offen darauf, ändert sich ohne `quantity` nichts |

Nach dem Entnehmen (weniger Packungen) und nach dem Löschen fragt der Client, auf welche Liste der Artikel soll, „Auf keine“ ist immer möglich. Entnommen ist er zu diesem Zeitpunkt schon.

Ist `alreadyOpen` true, fragt der Client, ob die Menge auf `increasedQuantity` steigen soll, und schickt bei Ja dieselbe Anfrage mit dieser `quantity`. `increasedQuantity` ist null, wenn sich die Menge nicht zählen lässt (z. B. „250 g“). Dann erscheint nur ein Hinweis, dass der Artikel schon auf der Liste steht. `alreadyOpen` braucht die nächste Version der Einkaufsliste nach 0.1.0, bei älteren ist es immer false.

Ist die Einkaufsliste nicht erreichbar (`502` nach höchstens 3 Sekunden), erscheint nur ein Hinweis.

### Einstellungen

| Methode | Pfad | Zweck |
|---|---|---|
| GET | `/settings` | `{"soonDays": 30}` |
| PATCH | `/settings` | Ändern, z. B. `{"soonDays": 14}` |

Die Ansichtsdichte (dicht/großzügig) ist eine Einstellung des jeweiligen Geräts und liegt nicht auf dem Server.

## Synchronisation

- `GET /sync?since=<cursor>` liefert alle Datensätze mit `seq > cursor`, auch Tombstones. Antwort: `{"cursor": 1234, "epoch": "a1b2…", "freezers": [...], "compartments": [...], "categories": [...], "articles": [...], "settings": {...}, "movements": [...]}`. Beim ersten Abruf `since=0`.
- `status`, `daysLeft` und `color` leitet der Server ab. Ändert sich ihre Grundlage (neuer Tag, `soonDays`, Kategorie), bekommen die betroffenen Artikel eine neue `seq` und kommen mit dem nächsten Abruf. Ihre `version` bleibt gleich.
- Der Client speichert `cursor` und `epoch` und schickt den Cursor beim nächsten Abruf mit.
- Ändert sich die `epoch` (etwa nach einem Import), verwirft der Client seinen gesamten lokalen Stand und holt mit `since=0` neu ab. Denn ein Import entfernt Datensätze, ohne Tombstones zu hinterlassen.
- `GET /events` ist ein Server-Sent-Events-Strom mit dem Ereignis `changed` (Daten: `{"cursor": 1234}`) bei jeder Änderung. Der Client ruft daraufhin `/sync` ab. Bricht die Verbindung ab, verbindet er sich neu und holt `/sync` nach. Ein Polling-Fallback alle 60 Sekunden ist erlaubt.
- Der Browser-Befehl `EventSource` kann keine Authorization-Header senden. Die Weboberfläche liest den Strom deshalb mit `fetch` und Header. Android nutzt OkHttp mit Header.
- Schreibende Anfragen tragen die `version`, die der Client zuletzt gesehen hat. Passt sie nicht, antwortet der Server mit `409 version_conflict` und dem aktuellen Stand im Feld `current`. Der Client zeigt dem Nutzer den Konflikt: neuen Stand übernehmen oder die eigene Änderung erneut anwenden.

## Export und Import

- `GET /export` liefert eine JSON-Datei: `{"format": "frostock", "formatVersion": 1, "exportedAt": "…", "freezers": [...], "compartments": [...], "categories": [...], "articles": [...], "movements": [...], "settings": {...}}`. Ohne Tombstones. Ältere Dateien mit `shoppingItems` lassen sich weiter einlesen, dieser Teil wird ignoriert.
- `POST /import` ersetzt den gesamten Datenbestand. Body: die Exportdatei plus `"confirm": "ERSETZEN"`. Ohne dieses Feld bleibt die Anfrage ohne Wirkung und antwortet mit `422`. Vor dem Import legt der Server automatisch eine Kopie der aktuellen Datenbank ab.
- Die Datei wird vor dem Ersetzen vollständig geprüft. Bei einem Fehler antwortet der Server mit `422`, nennt die Stelle in `message` und `fields` und ändert nichts. `id` darf aus Buchstaben, Ziffern, `-` und `_` bestehen (höchstens 64 Zeichen), abgeleitete und unbekannte Felder werden ignoriert.
- Die Version des Formats steht in `formatVersion`. Der Server lehnt unbekannte Versionen ab.

## Beispiele

Artikel anlegen:

```
POST /api/v1/articles
{
  "name": "Lasagne",
  "packs": 2,
  "portions": 4,
  "frozenOn": "2026-12-20",
  "compartmentId": "…",
  "categoryIds": ["…", "…"],
  "note": null
}
→ 201, Antwort mit id, version 1, bestBefore 2027-06-20, status ok, color, textColor
```

Menge ändern mit Konflikt:

```
POST /api/v1/articles/{id}/adjust
{"field": "packs", "delta": -1, "version": 3}
→ 200 mit dem neuen Artikel (version 4)
→ 409 {"error": "version_conflict", "current": {…}}, wenn ein anderes Gerät zwischenzeitlich geändert hat
```

## Offene Punkte zur API

- Fotos: nicht im MVP. Sie kommen als eigener Endpunkt `POST /articles/{id}/photo` mit späterer Phase.
- Benachrichtigungen: noch nicht geplant. Die App zeigt Warnungen beim Öffnen.
