# Frostock – Umsetzungsplan

Frostock ist eine Verwaltung für zwei Gefriergeräte im Heimnetz: Was liegt wo, wie viel ist da, was wird bald fällig. Der Server läuft als Docker-Container auf dem vorhandenen Docker-Host im Heimnetz. Die Android-App und die Weboberfläche (für das iPad) greifen darauf zu, alle Geräte zeigen denselben Stand. Offline-Betrieb ist nicht nötig, und es gibt keinen Zugriff von außen.

Dieses Dokument ist der Plan für die Umsetzung. Die Mockups liegen als Claude-Artefakt "Gefrierschrank-App: Mockups" (Stand Dezember 2026, Links im Projekt).

## Umfang MVP

- Gefriergeräte mit frei wählbarem Namen, je Gerät nummerierte Fächer
- Artikel mit Packungen (Stück), Gramm, Portionen (eigene Felder), Einfrierdatum, Haltbarkeitsdatum, Notiz, optionalem Foto
- Haltbarkeit standardmäßig 6 Monate ab Einfrieren, pro Artikel änderbar
- Mengen schnell anpassen: Packungen und Portionen mit −1/+1, Gewicht per direkter Eingabe
- Umbuchen zwischen Fächern und Geräten, mit Verlauf
- Kategorien und Unterkategorien (zwei Ebenen), frei anlegbar, jede mit eigener Farbe
- Warnungen "Bald fällig" und "Abgelaufen"
- Suche und Filter, auch nach Kategorie (Unterkategorien inklusive, mehrere gleichzeitig), dazu die Schnellfilter "Bald fällig" und "Abgelaufen"
- Einkaufsliste: Artikel, die entnommen wurden, landen auf Wunsch darauf
- Anzeige: Artikel als farbige Pillen, die in Zeilen umbrechen. Ein Schalter in den Einstellungen wechselt zwischen dicht und großzügig.
- Export und Import als JSON (Frizor hat keinen Export; die Daten werden von Hand übertragen)
- Deutsch

Bewusst nicht im MVP: Barcode-Scan, Offline-Betrieb, Benutzerkonten, Abo-Funktionen. Die Menüpunkte Premium und Mein Konto aus Frizor entfallen.

## Architektur

Ein Repository (Monorepo) mit allen Teilen:

```
app/        Server: API, Datenhaltung, Geräte-Token, Export/Import (Python)
web/        Weboberfläche als PWA für das iPad und andere Browser
android/    Android-App (Kotlin, Jetpack Compose, Material 3, mindestens Android 16)
docs/       Plan, API-Beschreibung, Release-Ablauf
assets/     Icon (SVG-Quelle, PNG-Exporte)
Dockerfile  Container für den Server (liefert auch die Weboberfläche aus)
```

Vorschlag (noch zu bestätigen): Python mit FastAPI und SQLite, wie bei statusdeck. Die Weboberfläche ohne schweres Framework, Verhalten wie bei den anderen Projekten. SQLite liegt im Docker-Volume, das reicht für einen Haushalt.

### Sync

- Der Server ist die einzige Quelle der Wahrheit. Die Clients halten nur einen Anzeige-Cache (IndexedDB im Browser, Room auf Android).
- Live-Updates per Server-Sent Events. Wenn die Verbindung abbricht, holen die Clients den Stand neu ab.
- Jeder Datensatz hat eine Versionsnummer. Eine Änderung schickt die Version mit, die sie ersetzt. Passt sie nicht mehr (ein anderes Gerät hat zwischenzeitlich geändert), antwortet der Server mit 409 und dem aktuellen Stand, und das Gerät zeigt den Konflikt an.
- Jeder Datensatz hat UUID, Version, Änderungszeitpunkt und bei Löschung einen Tombstone (Löschmarkierung), damit Löschungen auch auf andere Geräte kommen.

### Datenmodell (Entwurf)

| Tabelle | Inhalt |
|---|---|
| freezer | Name (z. B. vom Nutzer gewählt), Reihenfolge |
| compartment | Gerät, Nummer, Bezeichnung |
| category | Name, Farbe, optional Elternkategorie (zwei Ebenen) |
| article | Name, Packungen, Gramm, Portionen, eingefroren am, Haltbarkeit bis, Notiz, Foto, Fach |
| article_category | Verknüpfung Artikel ↔ Kategorie (mehrere möglich) |
| movement | Verlauf: Entnahme, Einlagerung, Umbuchen, mit Zeitpunkt |
| shopping_item | Einkaufsliste |
| device | Gerätename und Token-Hash (nie der Klartext-Token) |

Die Farbe eines Artikels folgt seiner Unterkategorie, sonst seiner Hauptkategorie. Textfarben auf den Farbflächen werden automatisch auf Kontrast geprüft, und Farbe trägt nie allein Information (zusätzlich Text oder Symbol).

### Schnittstelle (Skizze)

Alle Pfade unter `/api/v1`. Antworten als JSON, Änderungen mit Versionsnummer.

- `freezers`, `compartments`: lesen und anlegen, umbenennen
- `articles`: Liste mit Filtern (`q`, `category`, `soon`, `expired`, `freezer`), anlegen, ändern, Menge anpassen, umbuchen, entnehmen
- `categories`: lesen, anlegen, ändern, löschen
- `shopping`: Einkaufsliste
- `export`, `import`: JSON, mit Versionsnummer des Formats
- `events`: Server-Sent Events für Live-Updates
- `devices`: Gerät koppeln und Token widerrufen

### Zugriff und HTTPS

- Kein Benutzerkonto. Ein Gerät bekommt einen Token, nachdem jemand auf dem Server einen einmaligen Kopplungscode bestätigt hat. Der Token wird als Hash gespeichert.
- Safari braucht für die PWA und den Service Worker eine sichere Verbindung (HTTPS), und Android blockiert ab Version 9 unverschlüsseltes HTTP standardmäßig. Deshalb läuft der Server hinter einem Reverse-Proxy mit Zertifikat. Der Weg dorthin (vorhandener Proxy des Docker-Hosts oder eigenes Zertifikat) wird in Phase 2 entschieden. Die konkreten Hostnamen gehören nicht ins Repository.

### Backup

- Die Daten liegen in einem Verzeichnis (`/data` im Container, auf dem Host gemountet). Ein Backup ist eine Kopie dieses Verzeichnisses.
- Zusätzlich gibt es den JSON-Export in der App.

## Phasen

| Phase | Inhalt | Ergebnis | Stand |
|---|---|---|---|
| 0 | Konzept, Mockups, Repository, Icon, Release-Gerüst | Plan, Mockups, Makefile, Workflows | erledigt |
| 1 | Datenmodell und API-Beschreibung | `docs/api.md`, Datenmodell festgeschrieben | erledigt |
| 2 | Server im Container: Token-Kopplung, HTTPS, Export/Import, Tests | Image in ghcr.io, erster Release-Tag | Code und Tests fertig (32 Tests), Docker-Build und HTTPS-Weg offen |
| 3 | Weboberfläche (PWA) für das iPad | Bedienung am iPad wie in den Mockups | Code fertig, im Browser geprüft, am iPad offen |
| 4 | Android-App: MVP | signierte APK als GitHub-Release | Code fertig, Build erst in GitHub Actions (Sandbox ohne Android-SDK) |
| 5 | Feinschliff: Sync-Konflikte, Benachrichtigungen, Verlauf, Import aus Frizor (manuell) | Vollständige Version 1.0 | offen |

Jede Phase endet mit einem Release-Tag. Die Server-Version und die App-Version werden getrennt gezählt.

## Release und Pakete

- **Server und Weboberfläche:** Ein Tag `vX.Y.Z` (`make release V=X.Y.Z`) baut das Image, veröffentlicht es in der GitHub Container Registry als `ghcr.io/ckbaxter/frostock` mit den Tags `X.Y.Z`, `X.Y` und `latest` und legt danach ein GitHub-Release an. Die Beschreibung kommt aus dem Abschnitt `## [X.Y.Z]` in `CHANGELOG.md`.
- **Android-App:** Ein Tag `android-vX.Y.Z` (`make android-release V=X.Y.Z`) baut eine signierte APK und hängt sie als `frostock-X.Y.Z.apk` an ein GitHub-Release. Die Beschreibung kommt aus `android/CHANGELOG.md`.
- **Signatur:** Die App-Signatur liegt als Secret im Repository (`ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`). Der Keystore selbst wird nie committet, und eine Sicherungskopie gehört außerhalb des Repositorys. Geht der Keystore verloren, lässt sich keine neue Version mehr über die alte installieren.
- **Pakete:** Das Repository ist privat, also ist auch das GHCR-Paket zunächst privat. Der Docker-Host braucht dafür einen Login bei ghcr.io mit einem Token, das Paket lesen darf. Das Token gehört in die Umgebung des Hosts, nicht ins Repository.
- **Deployment auf dem Host:** `make deploy` holt das neue Image und startet den Container neu. Die `.env` mit Port und Image liegt nur auf dem Host.

## Datenschutz im Repository

Das Repository ist privat, und trotzdem gilt: keine echten Inventardaten, keine Hostnamen, IP-Adressen, Tokens, Passwörter oder Keystores im Repository. `.env.example` enthält nur Platzhalter. `data/` ist ignoriert. Testdaten sind erfunden.

## Standard-Kategorien (Vorschlag, Freigabe ausstehend)

Aus dem Frizor-Standard übernommen, Farben leicht abgedunkelt, wo weiße Schrift zu schwach wäre. Erst nach Freigabe in die App eingebaut.

| Kategorie | Unterkategorien | Farbe |
|---|---|---|
| Vorspeisen | – | #1976D2 |
| Gemüse | Kräuter | #3D8B40 / #006B12 |
| Fleisch | Schweinefleisch, Rindfleisch, Geflügel, Anderes Fleisch, Grillfleisch | #B91C1C |
| Fische | – | #F0A0A0 |
| Beilagen | – | #8B4513 |
| Einzelne Gerichte | – | #800080 |
| Desserts | – | #008080 |
| Vielfältig | – | #6B7280 |

Hackfleisch gehört voraussichtlich zu Rindfleisch.

## Offene Punkte

1. Freigabe der Standard-Kategorien (siehe oben).
2. Bestätigung des Technik-Vorschlags (FastAPI, SQLite, PWA ohne schweres Framework).
3. HTTPS-Weg auf dem Docker-Host (Phase 2).
4. Markenprüfung des Namens Frostock. Die Suche hat keine gleichnamige Gefrierschrank-App gefunden, eine echte Prüfung steht aber noch aus.
