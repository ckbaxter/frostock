# Frostock

Selbst gehostete Gefrierschrank-Verwaltung für Haushalte: zeigt, was wo liegt, wie viel da ist und was bald fällig wird.

## Screenshots

**Android-App**

<img src="docs/screenshots/bestand-android.png" alt="Bestand in der Android-App" width="300">

**Weboberfläche (iPad, Browser)**

![Bestand in der Weboberfläche](docs/screenshots/bestand-weboberflaeche.png)

*Alle Daten sind erfunden. Die Android-Ansicht ist aus dem Quellcode nachgebaut und kein Gerätefoto.*

## Funktionen

- Bestand über mehrere Gefrierschränke und Fächer, mit Packungen, Gramm und Portionen
- Haltbarkeit mit Vorschlag von 6 Monaten, Kennzeichnung „Bald fällig“ und „Abgelaufen“
- Farbige Kategorien mit Unterkategorien, Suche und Filter
- Markierung des ältesten Exemplars, wenn ein gesuchter Artikel in mehreren Fächern liegt
- Entnehmen, Umbuchen und Verlauf je Artikel
- Gemeinsamer Stand in Android-App und Weboberfläche
- Export und Import des Bestands als JSON in der Weboberfläche
- Optional: entnommene Artikel auf eine Liste der App [Einkaufsliste](https://github.com/ckbaxter/einkaufsliste) setzen

## Schnellstart

Voraussetzungen:

- Server: Docker mit Compose, `git`, `make`
- App: Android ab Version 16
- Für Android-App und iPad: Reverse-Proxy mit HTTPS

Server auf dem Docker-Host starten:

```bash
git clone https://github.com/ckbaxter/frostock.git
cd frostock
mkdir -p data && sudo chown -R 10001:10001 data   # Container läuft als Benutzer 10001, sonst startet er nicht
make deploy
docker logs frostock   # zeigt den Kopplungscode
```

Danach:

1. Weboberfläche unter `http://localhost:8080` bzw. über die HTTPS-Adresse öffnen und mit dem Code koppeln.
2. Für Android die APK unter [Releases](https://github.com/ckbaxter/frostock/releases) laden, installieren, HTTPS-Adresse und Code eingeben.

Der Code gilt 5 Minuten. Ein neuer Code für weitere Geräte:

```bash
docker exec frostock python -m frostock.cli new-code
```

Optionale Anbindung der Einkaufsliste: dort `make frostock-token` ausführen, in der `.env` von Frostock `EINKAUFSLISTE_URL` (HTTPS-Adresse) und `EINKAUFSLISTE_TOKEN` eintragen, dann erneut `make deploy`.

## Lizenz

MIT, siehe [LICENSE](LICENSE).
