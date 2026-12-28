# Frostock

Selbst gehostete Gefrierschrank-Verwaltung für Haushalte: zeigt, was wo liegt, wie viel da ist und was bald fällig wird.

> **Kein Server, kein Docker?** Dann nimm [**Frostock Solo**](docs/solo.md): eine eigene Android-App, die komplett ohne Server auf einem einzelnen Handy läuft. Herunterladen, öffnen, loslegen. Zur [Anleitung](docs/solo.md).

![Server](https://img.shields.io/badge/dynamic/regex?url=https%3A%2F%2Fraw.githubusercontent.com%2Fckbaxter%2Ffrostock%2Fmain%2FVERSION&search=%5B0-9.%5D%2B&label=Server&prefix=v&color=blue)
![Android](https://img.shields.io/badge/dynamic/regex?url=https%3A%2F%2Fraw.githubusercontent.com%2Fckbaxter%2Ffrostock%2Fmain%2Fandroid%2FCHANGELOG.md&search=%23%23%20%5C%5B%28%5B0-9.%5D%2B%29%5C%5D&replace=%241&label=Android&prefix=v&color=blue)
![Docker](https://img.shields.io/badge/Docker-Compose-2496ED)
![Lizenz](https://img.shields.io/badge/Lizenz-MIT-green)
![Entwickelt mit Claude](https://img.shields.io/badge/Entwickelt%20mit-Claude%20(Anthropic)-blueviolet)

## Screenshots

**Android-App**

<img src="docs/screenshots/bestand-android.png" alt="Bestand in der Android-App" width="300">

**Weboberfläche (iPad, Browser)**

![Bestand in der Weboberfläche](docs/screenshots/bestand-weboberflaeche.png)

*Alle Daten sind erfunden. Die Android-Ansicht ist aus dem Quellcode nachgebaut und kein Gerätefoto.*

## Welche App passt?

| | Frostock Solo | Frostock mit Server |
|---|---|---|
| Voraussetzung | Nur das Handy (ab Android 12) | Server mit Docker und HTTPS-Proxy, dazu Handy ab Android 12 oder Browser |
| Bestand | Nur auf dem Gerät | Auf dem Server, alle Geräte sehen denselben |
| Mehrere Personen oder Geräte | nein | ja |
| Ohne Verbindung nutzbar | ja, immer | nein, der Server muss erreichbar sein |
| Gefrierschränke, Fächer, Kategorien, Mengen, Umbuchen, Verlauf, Suche, Warnungen | ja | ja |
| Weboberfläche am iPad | nein | ja |
| Export und Import als JSON | nein | ja, in der Weboberfläche |
| Anbindung an die Einkaufsliste | nein | ja |
| Kopplung und Geräteverwaltung | nicht nötig | ja |
| Neues Handy | Über die Sicherung von Android | Neu koppeln, der Bestand liegt auf dem Server |

Beide Apps lassen sich nebeneinander installieren. Daten übernehmen sie nicht voneinander. **Alles Weitere auf dieser Seite beschreibt Frostock mit Server**, die andere hat eine [eigene Seite](docs/solo.md).

## Funktionen

- Bestand über mehrere Gefrierschränke und Fächer, mit Packungen, Gramm und Portionen
- Haltbarkeit mit Vorschlag von 6 Monaten, Kennzeichnung „Bald fällig“ und „Abgelaufen“
- Angebrochene Artikel markieren und danach filtern
- Farbige Kategorien mit Unterkategorien, Suche und Filter
- Kategorie beim Anlegen automatisch gewählt, nach früheren Artikeln oder einer Stichwortliste
- Suche hebt Angebrochenes hervor und, wenn ein Artikel in mehreren Fächern liegt, das älteste Exemplar
- Entnehmen, Umbuchen und Verlauf je Artikel
- Gemeinsamer Stand in Android-App und Weboberfläche
- Export und Import des Bestands als JSON in der Weboberfläche
- Optional: entnommene Artikel auf eine Liste der App [Einkaufsliste](https://github.com/ckbaxter/einkaufsliste) setzen

## Schnellstart

Voraussetzungen:

- Server: Docker mit Compose, `git`, `make`
- App: Android ab Version 12
- Für Android-App und iPad: Reverse-Proxy mit HTTPS

Server auf dem Docker-Host starten:

```bash
git clone https://github.com/ckbaxter/frostock.git
cd frostock
mkdir -p data && sudo chown -R 10001:10001 data   # Container läuft als Benutzer 10001, sonst startet er nicht
cp .env.example .env   # Einstellungen, siehe „Konfiguration“; die Standardwerte genügen zum Start
make deploy
docker logs frostock   # zeigt den Kopplungscode
```

Danach:

1. Weboberfläche unter `http://localhost:8080` bzw. über die HTTPS-Adresse öffnen und mit dem Code koppeln.
2. Für Android die APK unter [Releases](https://github.com/ckbaxter/frostock/releases) laden (neuestes Release „Frostock für Android“), installieren, HTTPS-Adresse und Code eingeben.

Der Code gilt 5 Minuten. Einen neuen für weitere Geräte zeigt jedes gekoppelte Gerät unter „Einstellungen“ → „Weiteres Gerät koppeln“, oder:

```bash
make new-code
```

## Konfiguration

Die Einstellungen stehen in der Datei `.env` im Projektordner, Vorlage ist `.env.example`. Die Datei bleibt lokal und wird nicht committet. Änderungen wirken nach `make deploy`.

| Variable | Standard | Bedeutung |
|---|---|---|
| `FROSTOCK_PORT` | `8080` | Port auf dem Docker-Host |
| `HOST_BIND` | leer | `127.0.0.1`, wenn der HTTPS-Proxy direkt auf dem Docker-Host läuft: Der Port ist dann nur über den Proxy erreichbar. Sonst leer lassen. |
| `TZ` | `Europe/Berlin` | Zeitzone für Fälligkeiten und Benachrichtigungen |
| `FROSTOCK_IMAGE` | `ghcr.io/ckbaxter/frostock` | Image für `make deploy` |
| `FROSTOCK_IMAGE_TAG` | `latest` | Version des Images |
| `EINKAUFSLISTE_URL` | leer | HTTPS-Adresse der Einkaufsliste (optional) |
| `EINKAUFSLISTE_TOKEN` | leer | Token für die Einkaufsliste (optional) |

### Einkaufsliste anbinden (optional)

1. Im Ordner der [Einkaufsliste](https://github.com/ckbaxter/einkaufsliste) `make frostock-token` ausführen. Der Token erscheint nur einmal.
2. In der `.env` von Frostock `EINKAUFSLISTE_URL` und `EINKAUFSLISTE_TOKEN` eintragen.
3. `make deploy` ausführen.

## Aktualisieren und Sichern

Server und Weboberfläche im Projektordner aktualisieren:

```bash
git pull --ff-only
make deploy
```

Die Android-App sucht einmal am Tag nach Updates, außerdem unter Einstellungen → Updates.

Alle Daten liegen im Ordner `data/`. Für ein Backup diesen Ordner kopieren, am besten bei gestopptem Container.

## Lizenz

MIT, siehe [LICENSE](LICENSE).
