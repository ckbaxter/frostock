# Frostock

Verwaltung für zwei Gefriergeräte im Heimnetz: Was liegt wo, wie viel ist da, was wird bald fällig. Der Server läuft als Docker-Container im Heimnetz. Die Android-App und die Weboberfläche für das iPad zeigen denselben Stand.

**Status:** Phasen 1 bis 4 sind umgesetzt, Server, Weboberfläche und Android-App sind im Einsatz. Offen ist Phase 5 (Benachrichtigungen, Frizor-Import). Der Plan mit Phasen, Datenmodell und Release-Ablauf liegt in [`docs/plan.md`](docs/plan.md), die Schnittstelle in [`docs/api.md`](docs/api.md).

## Aufbau

| Ordner | Inhalt |
|---|---|
| `app/` | Server (FastAPI, SQLite) |
| `web/` | Weboberfläche als PWA für das iPad |
| `android/` | Android-App (Kotlin, Jetpack Compose) |
| `docs/` | Plan, API-Beschreibung, Release |
| `assets/icon/` | Icon als SVG, PNG-Exporte per `make icon` |

## Befehle

```
make help                      Alle Ziele anzeigen
make deploy                    Neues Server-Image holen und Container neu starten (auf dem Docker-Host)
make deploy-local              git pull, lokal bauen und dieses Image starten
make release V=X.Y.Z           Server-Release: Tag vX.Y.Z, Image und GitHub-Release entstehen in GitHub Actions
make android-release V=X.Y.Z   App-Release: Tag android-vX.Y.Z, signierte APK in GitHub Actions
make icon                      Icon-PNGs aus den SVG-Dateien erzeugen (braucht rsvg-convert)
```

## Konfiguration

Die Datei `.env` liegt nur lokal, auf dem Docker-Host. Eine Vorlage mit Platzhaltern steht in `.env.example`. Die Daten des Servers liegen im Ordner `data/`, der nie ins Repository gehört.

Der Zugriff läuft über einen HTTPS-Proxy. Läuft er direkt auf dem Docker-Host, beschränkt `HOST_BIND=127.0.0.1` in der `.env` den Port auf diesen Host. So kommt niemand im Heimnetz unverschlüsselt am Proxy vorbei.

### Einkaufsliste anbinden (optional)

Frostock kann entnommene Artikel auf eine Liste der App [Einkaufsliste](https://github.com/ckbaxter/einkaufsliste) setzen:

1. Im Ordner der Einkaufsliste `make frostock-token` ausführen. Der Token erscheint nur einmal.
2. In die `.env` von Frostock `EINKAUFSLISTE_URL` (die HTTPS-Adresse der Einkaufsliste) und `EINKAUFSLISTE_TOKEN` eintragen.
3. `make deploy`

Ohne diese Angaben fragt Frostock nicht nach einer Liste.

## Releases und Pakete

- Server und Weboberfläche: Container-Image in der GitHub Container Registry (`ghcr.io/ckbaxter/frostock`) und GitHub-Release je Tag `vX.Y.Z`.
- Updates von Abhängigkeiten schlägt Dependabot montags vor. Gemergte Updates von Server und App werden montagabends automatisch als Patch-Release veröffentlicht (Details in `docs/plan.md`).
- Android-App: signierte APK als Anhang am GitHub-Release je Tag `android-vX.Y.Z`, dazu `frostock-X.Y.Z.apk.sha256`.
- Die App sucht selbst nach Updates (einmal am Tag oder unter Mehr → Updates). „Herunterladen“ öffnet die APK im Browser, installiert wird über den Paket-Installer von Android. Die App selbst hat kein Installationsrecht, damit Play Protect sie nicht als gefährlich einstuft.

## Lizenz

MIT, siehe [LICENSE](LICENSE).

## Entwicklung

- `make test`: Server-Tests mit pytest
- `make run`: Server lokal ohne Docker starten (Port 8080, Daten in `./data`)

Die Android-Tests laufen in GitHub Actions (`tests.yml`). Lokal braucht es das Android-SDK und `gradle -p android testDebugUnitTest`.
