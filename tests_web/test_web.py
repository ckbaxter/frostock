"""Durchlauf der Weboberfläche in einem echten Browser gegen einen echten Server über HTTPS.

  pip install -r requirements-web.txt && playwright install --with-deps webkit
  python -m pytest tests_web

Standard ist WebKit, die Technik hinter Safari. Mit WEB_BROWSER=chrome läuft er im installierten Chrome,
mit chromium in dem von Playwright.
"""

import os
import re
import socket
import subprocess
import sys
import time
from pathlib import Path

import pytest
from playwright.sync_api import expect, sync_playwright

ROOT = Path(__file__).resolve().parent.parent
IPAD = {"viewport": {"width": 1180, "height": 820}, "has_touch": True, "ignore_https_errors": True, "locale": "de-DE",
        "timezone_id": "Europe/Berlin"}


class Server:
    def __init__(self, folder):
        self.folder = folder
        self.process = None
        with socket.socket() as s:
            s.bind(("127.0.0.1", 0))
            self.port = s.getsockname()[1]
        self.url = f"https://localhost:{self.port}"
        self.env = {**os.environ, "FROSTOCK_DATA_DIR": str(folder), "PYTHONPATH": str(ROOT / "app")}
        subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "2", "-subj", "/CN=localhost",
                        "-keyout", folder / "key.pem", "-out", folder / "cert.pem"], check=True, capture_output=True)

    def start(self):
        self.process = subprocess.Popen(
            [sys.executable, "-m", "uvicorn", "frostock.main:app", "--port", str(self.port), "--log-level", "warning",
             "--ssl-keyfile", self.folder / "key.pem", "--ssl-certfile", self.folder / "cert.pem",
             "--timeout-graceful-shutdown", "1"], env=self.env, cwd=ROOT)
        for _ in range(100):
            with socket.socket() as s:
                if s.connect_ex(("127.0.0.1", self.port)) == 0:
                    return
            time.sleep(0.1)
        raise RuntimeError("Der Server startet nicht")

    def stop(self):
        self.process.terminate()
        self.process.wait(10)

    def code(self):
        out = subprocess.run([sys.executable, "-m", "frostock.cli", "new-code"], env=self.env, check=True,
                             capture_output=True, text=True).stdout
        return out.split(":")[1].split()[0]


@pytest.fixture()
def server(tmp_path):
    s = Server(tmp_path)
    s.start()
    yield s
    s.stop()


@pytest.fixture(scope="session")
def browser():
    with sync_playwright() as p:
        name = os.environ.get("WEB_BROWSER", "webkit")
        b = p.chromium.launch(channel="chrome") if name == "chrome" else getattr(p, name).launch()
        yield b
        b.close()


@pytest.fixture()
def open_page(browser, server):
    """Öffnet je Aufruf ein neues, gekoppeltes Gerät. Fehler und CSP-Verstöße lassen den Test scheitern."""
    problems, contexts = [], []

    def make(name="iPad", **options):
        context = browser.new_context(**{**IPAD, **options})
        contexts.append(context)
        page = context.new_page()
        page.set_default_timeout(10_000)
        page.on("pageerror", lambda e: problems.append(str(e)))
        page.on("console", lambda m: problems.append(m.text) if "Content Security Policy" in m.text else None)
        page.goto(server.url)
        page.get_by_label("Kopplungscode").fill(server.code())
        page.get_by_label("Name dieses Geräts").fill(name)
        page.get_by_role("button", name="Koppeln").click()
        expect(page.locator("#topbar")).to_be_visible()
        return page

    yield make
    for c in contexts:
        c.close()
    assert problems == []


def api(page, method, path, body=None):
    """Anfrage mit dem Token der Seite, als käme sie von einem anderen Gerät."""
    return page.evaluate("""async ([method, path, body]) => {
        const headers = {'Content-Type': 'application/json', Authorization: `Bearer ${session.token}`};
        const r = await fetch('/api/v1' + path, {method, headers, body: body && JSON.stringify(body)});
        return r.status === 204 ? null : r.json();
    }""", [method, path, body])


def menu(page, name):
    page.locator("[data-nav]:visible").filter(has_text=name).first.click()


def test_weiteres_geraet_koppeln(open_page, browser, server):
    page = open_page("iPad")
    menu(page, "Einstellungen")
    expect(page.locator("#devices")).to_contain_text("(dieses Gerät)")

    page.get_by_role("button", name="Weiteres Gerät koppeln").click()
    dialog = page.locator("#dlg")
    expect(dialog.locator(".pair-code")).to_have_text(re.compile(r"^\d{3} \d{3}$"))
    expect(dialog).to_contain_text(server.url)
    code = dialog.locator(".pair-code").inner_text().replace(" ", "")

    # Eine Änderung von einem anderen Gerät zeichnet die Seite neu, der Code bleibt stehen
    api(page, "POST", "/freezers", {"name": "Truhe Test"})
    expect(page.locator("#dyn")).to_contain_text("Truhe Test")
    expect(dialog.locator(".pair-code")).to_be_visible()

    # Der angezeigte Code koppelt wirklich ein zweites Gerät
    context = browser.new_context(**IPAD)
    second = context.new_page()
    second.goto(server.url)
    second.get_by_label("Kopplungscode").fill(code)
    second.get_by_label("Name dieses Geräts").fill("Handy")
    second.get_by_role("button", name="Koppeln").click()
    expect(second.locator("#topbar")).to_be_visible()
    context.close()

    dialog.get_by_role("button", name="Fertig").click()
    expect(dialog).to_be_hidden()
    menu(page, "Einstellungen")
    expect(page.locator("#devices")).to_contain_text("Handy")


def test_geraeteliste_bleibt_nach_aktualisierung(open_page):
    page = open_page("iPad")
    menu(page, "Einstellungen")
    expect(page.locator("#devices")).to_contain_text("(dieses Gerät)")
    api(page, "POST", "/freezers", {"name": "Truhe Test"})
    expect(page.locator("#dyn")).to_contain_text("Truhe Test")
    expect(page.locator("#devices")).to_contain_text("(dieses Gerät)")


def test_einlagern_und_live_anzeige(open_page):
    page, other = open_page("iPad"), open_page("Handy", viewport={"width": 390, "height": 844})
    freezer = api(page, "POST", "/freezers", {"name": "Truhe Test"})
    api(page, "POST", "/compartments", {"freezerId": freezer["id"], "number": 1})
    expect(page.locator("#dyn")).to_contain_text("Fach 1")

    page.locator("[data-add]:visible").first.click()
    form = page.locator("form[data-form='article']")
    form.get_by_label("Name").fill("Lasagne")
    form.get_by_role("button", name="In Fach einlagern").click()
    expect(page.locator("#dyn")).to_contain_text("Lasagne")
    expect(other.locator("#dyn")).to_contain_text("Lasagne")


def test_anzahl_nur_ab_zwei(open_page):
    page = open_page()
    freezer = api(page, "POST", "/freezers", {"name": "Küche"})
    compartment = api(page, "POST", "/compartments", {"freezerId": freezer["id"], "number": 1})
    for name, packs in (("Brokkoli", 1), ("Erbsen", 3), ("Spinat", 0)):
        api(page, "POST", "/articles", {"name": name, "packs": packs, "grams": 450, "compartmentId": compartment["id"],
                                        "categoryIds": [], "frozenOn": "2026-12-01"})
    pill = lambda name: page.locator(".pill", has_text=name)
    expect(pill("Erbsen").locator(".qty")).to_have_text("3×")
    expect(pill("Brokkoli")).to_be_visible()
    expect(pill("Brokkoli").locator(".qty")).to_have_count(0)
    expect(pill("Spinat")).to_contain_text("leer")
    expect(pill("Spinat").locator(".qty")).to_have_count(0)
    expect(page.locator(".pills")).not_to_contain_text("Pkg")
    if os.environ.get("SHOT"): page.screenshot(path=os.environ["SHOT"])


def test_angebrochen_markieren(open_page):
    page, other = open_page("iPad"), open_page("Handy", viewport={"width": 390, "height": 844})
    freezer = api(page, "POST", "/freezers", {"name": "Küche"})
    compartment = api(page, "POST", "/compartments", {"freezerId": freezer["id"], "number": 1})
    for name, packs in (("Brokkoli", 1), ("Erbsen", 2), ("Spinat", 0)):
        api(page, "POST", "/articles", {"name": name, "packs": packs, "compartmentId": compartment["id"],
                                        "categoryIds": [], "frozenOn": "2026-12-01"})
    pill = lambda p, name: p.locator(".pill", has_text=name)
    dialog = page.locator("#dlg")
    switch = dialog.get_by_role("switch", name="Angebrochen")

    pill(page, "Erbsen").click()
    expect(switch).to_have_attribute("aria-checked", "false")
    switch.click()
    expect(switch).to_have_attribute("aria-checked", "true")
    expect(switch).to_contain_text("1 von 2 Packungen ist offen")
    expect(dialog.locator("#history")).to_contain_text("Angebrochen")
    expect(pill(other, "Erbsen").locator(".open")).to_have_text("1 offen")
    if os.environ.get("SHOT"): page.screenshot(path=os.environ["SHOT"] + "-dialog.png")
    dialog.get_by_role("button", name="Fertig").click()

    pill(page, "Brokkoli").click()
    switch.click()
    dialog.get_by_role("button", name="Fertig").click()
    expect(pill(page, "Brokkoli").locator(".open")).to_have_text("offen")
    if os.environ.get("SHOT"): page.screenshot(path=os.environ["SHOT"] + "-bestand.png")
    page.get_by_role("button", name="Angebrochen 2").click()
    expect(page.locator(".pill")).to_have_count(2)

    # Eine Packung entnehmen hebt die Markierung auf
    pill(page, "Erbsen").click()
    dialog.locator("[data-adj$='|packs|-1']").click()
    expect(switch).to_have_attribute("aria-checked", "false")
    dialog.get_by_role("button", name="Fertig").click()
    expect(page.locator(".pill")).to_have_count(1)
    page.get_by_role("button", name="Alle").click()
    pill(page, "Spinat").click()
    expect(switch).to_be_disabled()


def test_suche_hebt_offene_und_aelteste_hervor(open_page):
    page = open_page()
    freezer = api(page, "POST", "/freezers", {"name": "Küche"})
    ids = {}
    for number, day in ((1, "2026-09-27"), (2, "2026-11-14"), (3, "2026-12-20")):
        compartment = api(page, "POST", "/compartments", {"freezerId": freezer["id"], "number": number})
        ids[number] = api(page, "POST", "/articles", {"name": "Erbsen", "packs": 2, "compartmentId": compartment["id"],
                                                      "categoryIds": [], "frozenOn": day})["id"]
    api(page, "PATCH", f"/articles/{ids[2]}", {"version": 1, "opened": True})
    tag = lambda n: page.locator(f".pill[data-article='{ids[n]}'] .mark-tag")
    expect(page.locator(".pill .open")).to_have_count(1)
    expect(page.locator(".mark-tag")).to_have_count(0)  # nur bei der Suche

    page.get_by_label("Artikel suchen").fill("erbs")
    expect(tag(1)).to_have_text("Älteste")
    expect(tag(2)).to_have_text("Offen")
    expect(tag(3)).to_have_count(0)
    if os.environ.get("SHOT"): page.screenshot(path=os.environ["SHOT"] + "-suche.png")
    api(page, "PATCH", f"/articles/{ids[1]}", {"version": 1, "opened": True})
    expect(tag(1)).to_have_text("Offen · Älteste")
    if os.environ.get("SHOT"): page.screenshot(path=os.environ["SHOT"] + "-suche2.png")


def test_falscher_code(open_page, browser, server):
    context = browser.new_context(**IPAD)
    page = context.new_page()
    page.goto(server.url)
    code = server.code()
    page.get_by_label("Kopplungscode").fill("000000" if code != "000000" else "111111")
    page.get_by_role("button", name="Koppeln").click()
    expect(page.locator("[data-error]")).to_have_text("Der Kopplungscode stimmt nicht.")
    context.close()
