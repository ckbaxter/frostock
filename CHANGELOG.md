# Changelog

Alle nennenswerten Änderungen am Server und an der Weboberfläche stehen hier. Das Format folgt
[Keep a Changelog](https://keepachangelog.com/de/1.1.0/), die Versionierung
[Semantic Versioning](https://semver.org/lang/de/). Die Android-App hat ein eigenes Changelog unter `android/CHANGELOG.md`.

## [Unreleased]

## [1.6.2] - 2026-12-29

- Einkaufsliste (Weboberfläche): Die Frage erscheint erst, wenn du den Artikel schließt, nicht mehr mitten beim Tippen. Die Knöpfe reagieren erst nach einem kurzen Moment. Buchst du die Packung vorher zurück, entfällt die Frage.

## [1.6.1] - 2026-12-28

- Weboberfläche: Beim Anlegen wählt Frostock die Kategorie passend zum Namen aus. Gab es den Artikel schon einmal (auch wenn er gelöscht ist), übernimmt es dessen Kategorien. Sonst hilft eine Stichwortliste, dann steht „Vorschlag“ daneben. Sobald du selbst eine Kategorie antippst, ändert Frostock nichts mehr.
- Weboberfläche: Artikel anlegen und bearbeiten: Die Kategorien stehen jetzt platzsparend direkt unter dem Namen.

## [1.6.0] - 2026-12-28

- Neu: Artikel lassen sich als „Angebrochen“ markieren, mit einem Schalter im Artikel. Im Bestand steht dann „offen“ (bei mehreren Packungen „1 offen“), dazu gibt es den Filter „Angebrochen“. Wird eine Packung entnommen, entfällt die Markierung von selbst. Die Datenbank wird beim ersten Start automatisch ergänzt.
- Suche: Angebrochene Artikel sind blau hervorgehoben („Offen“), so wie bisher schon das älteste Exemplar („Älteste“). Trifft beides zu, steht dort „Offen · Älteste“.

## [1.5.3] - 2026-12-27

- Weboberfläche: Die Anzahl der Packungen steht im Bestand jetzt gut sichtbar neben dem Namen (z. B. „3×“), aber nur ab 2 Stück. „1 Pkg“ entfällt.

## [1.5.2] - 2026-12-26

- Weboberfläche: „Einstellungen“ hat jetzt ein Zahnrad als Symbol, wie in der Android-App.

## [1.5.1] - 2026-12-26

- Weboberfläche: Der Menüpunkt „Mehr“ heißt jetzt „Einstellungen“.

## [1.5.0] - 2026-12-26

- Mehr → Geräte: „Weiteres Gerät koppeln“ zeigt einen neuen Kopplungscode, ohne Umweg über den Server. Auf dem Docker-Host geht es jetzt auch mit `make new-code`.
- Behoben: Die Geräteliste unter „Mehr“ blieb nach einer Aktualisierung im Hintergrund bei „Lade …“ stehen.

## [1.4.0] - 2026-12-23

- Einkaufsliste: Steht ein entnommener oder gelöschter Artikel schon auf der gewählten Einkaufsliste, fragt Frostock, ob die Menge erhöht werden soll (z. B. auf 2×). Bei Mengen wie „250 g“ kommt nur ein Hinweis. Dafür braucht es die nächste Version der Einkaufsliste nach 0.1.0.

## [1.3.1] - 2026-12-23

- Suche: Hat ein Artikel Exemplare in mehreren Fächern, ist das älteste markiert („Älteste“). Jede Zeile zeigt bei der Suche das Alter („seit 27.09. · 87 Tage“). Verglichen wird über alle Gefrierschränke, leere Artikel zählen nicht mit. Gilt in der Weboberfläche und in der Android-App.
- Suche: Der eingetippte Text ist im Suchfeld der Weboberfläche jetzt lesbar (bisher weiße Schrift auf weißem Feld).

## [1.3.0] - 2026-12-22

- Einkaufsliste: Frostock hat keine eigene Einkaufsliste mehr. Nach dem Entnehmen oder Löschen fragt es, auf welche Liste der App „Einkaufsliste“ der Artikel soll („Auf keine“ geht immer). Einrichten mit `EINKAUFSLISTE_URL` und `EINKAUFSLISTE_TOKEN` in der `.env`, ohne diese Angaben entfällt die Frage.
- **Wichtig:** Die bisherigen Einträge der eingebauten Einkaufsliste werden nicht übernommen. Beim ersten Start wird die Datenbank einmalig nach `data/vor-einkaufsliste.db` gesichert, falls noch Einträge vorhanden sind. Android-Apps bis 1.4 funktionieren weiter, ihr Reiter „Einkauf“ bleibt aber leer.

## [1.2.10] - 2026-12-22

- Technische Komponenten im Hintergrund wurden aktualisiert (Basis-Image python:3.13-slim → python:3.15-slim).

## [1.2.9] - 2026-12-22

- Technische Komponenten im Hintergrund wurden aktualisiert (pydantic 2.13.5 → 2.14.4).

## [1.2.8] - 2026-12-22

- Fälligkeit bleibt aktuell: „Bald fällig“ und „Abgelaufen“ werden auch in dauerhaft geöffneten Apps nach Mitternacht neu berechnet, ebenso sofort nach dem Ändern der Warnschwelle. Eine geänderte Kategoriefarbe erscheint sofort an den Artikeln.
- Import: Die Datei wird vollständig geprüft, bevor etwas ersetzt wird. Bei einem Fehler nennt die Meldung die Stelle (z. B. „Artikel Nr. 3, Feld bestBefore“), und der Bestand bleibt unverändert. Bisher konnte ein falsches Datum den Abgleich aller Geräte lahmlegen.
- Sicherheit: Größenlimit für Anfragen (64 KB, für den Import 32 MB und nur mit Anmeldung), Sicherheits-Header mit Content-Security-Policy, Gerätenamen im Verlauf werden als Text ausgegeben.
- Geräte: `DELETE /devices/me` meldet das anfragende Gerät ab. Der Ereignisstrom endet, sobald ein Gerät abgemeldet wurde. „Zuletzt aktiv“ ist auf 5 Minuten genau, dafür schreibt nicht mehr jede Anfrage in die Datenbank.
- `docker-compose.yml`: Der Container läuft schreibgeschützt (außer `/data`), ohne Sonderrechte und mit Speichergrenze. Mit `HOST_BIND` in der `.env` lässt sich der Port auf eine Adresse beschränken. Der Server beendet sich nach höchstens 5 Sekunden, auch bei verbundenen Geräten.
- Der Befehl für einen neuen Kopplungscode funktioniert jetzt so, wie ihn die Oberfläche anzeigt (ohne `-w /srv/app`).
- uvicorn 0.38.0 → 0.58.0, Starlette fest auf 1.11.2.

## [1.2.7] - 2026-12-21

- Weboberfläche: Kategorien im Artikeldetail (und andere nicht anklickbare Chips) stehen jetzt mittig im Chip statt oben.
- Weboberfläche: In „Gesamt“ nach Gefrierschrank hat jeder Gefrierschrank einen blauen Kopf mit Name, Artikelzahl und Position (z. B. „2 / 3“). Der Kopf bleibt beim Scrollen oben stehen, so ist klar, in welchem Gefrierschrank man gerade ist.

## [1.2.6] - 2026-12-21

- `docker-compose.yml`: Der Container heißt jetzt fest `frostock` statt `frostock-frostock-1` (`container_name`).

## [1.2.5] - 2026-12-21

- Kategorie „Gemüse“ (und andere kräftige mittlere Farben) hat jetzt weiße statt schwarzer Schrift: Weiß wird genommen, sobald es mindestens 4:1 Kontrast hat. Gilt für `textColor` vom Server und in der Weboberfläche.

## [1.2.4] - 2026-12-21

- Weboberfläche: Im Artikeldetail ließ sich nichts eingeben (Gewicht, vorher auch die Fach-Auswahl beim Umbuchen). Jeder Tipp in den Dialog öffnete den Artikel neu, dabei verschwand das Feld samt Tastatur.
- Weboberfläche: Packungen und Portionen lassen sich neben −1/+1 auch direkt als Zahl eingeben (im Detail und beim Anlegen). Übernommen wird mit Enter bzw. „Fertig“ oder beim Verlassen des Feldes.

## [1.2.3] - 2026-12-20

- Server: Packungen, Gramm und Portionen lassen sich über `PATCH /articles/{id}` setzen, auch nachträglich bei bestehenden Artikeln (Gramm und Portionen mit `null` wieder entfernen). Jede so geänderte Menge erscheint im Verlauf.
- Weboberfläche: Packungen und Portionen nur noch mit −1/+1, das Gewicht wird im Detail von Hand eingegeben („Übernehmen“). Beim Bearbeiten lassen sich jetzt auch die Packungen ändern.
- Weboberfläche: Umbuchen per Fach-Knopf je Gefrierschrank statt Auswahlliste. In der Liste sahen gleiche Fachnummern verschiedener Gefrierschränke identisch aus, und eine Aktualisierung setzte die Auswahl zurück.
- Weboberfläche: Das Artikeldetail wird bei einer Aktualisierung nicht mehr neu gezeichnet, solange in einem Feld getippt wird.

## [1.2.2] - 2026-12-20

- Weboberfläche: Der Kategorie-Filter zeigt nach einem zuvor geöffneten Artikel nicht mehr dessen Fenster. Der Artikel-Dialog wurde bei der nächsten Aktualisierung (Sync) in jedes später geöffnete Fenster geschrieben, wenn er per Esc oder Geste statt mit „Fertig“ geschlossen worden war.

## [1.2.1] - 2026-12-20

- Graue Kacheln und Kategoriechips (z. B. „Vielfältig“) haben jetzt weiße statt schwarzer Schrift. Die Regel liegt im Server (`textColor`), die Weboberfläche nutzt sie auch im Artikelformular.

## [1.2.0] - 2026-12-20

- Weboberfläche: Gefrierschränke lassen sich unter Mehr mit Pfeilen umsortieren. Die Reihenfolge gilt nur für diesen Browser bzw. dieses Gerät.
- Weboberfläche: „Gesamt“ ist kein eigener Menüpunkt mehr, sondern der erste Tab im Bestand (Gesamt und je ein Gefrierschrank). Jedes Fach hat ein Plus zum Hinzufügen von Artikeln.
- Weboberfläche: Der Browser fragt nach einem Update immer beim Server nach neuen Dateien (Cache-Control no-cache, Service Worker v2), damit am iPad nicht die alte Version hängen bleibt.

## [1.1.0] - 2026-12-20

- Weboberfläche: neue Ansicht „Gesamt“ (alle Gefrierschränke, gruppiert nach Gefrierschrank oder Kategorie), breiteres Artikelformular ohne Seitwärtsscrollen, farbige Kategorien im Formular, Speichern-Leiste bleibt sichtbar.
- Dokumentation: Befehl für einen neuen Kopplungscode korrigiert (`docker compose exec -w /srv/app`).

## [1.0.0] - 2026-12-20

- Projekt angelegt: Konzept, Umsetzungsplan, Icon, Makefile und Release-Workflows.
- Server: API nach `docs/api.md` mit Kopplung per Code, Gefrierschränken, Fächern, Artikeln, Kategorien, Einkauf, Einstellungen, Sync mit Epoch, Ereignisstrom, Export und Import (mit Backup).
- Weboberfläche: Bestand nach Fächern, Schnellfilter, Kategorie-Filter, Detailblatt mit Schrittern, Einkauf, Kategorien, Mehr. Offline-Betrieb ist bewusst nicht vorgesehen.
- Tests: 32 Server-Tests, Syntaxprüfung der Weboberfläche, Make-Ziele `test` und `run`, CI-Workflow `tests.yml`.
- Android-App (eigenes Changelog in `android/CHANGELOG.md`).
