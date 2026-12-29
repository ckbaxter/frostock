# Änderungen an der Android-App

Neue Änderungen kommen unter `## [Unreleased]` (ein Stichpunkt je Änderung, kurz, ohne Versionsnummer). Beim App-Release macht `make android-release V=X.Y.Z` daraus den Abschnitt `## [X.Y.Z] - Datum`, committet ihn und setzt den Tag `android-vX.Y.Z`. Beide Apps, die mit Server und „Frostock Solo“, erscheinen gemeinsam und teilen sich diese Datei: Betrifft ein Punkt nur eine davon, steht das dabei. Jeder Abschnitt `## [X.Y.Z]` wird als Beschreibung in beide GitHub-Releases übernommen. Änderungen am Server stehen im `CHANGELOG.md` im Hauptordner.

## [Unreleased]

## [1.14.3] - 2026-12-29

- Einkaufsliste (App mit Server): Die Frage erscheint erst, wenn du den Artikel schließt, nicht mehr mitten beim Tippen. Die Knöpfe reagieren erst nach einem kurzen Moment, und Antippen neben dem Fenster schließt es nicht. Buchst du die Packung vorher zurück, entfällt die Frage.

## [1.14.2] - 2026-12-29

- Technische Komponenten im Hintergrund wurden aktualisiert (core-ktx 1.16.0 → 1.20.0).

## [1.14.1] - 2026-12-28

- Behoben: Bei einzelnen Artikeln reagierte im geöffneten Detailblatt keine Taste und kein Eingabefeld. Es traf Artikel, deren Angaben samt Verlauf den Bildschirm fast genau füllten.

## [1.14.0] - 2026-12-28

- Neu: Beim Anlegen wählt Frostock die Kategorie passend zum Namen aus. Gab es den Artikel schon einmal (auch wenn er gelöscht ist), übernimmt es dessen Kategorien. Sonst hilft eine Stichwortliste, dann steht „Vorschlag“ daneben. Sobald du selbst eine Kategorie antippst, ändert Frostock nichts mehr.
- Artikel anlegen und bearbeiten: Die Kategorien stehen jetzt platzsparend direkt unter dem Namen.
- Artikel anlegen und bearbeiten: Geht es im Fenster unten weiter, steht dort jetzt „Weitere Angaben“ mit einem Pfeil. Ein Tipp darauf blättert weiter.
- Einstellungen → Updates: „Zuletzt geprüft“ steht jetzt immer da, auch neben dem Ergebnis der Suche. Nach einer fehlgeschlagenen Suche ist es der Zeitpunkt der letzten erfolgreichen.
- Behoben: „Packungen“ bricht im Artikelformular nicht mehr mitten im Wort um.

## [1.13.1] - 2026-12-28

- Bestand: Die Filter brechen jetzt in die nächste Zeile um. So sind alle sichtbar, ohne seitlich zu scrollen.
- Behoben: Steht die Menge auf 0, zeigt der Bestand nicht mehr „0 Port.“ oder „0 g“ an.

## [1.13.0] - 2026-12-28

- Neu: Artikel lassen sich als „Angebrochen“ markieren, mit einem Schalter im Artikel. Im Bestand steht dann „offen“ (bei mehreren Packungen „1 offen“), dazu gibt es den Filter „Angebrochen“. Wird eine Packung entnommen, entfällt die Markierung von selbst. Die App mit Server braucht dafür den nächsten Server-Release nach 1.5.3, vorher fehlt der Schalter.
- Suche: Angebrochene Artikel sind blau hervorgehoben („Offen“), so wie bisher schon das älteste Exemplar („Älteste“). Trifft beides zu, steht dort „Offen · Älteste“.

## [1.12.0] - 2026-12-27

- Bestand: Die Anzahl der Packungen steht jetzt gut sichtbar als „3×“ vor Gramm und Portionen, aber nur ab 2 Stück. „1 Pkg“ entfällt, Artikel ohne Packungen zeigen „leer“.

## [1.11.0] - 2026-12-27

- Beide Apps laufen jetzt schon ab Android 12 (bisher Android 16).

## [1.10.0] - 2026-12-27

- Neu: „Frostock Solo“, eine eigene App, die ganz ohne Server auf einem einzelnen Handy läuft. Für die App mit Server ändert sich nichts.

## [1.9.2] - 2026-12-26

- Die Leiste unten ist niedriger, dadurch ist mehr Platz für den Inhalt.

## [1.9.1] - 2026-12-26

- Die Leiste unten zeigt nur noch Symbole, ohne Beschriftung.
- „Mehr“ heißt in Hinweistexten und beim Vorlesen jetzt „Einstellungen“, wie in der Web-App.

## [1.9.0] - 2026-12-26

- Mehr → Dieses Gerät: „Weiteres Gerät koppeln“ zeigt einen neuen Kopplungscode samt Server-Adresse.

## [1.8.1] - 2026-12-25

- Behoben: Die automatische Update-Suche lief nur, wenn die App neu gestartet wurde. Jetzt sucht sie auch, wenn du sie aus dem Hintergrund wieder öffnest und die letzte Prüfung einen Tag her ist.

## [1.8.0] - 2026-12-23

- Mehr: Der Aufbau ist jetzt derselbe wie in der App Einkaufsliste. „Ansicht“ heißt „Design“.
- Mehr: „Jetzt aktualisieren“ und der Zeitpunkt der letzten Aktualisierung entfallen. Aktualisiert wird im Bestand durch Ziehen nach unten, der Zeitpunkt steht dort am Ende der Liste.

## [1.7.0] - 2026-12-23

- Meldungen erscheinen jetzt über dem Detailblatt und den Dialogen. Bisher lagen sie dahinter: Schlug Bearbeiten, Löschen oder Umbuchen fehl (z. B. ohne Verbindung zum Server), sah es aus, als passiere nichts.
- Artikel bearbeiten: Fehler stehen fest oben im Formular. Wurde der Artikel inzwischen woanders geändert, klappt das Speichern jetzt beim zweiten Versuch. Bisher schlug es immer wieder fehl.
- Während des Speicherns und Löschens zeigt der Knopf „Speichert …“ bzw. „Löscht …“.
- Updates: Auch bei der Suche von Hand öffnet sich ein Fenster mit den Neuerungen. Es zeigt alle Versionen seit der installierten, nicht nur die neueste.
- Nach einem Update zeigt die App beim ersten Start einmal, was neu ist. Bei rein technischen Updates entfällt das Fenster.
- Mehr → Updates: „Was ist neu?“ zeigt die Änderungen aller bisherigen Versionen, auch offline.

## [1.6.0] - 2026-12-23

- Einkaufsliste: Steht ein entnommener oder gelöschter Artikel schon auf der gewählten Einkaufsliste, fragt die App, ob die Menge erhöht werden soll (z. B. auf 2×). Bei Mengen wie „250 g“ kommt nur ein Hinweis. Dafür braucht es die nächste Server-Version nach 1.3.1 und die nächste Version der Einkaufsliste nach 0.1.0.

## [1.5.3] - 2026-12-23

- Artikel anlegen und bearbeiten: Packungen und Portionen haben jetzt −1/+1 wie im Detailblatt. Die Zahl lässt sich weiter direkt eintippen. Portionen bleiben leer, bis du sie angibst.

## [1.5.2] - 2026-12-23

- Die App ist deutlich kleiner: Ungenutzter Code der Bibliotheken wird beim Bauen entfernt.

## [1.5.1] - 2026-12-23

- Suche: Hat ein Artikel Exemplare in mehreren Fächern, ist das älteste markiert („Älteste“). Jede Zeile zeigt bei der Suche das Alter („seit 27.09. · 87 Tage“). Verglichen wird über alle Gefrierschränke, leere Artikel zählen nicht mit.

## [1.5.0] - 2026-12-22

- Einkaufsliste: Der Reiter „Einkauf“ entfällt. Nach dem Entnehmen oder Löschen fragt die App, auf welche Liste der App „Einkaufsliste“ der Artikel soll. Dafür braucht es die nächste Server-Version nach 1.2.10 und die Einrichtung am Server.

## [1.4.3] - 2026-12-22

- Technische Komponenten im Hintergrund wurden aktualisiert, unter anderem die Oberflächen-Bibliothek Compose und OkHttp 5 für die Verbindung zum Server.

## [1.4.2] - 2026-12-22

- Abmelden: Das Gerät wird jetzt auch am Server abgemeldet, nicht nur in der App. Bestätigt der Server das nicht, weist die App darauf hin. Dafür braucht es die nächste Server-Version nach 1.2.7.
- Beim Wechsel auf ein neues Handy wird die Anmeldung nicht mehr mit übertragen. Das neue Handy wird neu gekoppelt.
- Kopplung: Die Server-Adresse muss mit `https://` beginnen.

## [1.4.1] - 2026-12-21

- Updates: Die App installiert nicht mehr selbst. „Herunterladen“ öffnet die APK im Browser, installiert wird danach über den Paket-Installer von Android. Damit braucht Frostock die Berechtigung „Apps installieren“ nicht mehr, wegen der Play Protect die App als gefährlich eingestuft hatte.

## [1.4.0] - 2026-12-21

- Updates: Die App sucht einmal am Tag beim Start in den GitHub-Releases nach einer neuen Version und bietet sie mit den Release-Notizen an („Installieren“, „Später“, „Überspringen“). Unter Mehr → Updates lässt sich auch von Hand suchen und die tägliche Prüfung abschalten.
- Updates: Die APK wird vor der Installation per SHA-256, Paketname, Versionsnummer und Signatur geprüft und dann über den Paket-Installer von Android eingespielt. Beim ersten Mal muss „Unbekannte Apps installieren“ für Frostock erlaubt werden.
- „Mehr“ hat einen Punkt am Symbol, wenn ein Update bereitsteht.

## [1.3.0] - 2026-12-21

- Detailblatt: Kategorien stehen als farbige Pillen in ihrer Kategoriefarbe direkt unter dem Namen, Schrift schwarz oder weiß je nach Kontrast.
- Detailblatt: Der Status hat ein Symbol und eine Farbe (grün „In Ordnung“, gelb „Bald fällig“, rot „Abgelaufen“ mit Anzahl Tagen), im dunklen Design aufgehellt.
- Detailblatt: Die Notiz des Artikels wird angezeigt, wenn eine vorhanden ist.

## [1.2.9] - 2026-12-21

- Bestand: Am Ende der Liste steht, wann zuletzt erfolgreich aktualisiert wurde (z. B. „Aktualisiert: vor 2 Min.“). Klappt das Aktualisieren nicht, erscheint oben ein roter Hinweis mit dem Stand der Daten.
- Bestand: Herunterziehen meldet jetzt auch den Erfolg („Aktualisiert ✓“), nicht nur Fehler.
- Mehr → Gerät: Server-Adresse, Zeitpunkt der letzten Aktualisierung, ein letzter Fehler und ein Knopf „Jetzt aktualisieren“.
- Aktualisiert wird nur noch im Vordergrund und beim Zurückkehren in die App sofort. Bisher blieb die Verbindung im Hintergrund offen, und nach der Rückkehr konnte der Stand bis zu einer Minute alt sein.
- Hängt der Ereignisstrom unbemerkt (z. B. nach WLAN-Wechsel), merkt die App das nach 75 Sekunden ohne Ping und verbindet neu.

## [1.2.8] - 2026-12-21

- Bestand: Suche und Filter sind eingeklappt und sitzen als Lupe und Filter-Symbol rechts neben den Gefrierschrank-Tabs. Die Lupe öffnet das Suchfeld (✕ schließt es und löscht den Suchtext), das Filter-Symbol klappt Status, Kategorie und Gruppierung auf. Aktive Filter zeigt eine Zahl am Symbol, eingeklappt stehen sie als kleine Chips mit ✕ unter den Tabs.

## [1.2.7] - 2026-12-21

- Bestand, „Gesamt“ nach Gefrierschrank: Jeder Gefrierschrank hat einen eigenen farbigen Kopf mit Name, Artikelzahl und Position (z. B. „2 / 3“), der beim Scrollen oben stehen bleibt. Die Fächer heißen darunter nur noch „Fach 1“, „Fach 2“ usw.

## [1.2.5] - 2026-12-21

- Kategorie „Gemüse“ (und andere kräftige mittlere Farben) hat jetzt auch in der App weiße statt schwarzer Schrift, wie auf dem Server.

## [1.2.4] - 2026-12-21

- Detailblatt: Packungen und Portionen lassen sich neben −1/+1 auch direkt als Zahl eingeben. Übernommen wird mit „Fertig“ auf der Tastatur oder beim Verlassen des Feldes.
- Mehr: Unter „Version“ stehen die Version der App und die des Servers.

## [1.2.3] - 2026-12-20

- Detailblatt: Packungen und Portionen nur noch mit −1/+1. Das Gewicht wird von Hand eingegeben und mit „Übernehmen“ gespeichert. Portionen und Gewicht sind auch bei bestehenden Artikeln ohne diese Angaben da.
- Artikel bearbeiten: Packungen, Portionen, Gramm und Einfrierdatum lassen sich ändern, also auch nachträglich ergänzen (braucht Server ab der nächsten Version).
- Daten in deutscher Schreibweise (TT.MM.JJJJ), Einfrier- und Haltbarkeitsdatum werden über einen Kalender gewählt. Der Verlauf zeigt die Uhrzeit in Ortszeit.
- Fach wechseln über „Bearbeiten“ scheiterte mit einem Versionskonflikt.

## [1.2.2] - 2026-12-20

- Graue Kacheln und Kategoriechips haben weiße statt schwarzer Schrift (die Farbe kommt vom Server, das Artikelformular rechnet gleich).
## [1.2.1] - 2026-12-20

- Mehr: Der Name eines Gefrierschranks bricht nicht mehr buchstabenweise um. Name und Pfeile stehen in einer Zeile, Umbenennen und Löschen darunter.
- Mehr: „Bald fällig“ zeigt nach dem Speichern „Gespeichert ✓“ direkt am Feld (die Tastatur verdeckte die Meldung unten). Die Tastatur wird beim Speichern geschlossen.
## [1.2.0] - 2026-12-20

- Mehr: Gefrierschränke lassen sich mit Pfeilen umsortieren. Die Reihenfolge gilt für dieses Gerät (Tabs im Bestand).
- Mehr: Die Einstellung „Bald fällig“ bestätigt das Speichern mit einer Meldung und prüft den Bereich (1 bis 365 Tage).
- „Gesamt“ ist kein eigener Menüpunkt mehr, sondern der erste Tab im Bestand (Gesamt, Rechts, Links). Dort lässt sich nach Gefrierschrank oder Kategorie gruppieren, und jedes Fach hat sein Plus.

## [1.1.0] - 2026-12-20

- Bestand: Zum Aktualisieren von oben nach unten ziehen.
- Neue Ansicht „Gesamt“: alle Gefrierschränke auf einen Blick, gruppiert nach Gefrierschrank oder nach Kategorie, mit Suche und Statusfilter.
- Artikelformular: Speichern-Schaltfläche deutlicher (gefüllt, immer sichtbar).
- Bestand: Plus-Schaltfläche an jedem Fach (neuer Artikel direkt in diesem Fach), Artikelzahl als kleines Kennzeichen neben der Fach-Überschrift.
- Mehr: Darstellung Automatisch, Hell oder Dunkel wählbar.
- Artikel anlegen: Kategorien in ihrer Farbe dargestellt.

## [1.0.1] - 2026-12-20

- Bestand: Status (abgelaufen, Tage bis fällig) in der Mengenzeile statt darunter, Kacheln kompakter, Fächer als Kästen mit zentrierter Überschrift und Artikelzahl (wie im Mockup).

## [1.0.0] - 2026-12-20
- Kopplung mit dem Server per Code, Gerätename und Server-Adresse.
- Bestand nach Gefrierschränken und Fächern, mit Status-Filtern, Kategorie-Filter und Suche.
- Artikel anlegen, bearbeiten, Mengen ändern, umbuchen, löschen; Verlauf im Detailblatt.
- Einkaufsliste, Kategorien mit Unterkategorien, Gefrierschränke und Fächer verwalten.
- Synchronisation über den Ereignisstrom des Servers, mit Polling-Fallback.
