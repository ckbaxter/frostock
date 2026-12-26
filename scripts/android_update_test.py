#!/usr/bin/env python3
"""Einmalige Prüfung: Übersteht die Server-App das Update von einer alten Version? <alte apk> <neue apk>"""
import re
import sys
from datetime import date

import android_e2e as e2e
from android_e2e import adb, call, fill, find, see, shot, tap, wait

PREFS = f"/data/data/{e2e.APP}/shared_prefs/frostock.xml"
KEEP = ("server", "token", "device", "density", "theme", "freezer_order")


def prefs():
    xml = adb("shell", "cat", PREFS)
    return {k: m.group(0) for k in KEEP if (m := re.search(rf'<\w+ name="{k}"[^>]*>[^<]*', xml))}


def main():
    old, new = sys.argv[1:]
    e2e.make_certificates()
    server = e2e.Server()
    server.start()
    e2e.TOKEN = call("POST", "/devices/pair", {"code": e2e.new_code(), "name": "iPad"})["token"]
    freezers = [call("POST", "/freezers", {"name": n}) for n in ("Alpha", "Beta")]
    comp = call("POST", "/compartments", {"freezerId": freezers[0]["id"], "number": 1})

    def article(name):
        return call("POST", "/articles", {"name": name, "packs": 5, "frozenOn": str(date.today()), "compartmentId": comp["id"]})

    first = article("Lasagne")
    e2e.trust_certificate()

    print("Alte Version koppeln und einstellen")
    adb("install", old)
    e2e.launch()
    see("Frostock einrichten")
    fill(0, f"https://10.0.2.2:{e2e.PORT}")
    fill(1, e2e.new_code())
    fill(2, "Testhandy")
    tap("Koppeln", exact=True)
    see("Lasagne")
    tap("Einstellungen", exact=True)
    tap("Dunkel", exact=True)
    e2e.scroll_to("Beta nach oben", exact=True)
    tap("Beta nach oben", exact=True)
    shot("update-01-alt")
    before = wait("Alle Einstellungen sind gespeichert", lambda: p if len(p := prefs()) >= 5 else None)
    devices = call("GET", "/devices")

    print("Neue Version darüber installieren")
    adb("shell", "am", "force-stop", e2e.APP)
    adb("install", "-r", new)
    e2e.launch()
    see("Neu in Version 999.0.0")
    tap("Schließen", exact=True)
    see("Lasagne")
    shot("update-02-neu")
    if prefs() != before:
        sys.exit("✗ Einstellungen oder Kopplung haben sich geändert: " + ", ".join(k for k in KEEP if prefs().get(k) != before.get(k)))
    if [d["id"] for d in call("GET", "/devices")] != [d["id"] for d in devices]:
        sys.exit("✗ Die Geräteliste am Server hat sich geändert")

    print("Lesen, Live-Aktualisierung und Ändern")
    article("Spinach")
    see("Spinach", timeout=20)  # kürzer als der Abruf jede Minute, also über den Ereignisstrom
    tap("Lasagne")
    see("Portionen")
    tap("−1", exact=True)
    wait("Die Änderung ist am Server", lambda: call("GET", f"/articles/{first['id']}")["packs"] == 4)
    if find("Dein erster Gefrierschrank"):
        sys.exit("✗ Texte aus Frostock Solo in der Server-App")
    if f"Process: {e2e.APP}" in adb("logcat", "-d", "-b", "crash", check=False):
        sys.exit("✗ Die App ist zwischendurch abgestürzt")
    print("Unverändert:", ", ".join(before))
    server.stop()
    print("✓ Update bestanden")


if __name__ == "__main__":
    main()
