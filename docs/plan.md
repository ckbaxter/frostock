# Frostock – Umsetzungsplan

Frostock ist eine Verwaltung für zwei Gefriergeräte im Heimnetz: Was liegt wo, wie viel ist da, was wird bald fällig. Der Server läuft als Docker-Container auf dem vorhandenen Docker-Host im Heimnetz. Die Android-App und die Weboberfläche (für das iPad) greifen darauf zu, alle Geräte zeigen denselben Stand. Für ein einzelnes Handy ohne Server gibt es dazu die eigene App „Frostock Solo“ (siehe unten). Offline-Betrieb ist nicht nötig, und es gibt keinen Zugriff von außen.

Dieses Dokument ist der Plan für die Umsetzung. Die Mockups liegen als Claude-Artefakt "Gefrierschrank-App: Mockups" (Stand Dezember 2026, Links im Projekt).

**Stand 23.12.2026:** Phasen 0 bis 4 sind erledigt, Server und Android-App sind im Einsatz (veröffentlicht: Server 1.3.1, Android 1.5.2). Offen ist Phase 5. Was danach auf `main` dazukam, steht in den Changelogs unter „Unreleased“.

## Umfang MVP

- Gefriergeräte mit frei wählbarem Namen, je Gerät nummerierte Fächer
- Artikel mit Packungen (Stück), Gramm, Portionen (eigene Felder), Einfrierdatum, Haltbarkeitsdatum, Notiz (Fotos sind noch nicht umgesetzt)
- Haltbarkeit standardmäßig 6 Monate ab Einfrieren, pro Artikel änderbar
- Mengen schnell anpassen: Packungen und Portionen mit −1/+1 oder als Zahl, im Detail und beim Anlegen, Gewicht per direkter Eingabe
- Daten in deutscher Schreibweise (TT.MM.JJJJ), Auswahl per Kalender
- Detailansicht: Kategorien als farbige Pillen, Status mit Symbol und Farbe, Notiz falls vorhanden
- Umbuchen zwischen Fächern und Geräten, mit Verlauf
- Kategorien und Unterkategorien (zwei Ebenen), frei anlegbar, jede mit eigener Farbe
- Kategorie beim Anlegen: Gleichnamige Artikel (auch gelöschte) geben ihre Kategorien weiter, sonst rät eine Stichwortliste und die Auswahl trägt das Etikett "Vorschlag". Eigene Auswahl wird nie überschrieben. Die Clients rechnen das selbst (`web/app.js`, `domain/CategorySuggestion.kt`), gemeinsame Testfälle stehen in `tests/category_cases.json`
- Suche und Filter, auch nach Kategorie (Unterkategorien inklusive, mehrere gleichzeitig), dazu die Schnellfilter "Bald fällig", "Abgelaufen" und "Angebrochen"
- Älteste zuerst verbrauchen: Liegt ein Artikel in mehreren Fächern, markiert die Suche das älteste Exemplar und zeigt bei jedem das Alter. Angebrochene Artikel hebt sie ebenfalls hervor
- Einkaufsliste: Artikel, die entnommen oder gelöscht wurden, landen auf Wunsch auf einer Liste der App [Einkaufsliste](https://github.com/ckbaxter/einkaufsliste)
- Anzeige: Artikel als farbige Pillen, die in Zeilen umbrechen. Ein Schalter in den Einstellungen wechselt zwischen dicht und großzügig.
- Export und Import als JSON (Frizor hat keinen Export; die Daten werden von Hand übertragen)
- Deutsch

Bewusst nicht im MVP: Barcode-Scan, Offline-Betrieb, Benutzerkonten, Abo-Funktionen. Die Menüpunkte Premium und Mein Konto aus Frizor entfallen.

## Architektur

Ein Repository (Monorepo) mit allen Teilen:

```
app/        Server: API, Datenhaltung, Geräte-Token, Export/Import (Python)
web/        Weboberfläche als PWA für das iPad und andere Browser
android/    Android-App (Kotlin, Jetpack Compose, Material 3, mindestens Android 12)
docs/       Plan, API-Beschreibung, Release-Ablauf
assets/     Icon (SVG-Quelle, PNG-Exporte)
Dockerfile  Container für den Server (liefert auch die Weboberfläche aus)
```

Technik (bestätigt): Python mit FastAPI, ausgeliefert mit uvicorn (andere Projekte nutzen waitress, hier bleibt es bewusst bei uvicorn), und SQLite. Die Weboberfläche kommt ohne schweres Framework aus, Verhalten wie bei den anderen Projekten. SQLite liegt im Docker-Volume, das reicht für einen Haushalt.

### Sync

- Der Server ist die einzige Quelle der Wahrheit. Die Clients halten den Stand nur zur Anzeige im Arbeitsspeicher und holen ihn beim Start neu ab.
- Live-Updates per Server-Sent Events. Wenn die Verbindung abbricht, holen die Clients den Stand neu ab.
- Jeder Datensatz hat eine Versionsnummer. Eine Änderung schickt die Version mit, die sie ersetzt. Passt sie nicht mehr (ein anderes Gerät hat zwischenzeitlich geändert), antwortet der Server mit 409 und dem aktuellen Stand, und das Gerät zeigt den Konflikt an.
- Jeder Datensatz hat UUID, Version, Änderungszeitpunkt und bei Löschung einen Tombstone (Löschmarkierung), damit Löschungen auch auf andere Geräte kommen.

### Frostock Solo

Eigene Android-App ohne Server, als zweite Build-Variante (`solo` neben `server`) aus demselben Code. Beschreibung für Nutzer: [`solo.md`](solo.md).

- `data/Api.kt` ist die Schnittstelle aus [`api.md`](api.md). In der Server-App antwortet der Server (`ServerApi`), in Solo das Handy selbst (`LocalApi`). Oberfläche und Abgleich sind gemeinsam, `Variant.SOLO` blendet aus, was es ohne Server nicht gibt.
- `LocalRules` überträgt die Regeln aus `app/frostock/service.py` und `schemas.py` nach Kotlin. **Ändert sich eine Regel am Server, gehört sie auch dorthin**, die Tests stehen in `LocalApiTest` und folgen `tests/test_api.py`.
- Die Standardkategorien stehen zusätzlich in `android/app/src/solo/assets/default_categories.json`. Ein Test vergleicht sie mit `db.py`.
- Die Stichwortliste liegt doppelt vor (`web/category-keywords.json` und `android/app/src/main/assets/category_keywords.json`). Ein Test prüft, dass beide gleich sind.
- Gelöschte Artikel mit Kategorie behält Solo auch nach einem Neustart, je Name den letzten und höchstens 500, damit ihre Kategorie bekannt bleibt.
- `LocalStore` hält den Bestand in einer JSON-Datei und den Stand davor als Kopie. Eine unlesbare Datei führt zu einer Meldung und nie zu einem leeren Bestand. Der Verlauf ist auf 2.000 Einträge begrenzt.
- Die Sicherung von Android ist nur in Solo erlaubt, dort gibt es kein Gerätetoken zu schützen.
- Bewusst nicht dabei: Einkaufsliste, Export, Import, Wechsel zwischen den Apps.

### Datenmodell (Entwurf)

| Tabelle | Inhalt |
|---|---|
| freezer | Name (z. B. vom Nutzer gewählt), Reihenfolge |
| compartment | Gerät, Nummer, Bezeichnung |
| category | Name, Farbe, optional Elternkategorie (zwei Ebenen) |
| article | Name, Packungen, Gramm, Portionen, eingefroren am, Haltbarkeit bis, Notiz, Fach |
| article_category | Verknüpfung Artikel ↔ Kategorie (mehrere möglich) |
| movement | Verlauf: Entnahme, Einlagerung, Umbuchen, mit Zeitpunkt |
| device | Gerätename und Token-Hash (nie der Klartext-Token) |

Die Farbe eines Artikels folgt seiner Unterkategorie, sonst seiner Hauptkategorie. Textfarben auf den Farbflächen werden automatisch auf Kontrast geprüft, und Farbe trägt nie allein Information (zusätzlich Text oder Symbol).

### Schnittstelle (Skizze)

Alle Pfade unter `/api/v1`. Antworten als JSON, Änderungen mit Versionsnummer.

- `freezers`, `compartments`: lesen und anlegen, umbenennen
- `articles`: Liste mit Filtern (`q`, `category`, `soon`, `expired`, `freezer`), anlegen, ändern, Menge anpassen, umbuchen, entnehmen
- `categories`: lesen, anlegen, ändern, löschen
- `shopping-lists`: Listen der App Einkaufsliste lesen, Artikel daraufsetzen
- `export`, `import`: JSON, mit Versionsnummer des Formats
- `events`: Server-Sent Events für Live-Updates
- `devices`: Gerät koppeln und Token widerrufen

### Zugriff und HTTPS

- Kein Benutzerkonto. Persönliche Einstellungen wie die Reihenfolge der Gefrierschränke oder die Ansichtsdichte gelten deshalb pro Gerät.
- Ein Gerät bekommt einen Token, nachdem jemand auf dem Server einen einmaligen Kopplungscode bestätigt hat. Der Token wird als Hash gespeichert.
- Safari braucht für die PWA und den Service Worker eine sichere Verbindung (HTTPS), und Android blockiert ab Version 9 unverschlüsseltes HTTP standardmäßig. Deshalb läuft der Server hinter einem Reverse-Proxy mit Zertifikat. Das ist umgesetzt, HTTPS läuft über den Proxy. Die konkreten Hostnamen gehören nicht ins Repository.

### Backup

- Die Daten liegen in einem Verzeichnis (`/data` im Container, auf dem Host gemountet). Ein Backup ist eine Kopie dieses Verzeichnisses.
- Zusätzlich gibt es den JSON-Export in der App.

## Phasen

| Phase | Inhalt | Ergebnis | Stand |
|---|---|---|---|
| 0 | Konzept, Mockups, Repository, Icon, Release-Gerüst | Plan, Mockups, Makefile, Workflows | erledigt |
| 1 | Datenmodell und API-Beschreibung | `docs/api.md`, Datenmodell festgeschrieben | erledigt |
| 2 | Server im Container: Token-Kopplung, HTTPS, Export/Import, Tests | Image in ghcr.io, erster Release-Tag | erledigt, im Einsatz (HTTPS über Proxy) |
| 3 | Weboberfläche (PWA) für das iPad | Bedienung am iPad wie in den Mockups | erledigt |
| 4 | Android-App: MVP | signierte APK als GitHub-Release | erledigt, im Einsatz |
| 5 | Feinschliff: Sync, Benachrichtigungen für bald fällige Artikel, Frizor-Import über eine Importdatei | Vollständige Version 1.0 | offen |

Jede Phase endet mit einem Release-Tag. Die Server-Version und die App-Version werden getrennt gezählt.

## Release und Pakete

- **Server und Weboberfläche:** Ein Tag `vX.Y.Z` (`make release V=X.Y.Z`) baut das Image, veröffentlicht es in der GitHub Container Registry als `ghcr.io/ckbaxter/frostock` mit den Tags `X.Y.Z`, `X.Y` und `latest` und legt danach ein GitHub-Release an. Die Beschreibung kommt aus dem Abschnitt `## [X.Y.Z]` in `CHANGELOG.md`.
- **Android-App:** Ein Tag `android-vX.Y.Z` (`make android-release V=X.Y.Z`) baut beide Apps signiert und legt zwei GitHub-Releases an: `android-vX.Y.Z` mit `frostock-X.Y.Z.apk` und `solo-vX.Y.Z` mit `frostock-solo-X.Y.Z.apk`. Nie zwei APKs in ein Release legen: Installierte Apps nehmen die erste aus `android-v…`. Nur Solo gilt als „Latest“, darauf zeigt der Download-Link in `solo.md`. Die Beschreibung kommt aus `android/CHANGELOG.md`.
- **Signatur:** Die App-Signatur liegt als Secret im Repository (`ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`). Der Keystore selbst wird nie committet, und eine Sicherungskopie gehört außerhalb des Repositorys. Geht der Keystore verloren, lässt sich keine neue Version mehr über die alte installieren.
- **App-Updates:** Die App fragt `GET https://api.github.com/repos/ckbaxter/Frostock/releases` ab, nimmt nur Tags der eigenen App (`android-v*` bzw. `solo-v*`, keine Entwürfe und Vorabversionen) und vergleicht mit der installierten Version. Gesucht wird einmal am Tag beim Öffnen (auch aus dem Hintergrund) und von Hand unter Einstellungen → Updates. „Herunterladen“ öffnet die APK im Browser, installiert wird über den Paket-Installer von Android, der auch die Signatur prüft. Die App hat bewusst kein `REQUEST_INSTALL_PACKAGES`: Mit dieser Berechtigung und eigenem Download stufte Play Protect sie als gefährlich ein (Version 1.4.0). Das setzt ein öffentliches Repository voraus, sonst antwortet die API ohne Token mit 404. Das Fenster zum Update (beim Öffnen und bei der Suche von Hand) zeigt die Änderungen aller Versionen seit der installierten.
- **Neuerungen in der App:** `android/CHANGELOG.md` wird beim Bauen in die App kopiert. Nach einem Update zeigt sie beim ersten Start einmal die neuen Abschnitte, außer es sind nur Einträge „Technische Komponenten im Hintergrund wurden aktualisiert …“. Alle Versionen stehen unter Einstellungen → Updates → „Was ist neu?“.
- **Pakete:** Die Sichtbarkeit des GHCR-Pakets wird unabhängig vom Repository eingestellt. Ist es privat, braucht der Docker-Host einen Login bei ghcr.io mit einem Token, das Paket lesen darf. Das Token gehört in die Umgebung des Hosts, nicht ins Repository.
- **Deployment auf dem Host:** `make deploy` holt das neue Image und startet den Container neu. Die `.env` mit Port und Image liegt nur auf dem Host.
- **Dependabot:** `.github/dependabot.yml` prüft montags Python-Pakete, Basis-Image, Android-Bibliotheken und GitHub Actions und öffnet Pull Requests (neue Versionen erst nach 7 Tagen, Sicherheitsupdates sofort). Gemergt wird von Hand.
- **Abhängigkeits-Release:** Gemergte Updates des Servers veröffentlicht `dependency-release.yml` selbst, montags um 17:17 UTC oder per Knopf (Actions → Abhängigkeits-Release → Run workflow, mit „dry_run“ nur anzeigen). Haben sich seit dem letzten Tag in `app/`, `web/` und `Dockerfile` nur Paketversionen oder das Basis-Image geändert, erhöht der Workflow die Patch-Version, ergänzt den Changelog, führt Tests und Starttest aus und startet Image-Build und GitHub-Release. Liegt noch anderes Unveröffentlichtes auf `main`, passiert nichts, bis `make release` gelaufen ist. Neue Bibliotheken der App veröffentlicht `dependency-release-android.yml` genauso, montags um 18:17 UTC oder per Knopf. Vorher wird die Release-Variante gebaut und in einem Emulator gestartet (`android-start.yml`). Hat sich in `android/` seit dem letzten App-Tag mehr als Versionsnummern geändert (z. B. `compileSdk`), bleibt es bei `make android-release`.
- **Prüfungen:** `tests.yml` prüft nur die Teile, deren Dateien sich geändert haben (Server, Weboberfläche im Browser, Android-App). Der Job „CI“ fasst alles zusammen und reicht als Pflicht-Check. `android-start.yml` spielt die App im Emulator gegen einen echten Server durch (`scripts/android_e2e.py`).
- **Wer auslöst:** Alle anderen Releases und das Deployment (`make release`, `make android-release`, `make deploy`) löst der Nutzer selbst aus. Änderungen werden über Pull Requests nach `main` gemergt, Release-Tags entstehen erst danach.

## Besitznachweis für Google

Google verlangt für die Entwickler-Verifizierung je Paketname einen Nachweis, dass der Signaturschlüssel dir gehört. Dafür:

1. In der Google-Konsole den Paketnamen (`de.ckbaxter.frostock` und `de.ckbaxter.frostock.solo`) mit dem SHA-256-Fingerabdruck des Schlüssels anlegen und den angezeigten Code kopieren.
2. Auf GitHub: Actions → „Android-Besitznachweis“ → Run workflow, Code einfügen.
3. Aus dem fertigen Lauf das Artefakt `android-nachweis` laden (ZIP mit beiden APKs, 3 Tage verfügbar) und jede APK bei ihrem Paket hochladen.

Die Zusammenfassung des Laufs zeigt Paketname und Fingerabdruck.

## Datenschutz im Repository

Das Repository kann öffentlich sein. Deshalb gilt: keine echten Inventardaten, keine Hostnamen, IP-Adressen, Tokens, Passwörter oder Keystores im Repository. `.env.example` enthält nur Platzhalter. `data/` ist ignoriert. Testdaten sind erfunden. Vor dem Umstellen auf öffentlich wurde die ganze Historie samt Pull Requests auf Geheimnisse, Hostnamen und IP-Adressen geprüft (21.12.2026, ohne Fund).

## Standard-Kategorien (aus Frizor)

Aus dem Frizor-Standard übernommen, Farben leicht abgedunkelt, wo weiße Schrift zu schwach wäre. Die Zuordnung hat der Nutzer selbst gemacht. Die Kategorien werden nicht vorab in die App eingebaut, sondern erst am Ende in die Frizor-Importdatei (Phase 5).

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

1. Phase 5: Sync-Feinschliff, Benachrichtigungen für bald fällige Artikel, Frizor-Importdatei mit den Kategorien.
2. Markenprüfung des Namens Frostock. Die Suche hat keine gleichnamige Gefrierschrank-App gefunden, eine echte Prüfung steht aber noch aus.
