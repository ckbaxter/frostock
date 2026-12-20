# Frostock

Verwaltung für zwei Gefriergeräte im Heimnetz: Was liegt wo, wie viel ist da, was wird bald fällig. Der Server läuft als Docker-Container im Heimnetz. Die Android-App und die Weboberfläche für das iPad zeigen denselben Stand.

**Status:** Planung. Konzept, Umsetzungsplan und Icon stehen, Code gibt es noch nicht. Der Plan mit Phasen, Datenmodell und Release-Ablauf liegt in [`docs/plan.md`](docs/plan.md).

## Aufbau

| Ordner | Inhalt |
|---|---|
| `app/` | Server (folgt in Phase 2) |
| `web/` | Weboberfläche als PWA (Phase 3) |
| `android/` | Android-App (Phase 4) |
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

## Releases und Pakete

- Server und Weboberfläche: Container-Image in der GitHub Container Registry (`ghcr.io/ckbaxter/frostock`) und GitHub-Release je Tag `vX.Y.Z`.
- Android-App: signierte APK als Anhang am GitHub-Release je Tag `android-vX.Y.Z`.

## Lizenz

MIT, siehe [LICENSE](LICENSE).
