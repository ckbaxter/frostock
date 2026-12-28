# Frostock Solo

Gefrierschrank-Verwaltung für ein einzelnes Android-Handy, komplett ohne Server: keine Anmeldung, keine Einrichtung. Du siehst, was wo liegt, wie viel da ist und was bald fällig wird.

Du möchtest den Bestand mit mehreren Personen oder Geräten teilen? Dafür gibt es [Frostock mit Server](../README.md). Beide im Vergleich: [Welche App passt?](../README.md#welche-app-passt)

| Erster Start | Bestand | Artikel |
|---|---|---|
| <img src="screenshots/solo-start.png" alt="Erster Start von Frostock Solo: Gefrierschrank anlegen" width="250"> | <img src="screenshots/bestand-android.png" alt="Bestand mit zwei Gefrierschränken, nach Fächern" width="250"> | <img src="screenshots/solo-artikel.png" alt="Artikel mit Mengen und Haltbarkeit" width="250"> |

## Installieren

Du brauchst ein Handy mit Android 12 oder neuer. Android 12 und 13 bekommen von Google keine Sicherheitsupdates mehr. Alle Schritte gehen direkt am Handy.

1. Das [neueste Release von Frostock Solo](https://github.com/ckbaxter/frostock/releases/latest) öffnen.
2. Dort unter „Assets“ die Datei `frostock-solo-X.Y.Z.apk` antippen und herunterladen.
3. Die heruntergeladene Datei öffnen. Beim ersten Mal fragt Android, ob der Browser Apps installieren darf: In den Einstellungen erlauben, zurückgehen und „Installieren“ antippen.
4. „Frostock Solo“ öffnen.

## Loslegen

1. Dem ersten Gefrierschrank einen Namen geben, die Anzahl der Fächer eintragen und „Gefrierschrank anlegen“ antippen.
2. Beim passenden Fach auf „+“ tippen, Namen und Menge eintragen und „In Fach einlagern“ antippen. Die Haltbarkeit schlägt die App mit 6 Monaten vor.
3. Zum Entnehmen den Artikel antippen und „−1“ drücken. Dort lässt er sich auch umbuchen, bearbeiten und löschen.

Weitere Gefrierschränke und Fächer legst du unter Einstellungen (Zahnrad unten) an.

## Funktionen

- Mehrere Gefrierschränke mit Fächern, dazu Packungen, Gramm und Portionen je Artikel
- Kennzeichnung „Bald fällig“ und „Abgelaufen“, die Frist ist einstellbar
- Angebrochene Artikel markieren und danach filtern
- Farbige Kategorien mit Unterkategorien, frei änderbar, Suche und Filter
- Kategorie beim Anlegen automatisch gewählt, nach früheren Artikeln oder einer Stichwortliste
- Suche hebt Angebrochenes hervor und, wenn ein Artikel in mehreren Fächern liegt, das älteste Exemplar
- Verlauf je Artikel. Behalten werden die letzten 2.000 Buchungen insgesamt
- Helles, dunkles oder automatisches Design

## Updates

Die App sucht einmal am Tag auf GitHub nach einer neuen Version und meldet sich dann. Von Hand geht es unter Einstellungen → Updates. Die neue Version wird über die alte installiert, der Bestand bleibt erhalten.

## Deine Daten

- **Wo sie liegen:** nur auf deinem Handy. Es gibt kein Konto und keine Auswertung.
- **Wann die App ins Internet geht:** nur für die Update-Suche bei GitHub (abschaltbar).
- **Sicherung und neues Handy:** Ist die Sicherung von Android eingeschaltet, ist der Bestand darin enthalten und kommt beim Einrichten auf ein neues Handy mit. Je nach Einstellung liegt er dann auch in deinem Google-Konto. Ohne diese Sicherung ist er weg, wenn das Handy verloren geht oder du die App deinstallierst.

## Später doch ein Server?

Dann installierst du [Frostock mit Server](../README.md). Beide Apps laufen nebeneinander, den Bestand legst du dort neu an.
