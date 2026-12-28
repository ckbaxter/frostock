#!/usr/bin/env python3
"""Spielt „Frostock Solo“ im laufenden Emulator ohne Netz durch: scripts/android_solo_e2e.py <apk>

Geprüft wird, was Unit-Tests nicht sehen: Start ohne Kopplung, Speichern über einen Neustart hinweg, beschädigte
Dateien und dass die App neben der Server-App installiert ist. Läuft nach scripts/android_e2e.py und nutzt dessen
Werkzeuge. Braucht Root, also ein Image ohne Play Store (google_apis). Bildschirmfotos landen in e2e/.
"""
import sys
import time

import android_e2e as e2e
from android_e2e import adb, fill, find, gone, scroll_to, see, shot, tap, wait

SERVER_APP = e2e.APP
APP = e2e.APP = f"{SERVER_APP}.solo"
DATA = f"/data/data/{APP}/files/solo/daten.json"
BEFORE = f"/data/data/{APP}/files/solo/daten.vorher.json"


def launch():
    # Die Klassen heißen in beiden Apps gleich, nur die Kennung der App ist anders
    adb("shell", "am", "start", "-W", "-n", f"{APP}/{SERVER_APP}.MainActivity")


def stop():
    adb("shell", "am", "force-stop", APP)


def saved(text):
    return text in adb("shell", "cat", DATA, check=False)


def without_server_words(where):
    """Texte, die nur in die App mit Server gehören."""
    for n in e2e.nodes():
        for word in ("Server", "Kopplung", "koppeln", "Abmelden", "iPad", "Web-App", "Dieses Gerät", "Verbunden mit", "ktualisiert:"):
            if word in n["text"]:
                sys.exit(f"✗ {where}: „{n['text']}“ gehört nicht in die App ohne Server")


def main():
    adb("root")
    time.sleep(3)
    adb("wait-for-device")
    adb("shell", "cmd", "connectivity", "airplane-mode", "enable")
    adb("logcat", "-b", "all", "-c", check=False)

    print("Erster Start ohne Netz und ohne Kopplung")
    adb("install", "-r", sys.argv[1])
    for package in (SERVER_APP, APP):
        if f"package:{package}\n" not in adb("shell", "pm", "list", "packages", SERVER_APP):
            sys.exit(f"✗ {package} ist nicht installiert")
    launch()
    see("Dein erster Gefrierschrank")
    without_server_words("Erster Start")
    shot("solo-01-start")

    print("Gefrierschrank und Artikel anlegen")
    fill(0, "Garage")
    fill(1, "3")
    tap("Gefrierschrank anlegen", exact=True)
    see("Fach 3")
    without_server_words("Leerer Bestand")
    tap("Artikel in Fach 1 hinzufügen")
    see("Neuer Artikel")
    fill(0, "Lasagne")
    see("Vorschlag")  # Kategorie aus der Stichwortliste
    shot("solo-02-vorschlag")
    scroll_to("+1", exact=True)  # die erste Zeile sind die Packungen
    tap("+1", exact=True)
    # Unten geht es weiter: Der Hinweis steht da, blättert beim Antippen und verschwindet am Ende
    see("Weitere Angaben")
    shot("solo-02-formular")
    for _ in range(12):
        if not find("Weitere Angaben"):
            break
        tap("Weitere Angaben")
    gone("Weitere Angaben")
    see("Garage · 3")  # die Fächer stehen am Ende
    shot("solo-02-formular-ende")
    tap("In Fach einlagern", exact=True)
    see("2×")
    without_server_words("Bestand")
    shot("solo-02-bestand")

    print("Angebrochen markieren, entnehmen und umbuchen")
    tap("Lasagne")
    see("Alles noch verschlossen")
    tap("Angebrochen", exact=True)
    see("1 von 2 Packungen ist offen")
    wait("Die Markierung ist gespeichert", lambda: saved('"opened":true'))
    shot("solo-03-angebrochen")
    scroll_to("−1", exact=True)
    tap("−1", exact=True)
    wait("Die Entnahme ist gespeichert", lambda: saved('"kind":"adjust"'))
    see("Alles noch verschlossen")
    wait("Die Markierung ist mit der Entnahme weg", lambda: not saved('"opened":true'))
    without_server_words("Detailblatt")
    shot("solo-03-artikel")
    scroll_to("Umbuchen", exact=True)
    tap("Umbuchen", exact=True)
    scroll_to("Garage · Fach 2", exact=True)
    tap("Garage · Fach 2", exact=True)
    wait("Die Umbuchung ist gespeichert", lambda: saved('"kind":"move"'))
    scroll_to("Umgebucht")

    print("Neustart behält alles")
    stop()
    launch()
    see("Lasagne")
    gone("2×")  # bei einer Packung steht keine Zahl
    wait("Eine Packung ist gespeichert", lambda: saved('"packs":1'))
    tap("Lasagne")
    see("Garage · Fach 2")
    scroll_to("Umgebucht")

    print("Beschädigte Datei: Der Stand davor kommt zurück")
    stop()
    adb("shell", f"echo kaputt > {DATA}")
    launch()
    see("Lasagne")
    gone("2×")
    tap("Lasagne")
    see("Garage · Fach 1")
    scroll_to("−1", exact=True)
    tap("−1", exact=True)
    wait("Die Datei ist wieder lesbar", lambda: saved('"name":"Lasagne"'))

    print("Einstellungen ohne Server")
    stop()
    launch()
    see("leer")
    tap("Einstellungen", exact=True)
    see("Design")
    shot("solo-04-einstellungen")
    without_server_words("Einstellungen")
    scroll_to("Version", exact=True)
    without_server_words("Einstellungen, Mitte")
    scroll_to("Nach Updates suchen")
    without_server_words("Einstellungen, unten")

    print("Beide Dateien beschädigt: eine Meldung und kein leerer Bestand")
    stop()
    adb("shell", f"echo kaputt > {DATA}; echo kaputt > {BEFORE}")
    launch()
    see("ist beschädigt")
    if find("Dein erster Gefrierschrank"):
        sys.exit("✗ Die App tut so, als gäbe es noch keinen Bestand")
    shot("solo-05-beschaedigt")
    if not saved("kaputt"):
        sys.exit("✗ Die beschädigte Datei wurde überschrieben")

    if f"Process: {APP}" in adb("logcat", "-d", "-b", "crash", check=False):
        sys.exit("✗ Die App ist zwischendurch abgestürzt")
    print("✓ Durchlauf ohne Server bestanden")


if __name__ == "__main__":
    main()
