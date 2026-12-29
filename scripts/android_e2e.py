#!/usr/bin/env python3
"""Spielt die App im laufenden Emulator gegen einen echten Server durch: scripts/android_e2e.py <apk>

Geprüft wird, was Unit-Tests nicht sehen: Kopplung, Live-Aktualisierung, Kopplungscode für ein weiteres Gerät, Versionen und
das Abmelden von einem anderen Gerät aus. Bildschirmfotos landen in e2e/.

Getestet wird die unveränderte Release-Variante. Sie spricht nur HTTPS und vertraut nur den Zertifikaten des Systems,
deshalb bekommt der Emulator eine Wegwerf-Zertifizierungsstelle. Das geht nur mit Root, also mit einem Image ohne
Play Store (google_apis). Braucht adb, openssl und die Pakete aus app/requirements.txt.
"""
import atexit
import json
import os
import re
import ssl
import subprocess
import sys
import tempfile
import time
import urllib.request
import xml.etree.ElementTree as ET
from datetime import date
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
APP = "de.ckbaxter.frostock"
SHOTS = Path("e2e")
WORK = Path(tempfile.mkdtemp(prefix="e2e-"))
PORT = 8443
ENV = {**os.environ, "FROSTOCK_DATA_DIR": str(WORK / "data"), "PYTHONPATH": str(ROOT / "app")}


# ---------- Zertifikate ----------

def openssl(*args):
    return subprocess.run(["openssl", *args], check=True, capture_output=True, text=True, cwd=WORK).stdout


def make_certificates():
    """Zertifizierungsstelle und Server-Zertifikat. 10.0.2.2 ist im Emulator der Rechner, auf dem er läuft."""
    openssl("req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "2", "-subj", "/CN=Frostock Testlauf",
            "-addext", "keyUsage=critical,keyCertSign", "-keyout", "ca.key", "-out", "ca.pem")
    openssl("req", "-newkey", "rsa:2048", "-nodes", "-subj", "/CN=10.0.2.2", "-keyout", "server.key", "-out", "server.csr")
    (WORK / "server.ext").write_text("subjectAltName=IP:10.0.2.2,IP:127.0.0.1\nextendedKeyUsage=serverAuth\n")
    openssl("x509", "-req", "-days", "2", "-in", "server.csr", "-CA", "ca.pem", "-CAkey", "ca.key", "-CAcreateserial",
            "-extfile", "server.ext", "-out", "server.pem")


# Eine Kopie der System-Zertifikate mit unserem dazu wird über den schreibgeschützten Ordner gelegt. Seit Android 14
# liegen die Zertifikate in einem Modul, dann auch dort, in der Umgebung von Zygote, aus der jede App startet.
# Manche Treffer von pidof leben nur kurz. Ist ein Prozess schon wieder weg, ist das kein Fehler.
TRUST = """set -e
system=/system/etc/security/cacerts
module=/apex/com.android.conscrypt/cacerts
source=$system
if [ -d $module ]; then source=$module; fi
mkdir -p /data/local/tmp/cacerts
cp $source/* /data/local/tmp/cacerts/
mount -t tmpfs tmpfs $system
cp /data/local/tmp/cacerts/* /data/local/tmp/{name} $system/
chown root:root $system/*
chmod 644 $system/*
chcon u:object_r:system_file:s0 $system $system/*
if [ -d $module ]; then
  for pid in $(pidof zygote64) $(pidof zygote); do
    nsenter --mount=/proc/$pid/ns/mnt -- /bin/mount --bind $system $module || [ ! -d /proc/$pid ]
  done
fi
"""


def trust_certificate():
    name = openssl("x509", "-in", "ca.pem", "-noout", "-subject_hash_old").strip() + ".0"
    (WORK / name).write_text((WORK / "ca.pem").read_text())
    (WORK / "trust.sh").write_text(TRUST.replace("{name}", name))
    adb("root")
    time.sleep(3)
    adb("wait-for-device")
    adb("push", str(WORK / name), f"/data/local/tmp/{name}")
    adb("push", str(WORK / "trust.sh"), "/data/local/tmp/trust.sh")
    result = subprocess.run(["adb", "shell", "sh", "/data/local/tmp/trust.sh"], capture_output=True, text=True)
    if result.returncode:
        sys.exit(f"✗ Zertifikat lässt sich nicht einrichten: {result.stdout}{result.stderr}")


# ---------- Server ----------

class Server:
    def start(self):
        self.process = subprocess.Popen([sys.executable, "-m", "uvicorn", "frostock.main:app", "--port", str(PORT),
                                         "--ssl-keyfile", WORK / "server.key", "--ssl-certfile", WORK / "server.pem",
                                         "--timeout-graceful-shutdown", "1", "--log-level", "warning"], env=ENV)
        atexit.register(self.process.kill)  # sonst hielte der Server den CI-Schritt nach einem Fehler offen
        wait("Server startet", lambda: call("GET", "/health"))

    def stop(self):
        self.process.terminate()
        self.process.wait(15)


TOKEN = None


def call(method, path, body=None):
    request = urllib.request.Request(f"https://127.0.0.1:{PORT}/api/v1{path}", method=method,
                                     data=json.dumps(body).encode() if body is not None else None,
                                     headers={"Content-Type": "application/json", "Authorization": f"Bearer {TOKEN}"})
    try:
        with urllib.request.urlopen(request, timeout=5, context=ssl.create_default_context(cafile=WORK / "ca.pem")) as r:
            return json.loads(r.read() or "null")
    except OSError as e:
        if getattr(e, "code", None):
            raise RuntimeError(f"{method} {path}: {e.code}") from e
        return None


def new_code():
    out = subprocess.run([sys.executable, "-m", "frostock.cli", "new-code"], env=ENV, check=True,
                         capture_output=True, text=True).stdout
    return re.search(r"\d{6}", out).group(0)


# ---------- Emulator ----------

def adb(*args, check=True):
    return subprocess.run(["adb", *args], check=check, capture_output=True, text=True).stdout


def wait(what, probe, timeout=60):
    end = time.time() + timeout
    while time.time() < end:
        result = probe()
        if result:
            return result
        time.sleep(0.7)
    shot("fehler")
    print(adb("logcat", "-d", "-b", "crash", check=False)[-4000:])
    print("Sichtbar:", [n["text"] for n in nodes()])
    sys.exit(f"✗ Nicht eingetreten: {what}")


def nodes():
    adb("shell", "uiautomator", "dump", "/data/local/tmp/ui.xml", check=False)
    xml = adb("shell", "cat", "/data/local/tmp/ui.xml", check=False)
    try:
        root = ET.fromstring(xml)
    except ET.ParseError:
        return []
    found = []
    for n in root.iter("node"):
        x1, y1, x2, y2 = map(int, re.findall(r"-?\d+", n.get("bounds")))
        found.append({"text": n.get("text") or n.get("content-desc") or "", "class": n.get("class"),
                      "x": (x1 + x2) // 2, "y": (y1 + y2) // 2})
    return found


def find(text, exact=False):
    return next((n for n in nodes() if (n["text"] == text if exact else text in n["text"])), None)


def see(text, timeout=60):
    return wait(f"„{text}“ ist zu sehen", lambda: find(text), timeout)


def gone(text):
    wait(f"„{text}“ ist verschwunden", lambda: not find(text))


def tap(text, exact=False):
    n = wait(f"„{text}“ zum Antippen", lambda: find(text, exact))
    adb("shell", "input", "tap", str(n["x"]), str(n["y"]))
    time.sleep(0.8)


def scroll_to(text, exact=False):
    """Nach unten blättern, bis der Text zu sehen ist. Listen zeichnen nur, was auf den Bildschirm passt."""
    width, height = map(int, re.findall(r"(\d+)x(\d+)", adb("shell", "wm", "size"))[-1])
    for _ in range(12):
        if find(text, exact):
            return
        # Oberhalb der unteren Menüleiste ansetzen, dort blättert nichts
        adb("shell", "input", "swipe", *(str(int(v)) for v in (width / 2, height * 0.7, width / 2, height * 0.3)), "500")
        time.sleep(1)
    see(text, timeout=5)


def type_text(text):
    adb("shell", "input", "text", text.replace(" ", "%s"))
    time.sleep(0.5)


def key(code):
    adb("shell", "input", "keyevent", str(code))
    time.sleep(0.5)


def hide_keyboard():
    if "mInputShown=true" in adb("shell", "dumpsys", "input_method"):
        key(4)


def fill(index, text):
    """Tippt in das n-te Textfeld und ersetzt dessen Inhalt."""
    n = [n for n in nodes() if n["class"] == "android.widget.EditText"][index]
    adb("shell", "input", "tap", str(n["x"]), str(n["y"]))
    time.sleep(0.8)
    key(123)  # ans Ende
    adb("shell", "input", "keyevent", *["67"] * 45)
    type_text(text)
    hide_keyboard()


def shot(name):
    SHOTS.mkdir(exist_ok=True)
    time.sleep(0.8)
    with open(SHOTS / f"{name}.png", "wb") as f:
        subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=f, check=False)


def launch():
    adb("shell", "am", "start", "-W", "-n", f"{APP}/.MainActivity")


def main():
    global TOKEN
    make_certificates()
    server = Server()
    server.start()
    TOKEN = call("POST", "/devices/pair", {"code": new_code(), "name": "iPad"})["token"]

    print("Kopplung")
    adb("logcat", "-b", "all", "-c", check=False)
    trust_certificate()
    adb("install", "-r", sys.argv[1])
    launch()
    see("Frostock einrichten")
    fill(0, f"https://10.0.2.2:{PORT}")
    fill(1, new_code())
    fill(2, "Testhandy")
    shot("01-kopplung")
    tap("Koppeln", exact=True)
    # Der Starttest hat die App schon installiert, für Android ist das hier also ein Update
    see("Neu in Version 999.0.0")
    tap("Schließen", exact=True)

    print("Änderungen von einem anderen Gerät erscheinen von selbst")
    freezer = call("POST", "/freezers", {"name": "Truhe Test"})
    compartment = call("POST", "/compartments", {"freezerId": freezer["id"], "number": 1})
    call("POST", "/articles", {"name": "Lasagne", "packs": 2, "frozenOn": str(date.today()), "compartmentId": compartment["id"]})
    see("Lasagne")
    article = call("GET", "/articles")[0]
    call("PATCH", f"/articles/{article['id']}", {"version": article["version"], "opened": True})
    see("1 offen")
    shot("02-bestand")
    tap("Filter anzeigen", exact=True)
    for chip in ("Alle 1", "Bald fällig 0", "Abgelaufen 0", "Angebrochen 1", "Kategorie"):
        wait(f"Filter „{chip}“ ist ohne Scrollen zu sehen", lambda: find(chip, exact=True), 20)
    shot("02-filter")
    tap("Filter einklappen", exact=True)
    tap("Suchen", exact=True)
    fill(0, "lasagne")
    see("OFFEN")
    shot("02-suche")
    tap("Suche schließen", exact=True)
    gone("OFFEN")

    print("Kopplungscode für ein weiteres Gerät")
    tap("Einstellungen", exact=True)
    see("Design")
    scroll_to("Weiteres Gerät koppeln", exact=True)
    tap("Weiteres Gerät koppeln", exact=True)
    see("Kopplungscode")
    code = wait("Der Code ist zu sehen",
                lambda: next((n["text"] for n in nodes() if re.fullmatch(r"\d{3} \d{3}", n["text"])), None))
    see("5 Minuten gültig")
    shot("03-kopplungscode")
    if not call("POST", "/devices/pair", {"code": code.replace(" ", ""), "name": "Zweites Handy"}):
        sys.exit("✗ Der angezeigte Code koppelt kein Gerät")
    tap("Fertig", exact=True)
    gone("5 Minuten gültig")

    print("Versionen")
    server_version = call("GET", "/health")["version"]
    scroll_to(server_version, exact=True)
    see("999.0.0")
    shot("04-version")

    print("Gerät von einem anderen Gerät aus abmelden")
    phone = next(d for d in call("GET", "/devices") if d["name"] == "Testhandy")
    call("DELETE", f"/devices/{phone['id']}")
    wait("Der Zugang ist gesperrt", lambda: "Testhandy" not in [d["name"] for d in call("GET", "/devices")])

    if f"Process: {APP}" in adb("logcat", "-d", "-b", "crash", check=False):
        sys.exit("✗ Die App ist zwischendurch abgestürzt")
    server.stop()
    print("✓ Durchlauf bestanden")


if __name__ == "__main__":
    main()
