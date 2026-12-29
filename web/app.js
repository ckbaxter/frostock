"use strict";

/* Frostock Weboberfläche: ein Dokument, kein Framework. Daten kommen aus dem Server (/sync), Änderungen gehen
   über die API. Der Ereignisstrom (/events) sorgt dafür, dass Änderungen anderer Geräte sofort erscheinen. */

const KEYS = { token: "frostock.token", device: "frostock.deviceId", density: "frostock.density", order: "frostock.freezerOrder" };
const VIEWS = {
  bestand: { label: "Bestand", icon: "❄" },
  kategorien: { label: "Kategorien", icon: "🏷" },
  mehr: { label: "Einstellungen", icon: "⚙" },
};
// Packungen und Portionen in Einzelschritten, das Gewicht wird von Hand eingegeben
const ADJUST_STEPS = {
  packs: [-1, 1],
  portions: [-1, 1],
};
const ALL = "all"; // Tab „Gesamt“ im Bestand: alle Gefrierschränke
const FIELD_LABEL = { packs: "Packungen", grams: "Gramm", portions: "Portionen" };

const state = {
  cursor: 0,
  epoch: null,
  settings: { soonDays: 30 },
  freezers: new Map(),
  compartments: new Map(),
  categories: new Map(),
  articles: new Map(),
  removed: new Map(), // gelöschte Artikel, nur für die Kategorie beim Anlegen
  health: null,
};
const ui = {
  view: "bestand",
  freezerId: null,
  q: "",
  status: "all",
  categories: new Set(),
  group: "freezer",
  detailId: null,
};
const session = { token: localStorage.getItem(KEYS.token), deviceId: localStorage.getItem(KEYS.device) };
let shellView = null;
let syncRunning = false;
let syncAgain = false;
let syncTimer = null;

/* ---------- Hilfen ---------- */

const $ = (sel, root = document) => root.querySelector(sel);
const esc = (value) => String(value ?? "").replace(/[&<>"']/g, (c) => (
  { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
const safeColor = (c) => (/^#[0-9a-f]{6}$/i.test(c || "") ? c : "#6B7280");
/* Schwarz oder Weiß, je nachdem was auf der Farbe besser lesbar ist (WCAG), wie auf dem Server. */
function textOn(hex) {
  const c = safeColor(hex);
  const lin = (i) => { const v = parseInt(c.slice(i, i + 2), 16) / 255; return v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4; };
  const lum = 0.2126 * lin(1) + 0.7152 * lin(3) + 0.0722 * lin(5);
  const ch = [1, 3, 5].map((i) => parseInt(c.slice(i, i + 2), 16));
  if (Math.max(...ch) - Math.min(...ch) <= 32 && lum <= 0.35) return "#FFFFFF"; /* Grau: immer weiße Schrift */
  if (1.05 / (lum + 0.05) >= 4.0) return "#FFFFFF"; /* Kräftige mittlere Farben (z. B. Gemüse-Grün): Weiß ab 4:1 */
  return (lum + 0.05) / 0.05 >= 1.05 / (lum + 0.05) ? "#000000" : "#FFFFFF";
}
const sortByName = (a, b) => a.name.localeCompare(b.name, "de");

function fmtDate(iso) {
  if (!iso) return "–";
  const [y, m, d] = iso.split("-");
  return `${d}.${m}.${y}`;
}

function todayIso() {
  const now = new Date();
  return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, "0")}-${String(now.getDate()).padStart(2, "0")}`;
}

function addMonths(iso, months) {
  const [y, m, d] = iso.split("-").map(Number);
  const index = m - 1 + months;
  const year = y + Math.floor(index / 12);
  const month = ((index % 12) + 12) % 12;
  const last = new Date(year, month + 1, 0).getDate();
  return `${year}-${String(month + 1).padStart(2, "0")}-${String(Math.min(d, last)).padStart(2, "0")}`;
}

function toast(message) {
  const el = $("#toast");
  el.textContent = message;
  el.hidden = false;
  clearTimeout(toast.timer);
  toast.timer = setTimeout(() => { el.hidden = true; }, 3800);
}

function compartmentName(id) {
  const c = state.compartments.get(id);
  if (!c) return "unbekannt";
  const f = state.freezers.get(c.freezerId);
  return `${f ? f.name + " · " : ""}Fach ${c.number}${c.label ? " (" + c.label + ")" : ""}`;
}

/* Reihenfolge der Gefrierschränke: pro Gerät frei einstellbar (Einstellungen), gespeichert nur in diesem Browser. Neue stehen hinten. */
function orderedFreezers() {
  let saved = [];
  try { saved = JSON.parse(localStorage.getItem(KEYS.order) || "[]"); } catch { saved = []; }
  const rank = (f) => { const i = saved.indexOf(f.id); return i < 0 ? Infinity : i; };
  return [...state.freezers.values()].sort((a, b) => rank(a) - rank(b) || a.sortOrder - b.sortOrder || sortByName(a, b));
}

function moveFreezer(id, delta) {
  const ids = orderedFreezers().map((f) => f.id);
  const i = ids.indexOf(id), j = i + delta;
  if (i < 0 || j < 0 || j >= ids.length) return;
  [ids[i], ids[j]] = [ids[j], ids[i]];
  localStorage.setItem(KEYS.order, JSON.stringify(ids));
  render();
}

function compartmentsOf(freezerId) {
  return [...state.compartments.values()].filter((c) => c.freezerId === freezerId).sort((a, b) => a.number - b.number);
}

function mainCategories() {
  return [...state.categories.values()].filter((c) => !c.parentId).sort((a, b) => a.sortOrder - b.sortOrder || sortByName(a, b));
}

function subCategories(parentId) {
  return [...state.categories.values()].filter((c) => c.parentId === parentId).sort((a, b) => a.sortOrder - b.sortOrder || sortByName(a, b));
}

/* ---------- API ---------- */

class ApiError extends Error {
  constructor(status, body) {
    super(body.message || "Die Anfrage ist fehlgeschlagen.");
    this.status = status;
    this.code = body.error;
    this.body = body;
  }
}

async function api(method, path, body) {
  const headers = { Accept: "application/json" };
  if (body !== undefined) headers["Content-Type"] = "application/json";
  if (session.token) headers.Authorization = `Bearer ${session.token}`;
  const res = await fetch(`/api/v1${path}`, {
    method,
    headers,
    body: body !== undefined ? JSON.stringify(body) : undefined,
  });
  if (res.status === 204) return null;
  const data = await res.json().catch(() => ({}));
  if (res.status === 401 && session.token) {
    forgetDevice();
    throw new ApiError(401, { message: "Die Anmeldung ist abgelaufen. Bitte neu koppeln." });
  }
  if (!res.ok) throw new ApiError(res.status, data);
  return data;
}

function forgetDevice() {
  session.token = null;
  session.deviceId = null;
  localStorage.removeItem(KEYS.token);
  localStorage.removeItem(KEYS.device);
  state.epoch = null;
  state.cursor = 0;
  shellView = null;
  renderSetup();
}

/* Schreibende Aktion: bei Konflikt aktuellen Stand holen und Hinweis zeigen. */
async function write(action, successMessage) {
  try {
    const result = await action();
    if (successMessage) toast(successMessage);
    await sync();
    return result;
  } catch (err) {
    if (err instanceof ApiError && err.status === 409 && err.code === "version_conflict") {
      toast("Der Eintrag wurde auf einem anderen Gerät geändert. Der aktuelle Stand ist jetzt angezeigt.");
      await sync();
    } else if (err instanceof ApiError && err.status !== 401) {
      toast(err.message);
    } else if (!(err instanceof ApiError)) {
      toast("Keine Verbindung zum Server.");
    }
    throw err;
  }
}

/* ---------- Einkaufsliste (eigene App, optional) ---------- */

const shopping = { taken: new Map(), queue: [], open: false };
const DIALOG_LOCK_MS = 800;

/* Nach der Einkaufsliste wird erst gefragt, wenn der Artikeldialog zu ist, damit beim Tippen nichts dazwischenspringt.
   Entnommen ist der Artikel da schon, unabhängig von der Antwort. Zurückgebuchte Packungen heben die Frage auf. */
function packsChanged(name, delta) {
  const entry = shopping.taken.get(name) || { name, packs: 0, deleted: false };
  entry.packs = Math.max(0, entry.packs - delta);
  if (entry.packs || entry.deleted) shopping.taken.set(name, entry); else shopping.taken.delete(name);
  flushShopping();
}

function articleDeleted(name) {
  shopping.taken.set(name, { packs: 0, ...shopping.taken.get(name), name, deleted: true });
  flushShopping();
}

function flushShopping() {
  if ($("#dlg").open) return;
  shopping.queue.push(...shopping.taken.values());
  shopping.taken.clear();
  showShoppingDialog();
}

/* Öffnet einen Dialog, dessen Knöpfe erst nach kurzer Zeit reagieren, damit kein laufendes Tippen antwortet. */
function showLocked(dlg, focus) {
  const buttons = [...dlg.querySelectorAll("button")];
  const block = (event) => event.preventDefault();
  buttons.forEach((b) => { b.disabled = true; });
  dlg.addEventListener("cancel", block);
  dlg.showModal();
  setTimeout(() => {
    buttons.forEach((b) => { b.disabled = false; });
    dlg.removeEventListener("cancel", block);
    (dlg.querySelector(focus) || buttons[0]).focus();
  }, DIALOG_LOCK_MS);
}

async function showShoppingDialog() {
  if (shopping.open || !shopping.queue.length) return;
  shopping.open = true;
  const entry = shopping.queue.shift();
  const { name } = entry;
  try {
    const { enabled, lists } = await api("GET", "/shopping-lists");
    if (enabled && lists.length) await chooseShoppingList(entry, lists);
  } catch (err) {
    if (err.status !== 401) toast(`„${name}“ steht nicht auf der Einkaufsliste. ${err instanceof ApiError ? err.message : "Keine Verbindung zum Server."}`);
  } finally {
    shopping.open = false;
    showShoppingDialog();
  }
}

/* Eigener Dialog, weil das Detailblatt des Artikels darunter offen bleiben kann */
async function chooseShoppingList({ name, packs, deleted }, lists) {
  const summary = deleted ? "gelöscht" : `${packs} ${packs === 1 ? "Packung" : "Packungen"} entnommen`;
  const last = localStorage.getItem("frostock.shoppingList");
  const dlg = document.createElement("dialog");
  dlg.className = "dlg";
  dlg.innerHTML = `
    <form method="dialog">
      <div class="dlg-head"><h3>Auf die Einkaufsliste?</h3></div>
      <div class="dlg-body"><p style="margin-top:0">„${esc(name)}“ · ${summary}</p>
        <div class="shop-lists">${lists.map((l) => `<button class="btn ${l.id === last ? "primary" : ""}" value="${esc(l.id)}">${esc(l.name)}</button>`).join("")}</div></div>
      <div class="dlg-foot"><button class="btn" value="">Auf keine</button></div>
    </form>`;
  document.body.append(dlg);
  showLocked(dlg, ".primary");
  await new Promise((resolve) => dlg.addEventListener("close", resolve, { once: true }));
  const list = lists.find((l) => l.id === dlg.returnValue);
  dlg.remove();
  if (!list) return;
  localStorage.setItem("frostock.shoppingList", list.id);
  const path = `/shopping-lists/${encodeURIComponent(list.id)}/items`;
  const answer = await api("POST", path, { name });
  if (!answer?.alreadyOpen) toast(`„${name}“ steht jetzt auf der Liste ${list.name}.`);
  else if (!answer.increasedQuantity) toast(`„${name}“ steht schon auf der Liste ${list.name} (${answer.quantity}).`);
  else if (await askIncrease(name, list, answer)) {
    try {
      await api("POST", path, { name, quantity: answer.increasedQuantity });
      toast(`„${name}“ steht jetzt mit ${answer.increasedQuantity} auf der Liste ${list.name}.`);
    } catch (err) {
      if (err.status !== 401) toast(`Die Menge von „${name}“ wurde nicht erhöht. ${err instanceof ApiError ? err.message : "Keine Verbindung zum Server."}`);
    }
  }
}

/* Der Artikel steht schon offen auf der Liste: Menge erhöhen oder so lassen? */
async function askIncrease(name, list, { quantity, increasedQuantity }) {
  const dlg = document.createElement("dialog");
  dlg.className = "dlg";
  dlg.innerHTML = `
    <form method="dialog">
      <div class="dlg-head"><h3>Menge erhöhen?</h3></div>
      <div class="dlg-body"><p style="margin:0">„${esc(name)}“ steht schon auf der Liste ${esc(list.name)}${quantity ? ` (${esc(quantity)})` : ""}.</p></div>
      <div class="dlg-foot"><button class="btn" value="">So lassen</button><button class="btn primary" value="yes">Auf ${esc(increasedQuantity)} erhöhen</button></div>
    </form>`;
  document.body.append(dlg);
  showLocked(dlg, "button");
  await new Promise((resolve) => dlg.addEventListener("close", resolve, { once: true }));
  dlg.remove();
  return dlg.returnValue === "yes";
}

/* ---------- Synchronisation ---------- */

function merge(map, items) {
  for (const item of items) {
    if (item.deletedAt) map.delete(item.id);
    else map.set(item.id, item);
  }
}

function clearState() {
  for (const key of ["freezers", "compartments", "categories", "articles", "removed"]) state[key].clear();
}

async function sync() {
  if (!session.token) return;
  if (syncRunning) { syncAgain = true; return; }
  syncRunning = true;
  try {
    let data = await api("GET", `/sync?since=${state.cursor}`);
    if (state.epoch && data.epoch !== state.epoch) {
      clearState();
      data = await api("GET", "/sync?since=0");
    }
    state.epoch = data.epoch;
    state.cursor = data.cursor;
    merge(state.freezers, data.freezers);
    merge(state.compartments, data.compartments);
    merge(state.categories, data.categories);
    merge(state.articles, data.articles);
    for (const a of data.articles) {
      if (a.deletedAt) state.removed.set(a.id, a); else state.removed.delete(a.id);
    }
    state.settings = data.settings || state.settings;
    if (ui.freezerId !== ALL && (!ui.freezerId || !state.freezers.has(ui.freezerId))) {
      ui.freezerId = ALL;
    }
    render();
    refreshDetail();
  } finally {
    syncRunning = false;
    if (syncAgain) { syncAgain = false; scheduleSync(); }
  }
}

function scheduleSync() {
  clearTimeout(syncTimer);
  syncTimer = setTimeout(() => sync().catch(() => {}), 120);
}

/* Ereignisstrom: fetch statt EventSource, weil EventSource keine Authorization-Header setzen kann. */
async function listenEvents() {
  let delay = 1000;
  while (session.token) {
    try {
      const res = await fetch("/api/v1/events", {
        headers: { Authorization: `Bearer ${session.token}`, Accept: "text/event-stream" },
      });
      if (res.status === 401) { forgetDevice(); return; }
      if (!res.ok || !res.body) throw new Error(String(res.status));
      delay = 1000;
      const reader = res.body.getReader();
      const decoder = new TextDecoder();
      let buffer = "";
      for (;;) {
        const { value, done } = await reader.read();
        if (done) break;
        buffer += decoder.decode(value, { stream: true });
        let index = buffer.indexOf("\n\n");
        while (index >= 0) {
          const chunk = buffer.slice(0, index);
          buffer = buffer.slice(index + 2);
          if (chunk.includes("event: changed")) scheduleSync();
          index = buffer.indexOf("\n\n");
        }
      }
    } catch (err) {
      // Verbindung weg: unten neu aufbauen
    }
    await new Promise((resolve) => setTimeout(resolve, delay));
    delay = Math.min(delay * 2, 30000);
  }
}

/* ---------- Anzeige: Gerüst ---------- */

function renderSetup() {
  $("#app").className = "app";
  $("#app").innerHTML = `
    <div class="setup" style="grid-column:1/-1">
      <form class="card" data-form="pair">
        <img class="icon" src="/icons/icon.svg" alt="">
        <h1>Frostock koppeln</h1>
        <p class="muted">Den Kopplungscode zeigt ein schon gekoppeltes Gerät unter Einstellungen, „Weiteres Gerät koppeln“. Beim ersten
          Gerät steht er im Log des Servers, oder du erzeugst ihn dort mit <code>make new-code</code>. Er gilt 5 Minuten.</p>
        <label class="field"><span>Kopplungscode</span>
          <input type="text" name="code" inputmode="numeric" autocomplete="one-time-code" pattern="[0-9]{6}" maxlength="6" required></label>
        <label class="field"><span>Name dieses Geräts</span>
          <input type="text" name="name" value="${esc(defaultDeviceName())}" maxlength="40" required></label>
        <p class="err" data-error hidden></p>
        <button class="btn primary" type="submit" style="width:100%">Koppeln</button>
      </form>
    </div>`;
}

function defaultDeviceName() {
  return /iPad/.test(navigator.userAgent) ? "iPad" : "Browser";
}

function render() {
  if (!session.token) return renderSetup();
  if (shellView !== ui.view) buildShell();
  renderSidebar();
  renderBottomNav();
  renderTopbar();
  $("#dyn").innerHTML = viewHtml();
  if (ui.view === "mehr") loadDevices();
  // Höhe der oberen Leiste merken, damit die Gefrierschrank-Köpfe direkt darunter kleben bleiben
  document.documentElement.style.setProperty("--topbar-h", `${$("#topbar").offsetHeight}px`);
  document.body.classList.toggle("dicht", localStorage.getItem(KEYS.density) !== "gross");
  document.body.classList.toggle("gross", localStorage.getItem(KEYS.density) === "gross");
}

function buildShell() {
  shellView = ui.view;
  $("#app").className = "app";
  $("#app").innerHTML = `
    <aside class="sidebar" id="sidebar"></aside>
    <header class="topbar" id="topbar"></header>
    <section class="main" id="dyn"></section>
    <nav class="bottomnav" id="bottomnav" aria-label="Hauptmenü"></nav>`;
}

function renderSidebar() {
  const counts = counter();
  const freezerButtons = orderedFreezers()
    .map((f) => `<button data-freezer="${f.id}" ${ui.view === "bestand" && ui.freezerId === f.id ? 'aria-current="page"' : ""}>
      <span>${esc(f.name)}</span><span class="count">${counts.byFreezer.get(f.id) || 0}</span></button>`).join("");
  const total = [...counts.byFreezer.values()].reduce((sum, n) => sum + n, 0);
  const allButton = state.freezers.size ? `<button data-freezer="${ALL}" ${ui.view === "bestand" && ui.freezerId === ALL ? 'aria-current="page"' : ""}>
      <span>Gesamt</span><span class="count">${total}</span></button>` : "";
  $("#sidebar").innerHTML = `
    <div class="brand">❄ Frostock</div>
    <div class="label">Gefrierschränke</div>
    ${allButton}${freezerButtons || '<span class="muted" style="color:#cbd5e1;padding:8px">Noch keiner angelegt</span>'}
    <div class="label">Übersicht</div>
    ${["bestand", "kategorien", "mehr"].map((v) => `
      <button data-nav="${v}" ${ui.view === v ? 'aria-current="page"' : ""}>
        <span>${VIEWS[v].label}</span>
      </button>`).join("")}`;
}

function renderBottomNav() {
  $("#bottomnav").innerHTML = ["bestand", "kategorien", "mehr"].map((v) => `
    <button data-nav="${v}" ${ui.view === v ? 'aria-current="page"' : ""}>
      <span class="ico">${VIEWS[v].icon}</span><span>${VIEWS[v].label}</span>
    </button>`).join("");
}

function renderTopbar() {
  const bar = $("#topbar");
  const searchable = ui.view === "bestand";
  if (bar.dataset.view === ui.view && (!searchable || bar.querySelector("#q"))) return;
  bar.dataset.view = ui.view;
  bar.innerHTML = searchable
    ? `<h1>${VIEWS[ui.view].label}</h1><input id="q" type="search" placeholder="Suchen" class="grow" style="max-width:320px" value="${esc(ui.q)}" aria-label="Artikel suchen">`
    : `<h1>${VIEWS[ui.view].label}</h1>`;
}

/* ---------- Anzeige: Ansichten ---------- */

function viewHtml() {
  if (ui.view === "bestand") return viewBestand();
  if (ui.view === "kategorien") return viewKategorien();
  return viewMehr();
}

/* Zählt für die Schnellfilter; die Suche und die Kategorie wirken auf alle Zahlen gleich. */
function counter() {
  const byFreezer = new Map();
  const bySoon = { all: 0, soon: 0, expired: 0, opened: 0 };
  for (const a of matchingArticles({ ignoreStatus: true, ignoreFreezer: true })) {
    const comp = state.compartments.get(a.compartmentId);
    if (comp) byFreezer.set(comp.freezerId, (byFreezer.get(comp.freezerId) || 0) + 1);
  }
  for (const a of matchingArticles({ ignoreStatus: true })) {
    bySoon.all += 1;
    if (a.status === "soon") bySoon.soon += 1;
    if (a.status === "expired") bySoon.expired += 1;
    if (a.opened) bySoon.opened += 1;
  }
  return { byFreezer, bySoon };
}

function matchingArticles({ ignoreStatus = false, ignoreFreezer = false } = {}) {
  const q = ui.q.trim().toLowerCase();
  return [...state.articles.values()].filter((a) => {
    if (!ignoreFreezer && ui.freezerId && ui.freezerId !== ALL) {
      const comp = state.compartments.get(a.compartmentId);
      if (!comp || comp.freezerId !== ui.freezerId) return false;
    }
    if (q && !(a.name.toLowerCase().includes(q) || (a.note || "").toLowerCase().includes(q))) return false;
    if (!ignoreStatus && ui.status === "soon" && a.status !== "soon") return false;
    if (!ignoreStatus && ui.status === "expired" && a.status !== "expired") return false;
    if (!ignoreStatus && ui.status === "opened" && !a.opened) return false;
    if (ui.categories.size) {
      const hit = a.categoryIds.some((id) => {
        if (ui.categories.has(id)) return true;
        const cat = state.categories.get(id);
        return cat && cat.parentId && ui.categories.has(cat.parentId);
      });
      if (!hit) return false;
    }
    return true;
  });
}

/* Suche: Artikel gleichen Namens in mindestens zwei Fächern. Liefert je Name die IDs der ältesten Exemplare.
   Leere Artikel zählen nicht mit, und sind alle gleich alt, wird keiner markiert. Braucht den ganzen Bestand,
   nicht nur die angezeigten Artikel. Gleiche Regeln wie oldestCopyIds() in der Android-App. */
function oldestCopyIds(list) {
  const byName = new Map();
  for (const a of list) {
    if (a.packs === 0) continue;
    const key = a.name.trim().toLowerCase();
    if (!byName.has(key)) byName.set(key, []);
    byName.get(key).push(a);
  }
  const ids = new Set();
  for (const group of byName.values()) {
    if (new Set(group.map((a) => a.compartmentId)).size < 2) continue;
    const oldest = group.map((a) => a.frozenOn).sort()[0];
    if (group.every((a) => a.frozenOn === oldest)) continue;
    for (const a of group) if (a.frozenOn === oldest) ids.add(a.id);
  }
  return ids;
}

/* Zeile je Treffer bei der Suche, z. B. „seit 27.09. · 87 Tage“. Leer, wenn das Datum unlesbar ist oder in der Zukunft liegt. */
function copyAgeLine(iso) {
  const days = Math.round((Date.parse(`${todayIso()}T00:00:00Z`) - Date.parse(`${iso}T00:00:00Z`)) / 86400000);
  if (!Number.isFinite(days) || days < 0) return "";
  if (days === 0) return "seit heute";
  const [, m, d] = iso.split("-");
  return `seit ${d}.${m}. · ${days} ${days === 1 ? "Tag" : "Tage"}`;
}

/* IDs der ältesten Exemplare für die aktuelle Suche; wird in viewBestand gesetzt, bevor die Pillen entstehen. */
let oldestIds = new Set();

/* Bestand: Tab „Gesamt“ zeigt alle Gefrierschränke (nach Gefrierschrank oder Kategorie gruppiert), die anderen Tabs je einen. */
function viewBestand() {
  if (!state.freezers.size) {
    return `<div class="empty-state">Noch kein Gefrierschrank angelegt.<br><br>
      <button class="btn primary" data-nav="mehr">Zu Einstellungen → Gefrierschränke</button></div>`;
  }
  const counts = counter();
  const selectedCats = [...ui.categories];
  const filterActive = Boolean(ui.q.trim()) || ui.status !== "all" || selectedCats.length > 0;
  const all = ui.freezerId === ALL;
  const freezers = orderedFreezers();
  const tabs = [`<button class="tab" role="tab" aria-selected="${all}" data-freezer="${ALL}">Gesamt</button>`]
    .concat(freezers.map((f) => `
    <button class="tab" role="tab" aria-selected="${ui.freezerId === f.id}" data-freezer="${f.id}">${esc(f.name)}</button>`)).join("");
  const chip = (key, label, n, cls = "") => `
    <button class="chip ${cls}" aria-pressed="${ui.status === key}" data-status="${key}">${label}<span class="n">${n}</span></button>`;
  const articles = matchingArticles();
  oldestIds = ui.q.trim() ? oldestCopyIds([...state.articles.values()]) : new Set();
  const plus = (c) => `<button class="btn small plus" data-new-in="${c.id}" aria-label="Artikel in Fach ${c.number} hinzufügen">+</button>`;
  const compBlock = (c, items, title = `Fach ${c.number}`) => `
      <div class="comp">
        <div class="comp-head"><b>${title}</b>${c.label ? `<span class="muted">${esc(c.label)}</span>` : ""}
          <span class="count">${items.length}</span>${plus(c)}</div>
        <div class="comp-body">
          ${items.length ? `<div class="pills">${items.map((a) => pill(a)).join("")}</div>`
            : `<div class="muted" style="padding:6px 2px">${filterActive ? "" : "leer"}</div>`}
        </div>
      </div>`;
  const byDate = (a, b) => a.bestBefore.localeCompare(b.bestBefore);
  let blocks = "";
  let groupChips = "";
  if (all) {
    const group = (key, label) => `<button class="chip" aria-pressed="${ui.group === key}" data-group="${key}">${label}</button>`;
    groupChips = `<div class="chips">${group("freezer", "Nach Gefrierschrank")}${group("category", "Nach Kategorie")}</div>`;
    if (ui.group === "category") {
      const placed = new Set();
      const catBlock = (title, items) => `
        <div class="comp">
          <div class="comp-head"><b>${title}</b><span class="count">${items.length}</span></div>
          <div class="comp-body"><div class="pills">${items.map((a) => pill(a, true)).join("")}</div></div>
        </div>`;
      for (const m of mainCategories()) {
        const items = articles.filter((a) => a.categoryIds.some((id) => id === m.id || state.categories.get(id)?.parentId === m.id))
          .sort(sortByName);
        items.forEach((a) => placed.add(a.id));
        if (items.length) blocks += catBlock(`<span class="dot" style="background:${safeColor(m.color)}"></span>${esc(m.name)}`, items);
      }
      const rest = articles.filter((a) => !placed.has(a.id)).sort(sortByName);
      if (rest.length) blocks += catBlock("Ohne Kategorie", rest);
    } else {
      freezers.forEach((f, i) => {
        const own = compartmentsOf(f.id);
        const shown = own.filter((c) => !filterActive || articles.some((a) => a.compartmentId === c.id));
        if (!shown.length) return;
        const total = articles.filter((a) => own.some((c) => c.id === a.compartmentId)).length;
        blocks += `<section class="fz" aria-label="${esc(f.name)}">
          <h2 class="fz-head"><span class="nm">❄ ${esc(f.name)}</span><span class="sub">${total} Artikel</span>
            ${freezers.length > 1 ? `<span class="pos">${i + 1} / ${freezers.length}</span>` : ""}</h2>
          ${shown.map((c) => compBlock(c, articles.filter((a) => a.compartmentId === c.id).sort(byDate))).join("")}
        </section>`;
      });
    }
  } else {
    blocks = compartmentsOf(ui.freezerId).filter((c) => !filterActive || articles.some((a) => a.compartmentId === c.id))
      .map((c) => compBlock(c, articles.filter((a) => a.compartmentId === c.id).sort(byDate))).join("");
  }
  return `
    <div class="tabs" role="tablist" aria-label="Gefrierschränke">${tabs}</div>
    <div class="chips" style="margin-top:10px">
      ${chip("all", "Alle", counts.bySoon.all)}
      ${chip("soon", "Bald fällig", counts.bySoon.soon, "soon")}
      ${chip("expired", "Abgelaufen", counts.bySoon.expired, "expired")}
      ${chip("opened", "Angebrochen", counts.bySoon.opened, "opened")}
      <button class="chip" data-catpick>Kategorie ▾${selectedCats.length ? ` (${selectedCats.length})` : ""}</button>
    </div>
    ${groupChips}
    <div class="legend" aria-hidden="true">${mainCategories().map((c) => `<span style="--c:${safeColor(c.color)}">${esc(c.name)}</span>`).join("")}</div>
    ${blocks || `<div class="empty-state">${filterActive ? "Keine Artikel für diesen Filter." : "Noch keine Fächer."}</div>`}
    <button class="btn primary fab" data-add>+ Artikel</button>`;
}

function placeOf(a) {
  const comp = state.compartments.get(a.compartmentId);
  const freezer = comp && state.freezers.get(comp.freezerId);
  return comp ? `${freezer ? freezer.name : "?"} · Fach ${comp.number}` : "";
}

/* Aufgerissene Tüte, das Zeichen für „angebrochen“. */
const OPEN_ICON = `<svg aria-hidden="true" viewBox="0 0 24 24"><path d="M5 4l3.5 4L12 4l3.5 4L19 4v17H5z"/></svg>`;

function pill(a, withPlace = false) {
  const empty = a.packs === 0;
  const st = empty ? "leer" : a.status === "expired" ? "abgel." : a.status === "soon" ? `${a.daysLeft} T` : "OK";
  // Anzahl nur ab 2 Packungen, dafür gut sichtbar neben dem Namen. Leere Artikel erkennt man am Status „leer“.
  const count = a.packs > 1 ? ` <span class="qty" title="${a.packs} Packungen">${a.packs}×</span>` : "";
  const meta = [a.grams ? `${a.grams} g` : null, a.portions ? `${a.portions} Port.` : null]
    .filter(Boolean).join(" · ");
  const opened = a.opened && !empty ? `<span class="open">${OPEN_ICON}${a.packs > 1 ? "1 offen" : "offen"}</span>` : "";
  const searching = Boolean(ui.q.trim());
  const oldest = oldestIds.has(a.id);
  // Bei der Suche hervorheben, was zuerst verbraucht werden soll: Angebrochenes (blau) und das älteste Exemplar
  const openHit = searching && Boolean(opened);
  const mark = [openHit ? "Offen" : "", oldest ? "Älteste" : ""].filter(Boolean).join(" · ");
  const age = searching ? copyAgeLine(a.frozenOn) : "";
  const cls = ["pill", empty ? "empty" : "", a.status === "expired" ? "expired" : "", mark ? "marked" : "", openHit ? "open-hit" : "", oldest ? "oldest" : ""].join(" ").trim();
  const color = safeColor(a.color);
  const text = /^#[0-9a-f]{6}$/i.test(a.textColor || "") ? a.textColor : "#FFFFFF";
  return `<button class="${cls}" style="--c:${color};--t:${empty ? "#64748B" : text}" data-article="${a.id}">
    <span class="nm">${esc(a.name)}${count}</span>${meta ? `<span class="meta">${esc(meta)}</span>` : ""}${age ? `<span class="meta age">${esc(age)}</span>` : ""}${withPlace ? `<span class="meta">${esc(placeOf(a))}</span>` : ""}<span class="tags"><span class="st">${st}</span>${opened}</span>${mark ? `<span class="mark-tag">${mark}</span>` : ""}</button>`;
}

function viewKategorien() {
  const mains = mainCategories();
  const blocks = mains.map((m) => `
    <div class="list" style="margin-bottom:12px">
      <div class="item">
        <span style="width:22px;height:22px;border-radius:6px;background:${safeColor(m.color)}"></span>
        <div class="grow"><b>${esc(m.name)}</b></div>
        <button class="btn small" data-cat-edit="${m.id}">Ändern</button>
        <button class="btn small" data-cat-add="${m.id}">+ Unter</button>
      </div>
      ${subCategories(m.id).map((s) => `
        <div class="item" style="padding-left:44px">
          <span style="width:16px;height:16px;border-radius:5px;background:${safeColor(s.color)}"></span>
          <div class="grow">${esc(s.name)}</div>
          <button class="btn small" data-cat-edit="${s.id}">Ändern</button>
        </div>`).join("")}
    </div>`).join("");
  return `
    <div class="row" style="margin-bottom:12px"><span class="muted grow">Jede Kategorie hat eine eigene Farbe. Unterkategorien gehören zu einer Hauptkategorie.</span>
      <button class="btn primary" data-cat-add="">+ Kategorie</button></div>
    ${blocks || '<div class="empty-state">Noch keine Kategorien.</div>'}`;
}

function viewMehr() {
  const freezers = orderedFreezers();
  const density = localStorage.getItem(KEYS.density) === "gross" ? "gross" : "dicht";
  const freezerBlocks = freezers.map((f, i) => `
    <div class="card">
      <div class="row"><b class="grow">${esc(f.name)}</b>
        <button class="btn small" data-freezer-move="${f.id}|-1" ${i === 0 ? "disabled" : ""} aria-label="${esc(f.name)} nach oben">▲</button>
        <button class="btn small" data-freezer-move="${f.id}|1" ${i === freezers.length - 1 ? "disabled" : ""} aria-label="${esc(f.name)} nach unten">▼</button>
        <button class="btn small" data-freezer-rename="${f.id}">Umbenennen</button>
        <button class="btn small danger" data-freezer-del="${f.id}">Löschen</button></div>
      <div class="row" style="margin-top:8px">
        ${compartmentsOf(f.id).map((c) => `<span class="chip" style="cursor:default">Fach ${c.number}${c.label ? " · " + esc(c.label) : ""}
          <button class="btn small danger" style="min-height:24px;padding:0 6px;margin-left:4px" data-comp-del="${c.id}" aria-label="Fach ${c.number} löschen">×</button></span>`).join("")}
        <button class="btn small" data-comp-add="${f.id}">+ Fach</button>
      </div>
    </div>`).join("");
  return `
    <div class="card">
      <h2>Ansicht</h2>
      <div class="row">
        <button class="chip" aria-pressed="${density === "dicht"}" data-density="dicht">Dicht</button>
        <button class="chip" aria-pressed="${density === "gross"}" data-density="gross">Großzügig</button>
      </div>
      <p class="hint">Dicht zeigt mehr Artikel pro Bildschirm, großzügig größere Pillen.</p>
    </div>
    <form class="card" data-form="soon">
      <h2>Bald fällig</h2>
      <label class="field"><span>Warnung ab Tagen vor dem Haltbarkeitsende</span>
        <input type="number" name="soonDays" min="1" max="365" value="${state.settings.soonDays}" required></label>
      <button class="btn primary" type="submit">Speichern</button>
    </form>
    <div class="card">
      <h2>Gefrierschränke und Fächer</h2>
      ${freezerBlocks || '<p class="muted">Noch keiner angelegt.</p>'}
      <form data-form="freezer-add" class="row" style="margin-top:10px">
        <input type="text" name="name" placeholder="Neuer Gefrierschrank, z. B. Truhe Keller" maxlength="40" required class="grow">
        <button class="btn primary" type="submit">Anlegen</button>
      </form>
    </div>
    <div class="card">
      <h2>Daten</h2>
      <div class="row">
        <button class="btn" data-export>Exportieren (JSON)</button>
        <label class="btn" style="display:inline-flex;align-items:center">Importieren…
          <input type="file" accept="application/json,.json" data-import hidden></label>
      </div>
      <p class="hint">Der Import ersetzt den gesamten Bestand. Vorher legt der Server automatisch eine Sicherung an.</p>
    </div>
    <div class="card">
      <h2>Geräte</h2>
      <button class="btn" data-pair-code>Weiteres Gerät koppeln</button>
      <div id="devices" style="margin-top:10px">${devicesHtml()}</div>
    </div>
    <div class="card">
      <h2>Über</h2>
      <p class="muted">Frostock ${esc(state.health?.version || "")} · Server verbunden</p>
      <button class="btn danger" data-logout>Dieses Gerät abmelden</button>
    </div>`;
}

/* ---------- Dialoge ---------- */

function openDialog(title, body, foot = "") {
  const dlg = $("#dlg");
  // Jeder neue Dialog ist zunächst kein Artikel-Dialog. Sonst überschreibt refreshDetail() nach einem Sync
  // z. B. den Kategorie-Filter mit dem zuletzt geöffneten Artikel.
  delete dlg.dataset.detail;
  ui.detailId = null;
  dlg.innerHTML = `
    <div class="dlg-head"><h3>${esc(title)}</h3><button class="btn small" data-close aria-label="Schließen">✕</button></div>
    <div class="dlg-body">${body}</div>
    ${foot ? `<div class="dlg-foot">${foot}</div>` : ""}`;
  if (!dlg.open) dlg.showModal();
  return dlg;
}

function closeDialog() {
  const dlg = $("#dlg");
  if (dlg.open) dlg.close();
  delete dlg.dataset.detail;
  ui.detailId = null;
}

/* Der Dialog kann auch ohne closeDialog() zugehen (Esc, Zurück-Geste am Tablet). Dann den Artikelbezug ebenfalls lösen.
   Das close-Ereignis kommt asynchron: Wurde der Dialog inzwischen neu geöffnet, bleibt dessen Zustand unberührt. */
window.addEventListener("resize", () => {
  const bar = $("#topbar");
  if (bar) document.documentElement.style.setProperty("--topbar-h", `${bar.offsetHeight}px`);
});

document.addEventListener("DOMContentLoaded", () => {
  $("#dlg").addEventListener("close", () => {
    const dlg = $("#dlg");
    if (dlg.open) return;
    delete dlg.dataset.detail;
    ui.detailId = null;
    flushShopping();
  });
});

function stepper(articleId, article, field) {
  const steps = ADJUST_STEPS[field];
  const value = article[field] ?? 0;
  return `
    <div class="stepper" style="margin-bottom:10px">
      <span class="name">${FIELD_LABEL[field]}</span>
      ${steps.filter((s) => s < 0).map((s) => `<button data-adj="${articleId}|${field}|${s}">${s}</button>`).join("")}
      <input class="val" type="number" min="0" max="9999" inputmode="numeric" enterkeyhint="done"
        data-setval="${articleId}|${field}" value="${value}" aria-label="${FIELD_LABEL[field]}">
      ${steps.filter((s) => s > 0).map((s) => `<button data-adj="${articleId}|${field}|${s}">+${s}</button>`).join("")}
    </div>`;
}

/* ---------- Kategorie beim Anlegen ---------- */

/* Dieselben Regeln wie in der Android-App (domain/CategorySuggestion.kt), dieselbe Liste und dieselben Testfälle
   (tests/category_cases.json). */
let keywords = [];
let keywordsRequest = null;
function loadKeywords() {
  keywordsRequest ??= fetch("/category-keywords.json")
    .then((response) => (response.ok ? response.json() : Promise.reject(new Error("Stichwortliste fehlt"))))
    .then((list) => { keywords = list; })
    .catch(() => { keywordsRequest = null; }); // beim nächsten Formular noch einmal
  return keywordsRequest;
}

const normName = (name) => name.normalize("NFC").toLowerCase().replaceAll("ß", "ss").trim().replace(/\s+/g, " ");

/* Bester Treffer für ein einzelnes Wort: erst ganze Wörter und Wortenden (Hähnchencurry ist ein Curry), dann
   Wortanfänge (Lachsfilet), zuletzt allgemeine Begriffe wie „Schnitzel“. Innerhalb davon das längste Stichwort. */
function matchWord(word) {
  const longest = (key, hit) => {
    let best = null;
    for (const entry of keywords) {
      for (const k of entry[key]) if (hit(k) && k.length > (best?.length ?? 0)) best = { category: entry.category, length: k.length };
    }
    return best;
  };
  const strong = longest("words", (k) => word.endsWith(k)) ?? longest("words", (k) => k.length >= 4 && word.startsWith(k));
  if (strong) return { category: strong.category, weak: false };
  const weak = longest("weak", (k) => word.endsWith(k) || (k.length >= 4 && word.startsWith(k)));
  return weak && { category: weak.category, weak: true };
}

/* Name der Kategorie laut Stichwortliste oder null. Was hinter „mit“ oder „in“ steht, zählt nur, wenn davor nichts passt. */
function keywordCategory(name) {
  const words = normName(name).split(/[^\p{L}]+/u).filter(Boolean);
  const cut = words.findIndex((w, i) => i > 0 && (w === "mit" || w === "in"));
  const parts = cut < 0 ? [words] : [words.slice(0, cut), words.slice(cut + 1)];
  for (const part of parts) {
    const hits = part.map(matchWord).filter((h) => h?.category);
    const hit = hits.find((h) => h.category === "Einzelne Gerichte") ?? hits.find((h) => !h.weak) ?? hits[0];
    if (hit) return hit.category;
  }
  return null;
}

/* Vorauswahl für einen neuen Artikel. suggested: aus der Stichwortliste geraten, nicht von einem gleichnamigen Artikel. */
function presetCategories(name) {
  const key = normName(name);
  if (!key) return { ids: [], suggested: false };
  const usable = (a) => a.categoryIds.filter((id) => state.categories.has(id));
  const known = (map) => [...map.values()].filter((a) => normName(a.name) === key && usable(a).length)
    .sort((a, b) => (a.updatedAt < b.updatedAt ? 1 : a.updatedAt > b.updatedAt ? -1 : b.seq - a.seq))[0];
  const same = known(state.articles) ?? known(state.removed);
  if (same) return { ids: usable(same), suggested: false };
  const wanted = keywordCategory(name);
  const cat = wanted && [...state.categories.values()].find((c) => normName(c.name) === normName(wanted));
  return { ids: cat ? [cat.id] : [], suggested: Boolean(cat) };
}

/* Wählt beim Tippen des Namens die Kategorie aus, bis der Nutzer selbst eine antippt. */
function followName(form) {
  const box = form.querySelector("[data-cat-chips]");
  const tag = form.querySelector("[data-suggested]");
  const input = form.querySelector("[name=name]");
  const chips = [...box.querySelectorAll("[data-cat-toggle]")];
  let own = false;
  const update = () => {
    if (own) return;
    const { ids, suggested } = presetCategories(input.value);
    const chosen = (chip) => ids.includes(chip.dataset.catToggle);
    chips.forEach((chip) => chip.setAttribute("aria-pressed", String(chosen(chip))));
    box.append(...chips.filter(chosen), ...chips.filter((chip) => !chosen(chip)));
    tag.hidden = !suggested;
  };
  input.addEventListener("input", update);
  box.addEventListener("click", (event) => {
    if (!event.target.closest("[data-cat-toggle]")) return;
    own = true;
    tag.hidden = true;
  });
  loadKeywords().then(update);
}

/* Anlegen: Packungen und Portionen mit Stepper und direkt eingebbarer Zahl, Gramm von Hand. */
function newArticleForm() {
  const today = todayIso();
  const counter = (field, value, label) => `
    <div class="stepper" style="margin-bottom:10px">
      <span class="name">${label}</span>
      ${ADJUST_STEPS[field].filter((s) => s < 0).map((s) => `<button type="button" data-newadj="${field}|${s}">${s}</button>`).join("")}
      <input class="val" type="number" name="${field}" min="${field === "packs" ? 1 : 0}" max="9999" inputmode="numeric"
        enterkeyhint="done" value="${value ?? ""}" placeholder="0" aria-label="${label}">
      ${ADJUST_STEPS[field].filter((s) => s > 0).map((s) => `<button type="button" data-newadj="${field}|${s}">+${s}</button>`).join("")}
    </div>`;
  return `
    ${counter("packs", 1, "Packungen")}
    ${counter("portions", null, "Portionen")}
    <label class="field"><span>Gramm gesamt (optional)</span><input type="number" name="grams" min="0" max="100000" inputmode="numeric"></label>`;
}

function articleForm(article, presetCompartmentId = null) {
  const isNew = !article;
  const a = article || { name: "", note: "", categoryIds: [], compartmentId: null, frozenOn: todayIso(), packs: 1, grams: null, portions: null };
  const bestBefore = article ? article.bestBefore : addMonths(a.frozenOn, 6);
  const defaultComp = presetCompartmentId || (ui.freezerId ? compartmentsOf(ui.freezerId)[0]?.id : null);
  const compOptions = orderedFreezers().map((f) => `
    <optgroup label="${esc(f.name)}">${compartmentsOf(f.id).map((c) => `
      <option value="${c.id}" ${c.id === (a.compartmentId || defaultComp) ? "selected" : ""}>Fach ${c.number}${c.label ? " · " + esc(c.label) : ""}</option>`).join("")}
    </optgroup>`).join("");
  const catChips = mainCategories().flatMap((m) => [m, ...subCategories(m.id)]).map((c) => `
    <button type="button" class="chip cat" aria-pressed="${a.categoryIds.includes(c.id)}" data-cat-toggle="${c.id}"
      style="--c:${safeColor(c.color)};--t:${textOn(c.color)};${c.parentId ? "" : "font-weight:600"}">${esc(c.name)}</button>`).join("") || '<p class="muted">Noch keine Kategorien. Lege sie unter Kategorien an.</p>';
  const amounts = isNew ? newArticleForm() : `
    <div class="row" style="gap:12px;align-items:flex-start">
      <label class="field grow"><span>Packungen</span><input type="number" name="packs" min="0" max="9999" inputmode="numeric" value="${a.packs}" required></label>
      <label class="field grow"><span>Portionen (optional)</span><input type="number" name="portions" min="0" max="9999" inputmode="numeric" value="${a.portions ?? ""}"></label>
      <label class="field grow"><span>Gramm gesamt (optional)</span><input type="number" name="grams" min="0" max="100000" inputmode="numeric" value="${a.grams ?? ""}"></label>
    </div>`;
  return `
    <form data-form="article" data-id="${article ? article.id : ""}">
      <label class="field"><span>Name</span><input type="text" name="name" value="${esc(a.name)}" maxlength="80" required></label>
      <div class="field">
        <div class="cat-head"><span>Kategorien</span><span class="suggested" data-suggested hidden>Vorschlag</span></div>
        <div class="chips" data-cat-chips>${catChips}</div>
      </div>
      ${amounts}
      <div class="row" style="gap:12px;align-items:flex-start">
        <label class="field grow"><span>Eingefroren am</span><input type="date" name="frozenOn" value="${a.frozenOn}" required></label>
        <label class="field grow"><span>Haltbar bis</span><input type="date" name="bestBefore" value="${bestBefore}" required>
          <div class="hint">Standard: 6 Monate ab Einfrieren, änderbar</div></label>
      </div>
      <label class="field"><span>Fach</span><select name="compartmentId" required>${compOptions}</select></label>
      <label class="field"><span>Notiz</span><textarea name="note" rows="2" maxlength="500">${esc(a.note || "")}</textarea></label>
      <p class="err" data-error hidden></p>
      <div class="form-actions">
        <button type="button" class="btn" data-close>Abbrechen</button>
        <button type="submit" class="btn primary">${isNew ? "In Fach einlagern" : "Speichern"}</button>
      </div>
    </form>`;
}

function openArticleForm(article = null, presetCompartmentId = null) {
  const dlg = openDialog(article ? "Artikel ändern" : "Artikel anlegen", articleForm(article, presetCompartmentId));
  const form = $("form[data-form='article']", dlg);
  if (!article) {
    followName(form);
    form.addEventListener("click", (event) => {
      const button = event.target.closest("[data-newadj]");
      if (!button) return;
      const [field, delta] = button.dataset.newadj.split("|");
      const input = form.querySelector(`input[name="${field}"]`);
      const min = field === "packs" ? 1 : 0;
      const next = Math.max(min, Number(input.value || 0) + Number(delta));
      input.value = next === 0 && field !== "packs" ? "" : String(next);
    });
  }
  const frozen = form.querySelector("[name=frozenOn]");
  const best = form.querySelector("[name=bestBefore]");
  // Standard-Haltbarkeit folgt dem Einfrierdatum, solange der Nutzer sie nicht selbst geändert hat
  best.dataset.touched = article ? "1" : "";
  frozen.addEventListener("change", () => {
    if (!best.dataset.touched) best.value = addMonths(frozen.value, 6);
  });
  best.addEventListener("change", () => { best.dataset.touched = "1"; });
}

function openSwitch(a) {
  const hint = a.packs === 0 ? "Keine Packung mehr da" : !a.opened ? "Alles noch verschlossen"
    : a.packs > 1 ? `1 von ${a.packs} Packungen ist offen` : "Die Packung ist offen";
  return `
    <button type="button" class="switch-row" role="switch" aria-checked="${Boolean(a.opened)}" data-opened="${a.id}" ${a.packs === 0 ? "disabled" : ""}>
      ${OPEN_ICON}<span class="grow"><b>Angebrochen</b><span class="muted">${hint}</span></span><span class="track"></span>
    </button>`;
}

function articleDetailHtml(a) {
  const comp = compartmentName(a.compartmentId);
  const status = a.packs === 0 ? "leer"
    : a.status === "expired" ? `abgelaufen seit ${-a.daysLeft} Tagen`
    : a.status === "soon" ? `noch ${a.daysLeft} Tage` : "in Ordnung";
  const cats = a.categoryIds.map((id) => state.categories.get(id)).filter(Boolean)
    .map((c) => `<span class="chip" style="cursor:default;--c:${safeColor(c.color)}"><span style="color:${safeColor(c.color)}">■</span> ${esc(c.name)}</span>`).join("");
  return `
    <div class="card" style="margin:0 0 12px">
      <div class="muted">${esc(comp)}</div>
      <div><b>Eingefroren</b> ${fmtDate(a.frozenOn)} · <b>Haltbar bis</b> ${fmtDate(a.bestBefore)}</div>
      <div class="muted">${status}</div>
      ${a.note ? `<p>${esc(a.note)}</p>` : ""}
      <div class="chips" style="padding:6px 0 0">${cats || '<span class="muted">Ohne Kategorie</span>'}</div>
    </div>
    ${openSwitch(a)}
    ${Object.keys(ADJUST_STEPS).map((f) => stepper(a.id, a, f)).join("")}
    <form class="stepper" data-form="grams" data-id="${a.id}" style="margin-bottom:10px">
      <span class="name">Gramm</span>
      <input type="number" name="grams" min="0" max="100000" inputmode="numeric" placeholder="–" value="${a.grams ?? ""}" style="width:120px">
      <button type="submit">Übernehmen</button>
    </form>
    <div class="card" style="margin:0 0 12px">
      <b>Umbuchen</b> <span class="muted" style="font-size:13px">Ziel-Fach antippen</span>
      ${orderedFreezers().map((f) => `
        <div style="margin-top:8px"><span class="muted" style="font-size:13px">${esc(f.name)}</span>
          <div class="chips wrap" style="padding:4px 0 0">${compartmentsOf(f.id).map((c) => c.id === a.compartmentId
            ? `<span class="chip" aria-pressed="true" style="cursor:default">Fach ${c.number}${c.label ? " · " + esc(c.label) : ""} (hier)</span>`
            : `<button type="button" class="chip" data-move="${a.id}|${c.id}">Fach ${c.number}${c.label ? " · " + esc(c.label) : ""}</button>`).join("")
          || '<span class="muted">Keine Fächer</span>'}</div>
        </div>`).join("")}
    </div>
    <div class="card" style="margin:0 0 12px" id="history"><b>Verlauf</b><p class="muted">Lade …</p></div>`;
}

function openArticleDetail(id) {
  const a = state.articles.get(id);
  if (!a) return;
  const dlg = openDialog(a.name, articleDetailHtml(a), `
    <button class="btn danger" data-article-del="${a.id}">Löschen</button>
    <button class="btn" data-article-edit="${a.id}">Bearbeiten</button>
    <button class="btn primary" data-close>Fertig</button>`);
  ui.detailId = id;
  dlg.dataset.detail = id; // nicht data-article: das ist der Klick-Auslöser für „Artikel öffnen“
  loadHistory(id);
}

function refreshDetail() {
  const dlg = $("#dlg");
  // Nur auffrischen, wenn im offenen Dialog tatsächlich dieser Artikel angezeigt wird
  if (!ui.detailId || !dlg.open || dlg.dataset.detail !== ui.detailId) return;
  const a = state.articles.get(ui.detailId);
  if (!a) { closeDialog(); return; }
  const body = $("#dlg .dlg-body");
  const active = document.activeElement;
  if (active && body.contains(active) && active.matches("input:not([type=checkbox]), select, textarea")) {
    // Während getippt wird nicht neu zeichnen, sonst geht die Eingabe verloren. Der nächste Sync holt es nach.
    return;
  }
  const scroll = body.scrollTop;
  body.innerHTML = articleDetailHtml(a);
  body.scrollTop = scroll;
  loadHistory(a.id);
}

async function loadHistory(id) {
  try {
    const list = await api("GET", `/movements?articleId=${id}&limit=20`);
    const el = $("#history");
    if (!el) return;
    el.innerHTML = `<b>Verlauf</b>` + (list.length ? list.map((m) => `
      <div class="muted" style="padding:4px 0;border-top:1px solid #E2E8F0">${fmtDateTime(m.at)} · ${movementText(m)}</div>`).join("")
      : '<p class="muted">Noch keine Einträge.</p>');
  } catch (err) {
    // Verlauf ist nicht kritisch
  }
}

function fmtDateTime(iso) {
  const d = new Date(iso);
  return d.toLocaleString("de-DE", { dateStyle: "short", timeStyle: "short" });
}

function movementText(m) {
  const delta = Number(m.delta) || 0;
  const sign = delta > 0 ? "+" : "";
  const device = esc(m.device || "Gerät");
  switch (m.kind) {
    case "create": return `Eingelagert: ${delta} Pkg (${device})`;
    case "adjust": return `${esc(FIELD_LABEL[m.field] || m.field)} ${sign}${delta} (${device})`;
    case "move": return `Umgebucht von ${esc(compartmentName(m.fromCompartmentId))} nach ${esc(compartmentName(m.toCompartmentId))}`;
    case "open": return `Angebrochen (${device})`;
    case "close": return `Nicht mehr angebrochen (${device})`;
    case "delete": return "Entfernt";
    default: return esc(m.kind);
  }
}

function openCategoryFilter() {
  const body = mainCategories().map((m) => `
    <div style="margin-bottom:10px">
      <label class="row" style="font-weight:600"><input type="checkbox" data-cat-filter="${m.id}" ${ui.categories.has(m.id) ? "checked" : ""}> ${esc(m.name)}</label>
      <div style="padding-left:26px">${subCategories(m.id).map((s) => `
        <label class="row"><input type="checkbox" data-cat-filter="${s.id}" ${ui.categories.has(s.id) ? "checked" : ""}> ${esc(s.name)}</label>`).join("")}</div>
    </div>`).join("") || '<p class="muted">Noch keine Kategorien.</p>';
  openDialog("Nach Kategorie filtern", `<p class="hint">Mehrere Kategorien sind erlaubt. Eine Hauptkategorie schließt ihre Unterkategorien mit ein.</p>${body}`,
    `<button class="btn" data-cat-filter-clear>Zurücksetzen</button><button class="btn primary" data-close>Fertig</button>`);
}

function openCategoryForm(id = null, presetParent = null) {
  const cat = id ? state.categories.get(id) : null;
  const parentId = cat ? cat.parentId : presetParent;
  const options = mainCategories().filter((m) => !cat || m.id !== cat.id).map((m) => `
    <option value="${m.id}" ${m.id === parentId ? "selected" : ""}>${esc(m.name)}</option>`).join("");
  const hasChildren = cat && subCategories(cat.id).length > 0;
  const dlg = openDialog(cat ? "Kategorie ändern" : "Kategorie anlegen", `
    <form data-form="category" data-id="${id || ""}">
      <label class="field"><span>Name</span><input type="text" name="name" value="${esc(cat?.name || "")}" maxlength="40" required></label>
      <label class="field"><span>Farbe</span><input type="color" name="color" value="${safeColor(cat?.color || "#3D8B40")}" class="swatch"></label>
      <label class="field"><span>Gehört zu</span>
        <select name="parentId" ${hasChildren ? "disabled" : ""}><option value="">Hauptkategorie</option>${options}</select>
        ${hasChildren ? '<div class="hint">Eine Kategorie mit Unterkategorien bleibt Hauptkategorie.</div>' : ""}</label>
      <p class="err" data-error hidden></p>
      <div class="form-actions">
        ${cat ? `<button type="button" class="btn danger" data-cat-del="${cat.id}">Löschen</button>` : ""}
        <button type="button" class="btn" data-close>Abbrechen</button>
        <button type="submit" class="btn primary">Speichern</button>
      </div>
    </form>`);
  return dlg;
}

function openMove(articleId, compartmentId) {
  return write(() => api("POST", `/articles/${articleId}/move`, {
    compartmentId, version: state.articles.get(articleId).version,
  }), "Umgebucht.");
}

/* ---------- Ereignisse ---------- */

document.addEventListener("click", async (event) => {
  const t = event.target.closest("button, [data-nav], [data-freezer], [data-article], [data-adj]");
  if (!t) return;
  const d = t.dataset;
  try {
    if (d.nav) {
      ui.view = d.nav;
      ui.detailId = null;
      render();
      return;
    }
    if (d.freezer) {
      ui.freezerId = d.freezer;
      ui.view = "bestand";
      render();
      return;
    }
    if (d.status) { ui.status = d.status; render(); return; }
    if (d.group) { ui.group = d.group; render(); return; }
    if (d.catpick !== undefined && t.hasAttribute("data-catpick")) { openCategoryFilter(); return; }
    if (d.catFilterClear !== undefined) { ui.categories.clear(); render(); openCategoryFilter(); return; }
    if (d.article && !d.adj) { openArticleDetail(d.article); return; }
    if (d.add !== undefined && t.hasAttribute("data-add")) { openArticleForm(null); return; }
    if (d.newIn) { openArticleForm(null, d.newIn); return; }
    if (d.close !== undefined) { closeDialog(); return; }
    if (d.adj) {
      const [id, field, delta] = d.adj.split("|");
      const a = state.articles.get(id);
      if (!a) return;
      await write(() => api("POST", `/articles/${id}/adjust`, { field, delta: Number(delta), version: a.version }));
      if (field === "packs" && (Number(delta) > 0 || a.packs > 0)) packsChanged(a.name, Number(delta));
      return;
    }
    if (d.opened) {
      const a = state.articles.get(d.opened);
      if (a) await write(() => api("PATCH", `/articles/${a.id}`, { version: a.version, opened: !a.opened }));
      $("#dlg [data-opened]")?.focus();
      return;
    }
    if (d.move) {
      const [id, target] = d.move.split("|");
      if (target === state.articles.get(id)?.compartmentId) return toast("Der Artikel liegt schon in diesem Fach.");
      await openMove(id, target);
      return;
    }
    if (d.articleEdit) { closeDialog(); openArticleForm(state.articles.get(d.articleEdit)); return; }
    if (d.articleDel) {
      const a = state.articles.get(d.articleDel);
      if (!a || !confirm(`„${a.name}“ wirklich löschen? Der Eintrag bleibt im Verlauf sichtbar.`)) return;
      await write(() => api("DELETE", `/articles/${a.id}?version=${a.version}`), "Gelöscht.");
      closeDialog();
      articleDeleted(a.name);
      return;
    }
    if (d.catToggle !== undefined && t.hasAttribute("data-cat-toggle")) {
      t.setAttribute("aria-pressed", t.getAttribute("aria-pressed") === "true" ? "false" : "true");
      return;
    }
    if (d.catAdd !== undefined && t.hasAttribute("data-cat-add")) { openCategoryForm(null, d.catAdd || null); return; }
    if (d.catEdit) { openCategoryForm(d.catEdit); return; }
    if (d.catDel) {
      const c = state.categories.get(d.catDel);
      if (!c || !confirm(`Kategorie „${c.name}“ löschen? Artikel behalten ihre übrigen Kategorien.`)) return;
      await write(() => api("DELETE", `/categories/${c.id}?version=${c.version}`), "Kategorie gelöscht.");
      closeDialog();
      return;
    }
    if (d.density) {
      localStorage.setItem(KEYS.density, d.density);
      render();
      return;
    }
    if (d.compAdd) {
      const used = new Set(compartmentsOf(d.compAdd).map((c) => c.number));
      let number = 1;
      while (used.has(number)) number += 1;
      await write(() => api("POST", "/compartments", { freezerId: d.compAdd, number }), `Fach ${number} angelegt.`);
      return;
    }
    if (d.compDel) {
      const c = state.compartments.get(d.compDel);
      if (!c || !confirm(`Fach ${c.number} löschen? Das geht nur, wenn es leer ist.`)) return;
      await write(() => api("DELETE", `/compartments/${c.id}?version=${c.version}`), "Fach gelöscht.");
      return;
    }
    if (d.freezerMove) {
      const [id, delta] = d.freezerMove.split("|");
      moveFreezer(id, Number(delta));
      return;
    }
    if (d.freezerRename) {
      const f = state.freezers.get(d.freezerRename);
      const name = prompt("Neuer Name", f?.name || "");
      if (f && name && name.trim()) await write(() => api("PATCH", `/freezers/${f.id}`, { version: f.version, name: name.trim() }), "Gespeichert.");
      return;
    }
    if (d.freezerDel) {
      const f = state.freezers.get(d.freezerDel);
      if (!f || !confirm(`Gefrierschrank „${f.name}“ löschen? Das geht nur, wenn er leer ist.`)) return;
      await write(() => api("DELETE", `/freezers/${f.id}?version=${f.version}`), "Gefrierschrank gelöscht.");
      return;
    }
    if (d.export !== undefined && t.hasAttribute("data-export")) { await exportData(); return; }
    if (d.pairCode !== undefined) { await openPairingCode(); return; }
    if (d.logout !== undefined && t.hasAttribute("data-logout")) {
      if (!confirm("Dieses Gerät abmelden? Danach ist ein neuer Kopplungscode nötig.")) return;
      await api("DELETE", `/devices/${session.deviceId}`).catch(() => {});
      forgetDevice();
      return;
    }
    if (d.deviceRevoke) {
      if (!confirm("Dieses Gerät abmelden?")) return;
      await api("DELETE", `/devices/${d.deviceRevoke}`);
      loadDevices();
      return;
    }
  } catch (err) {
    if (!(err instanceof ApiError)) toast("Keine Verbindung zum Server.");
  }
});

document.addEventListener("change", async (event) => {
  const el = event.target;
  try {
    if (el.matches("[data-cat-filter]")) {
      const id = el.dataset.catFilter;
      if (el.checked) ui.categories.add(id); else ui.categories.delete(id);
      render();
      return;
    }
    if (el.matches("[data-import]")) { await importFile(el.files[0]); el.value = ""; return; }
  } catch (err) {
    if (!(err instanceof ApiError)) toast("Keine Verbindung zum Server.");
  }
});

document.addEventListener("input", (event) => {
  if (event.target.id === "q") {
    ui.q = event.target.value;
    $("#dyn").innerHTML = viewHtml();
  // Höhe der oberen Leiste merken, damit die Gefrierschrank-Köpfe direkt darunter kleben bleiben
  document.documentElement.style.setProperty("--topbar-h", `${$("#topbar").offsetHeight}px`);
  }
});

document.addEventListener("change", async (event) => {
  const input = event.target.closest("[data-setval]");
  if (!input) return;
  const [id, field] = input.dataset.setval.split("|");
  const a = state.articles.get(id);
  if (!a) return;
  const raw = input.value.trim();
  const value = raw === "" ? 0 : Number(raw);
  if (!Number.isInteger(value) || value < 0 || value > 9999) {
    toast(`${FIELD_LABEL[field]} als Zahl von 0 bis 9999 eingeben.`);
    input.value = a[field] ?? 0;
    return;
  }
  if (value === (a[field] ?? 0)) return;
  input.blur();
  try {
    await write(() => api("PATCH", `/articles/${id}`, { version: a.version, [field]: value }), "Gespeichert.");
    if (field === "packs") packsChanged(a.name, value - a.packs);
  } catch (err) {
    // Meldung kommt aus write()
  }
});

/* Enter in einer Mengen-Zahl: übernehmen (löst change aus) statt nichts zu tun */
document.addEventListener("keydown", (event) => {
  if (event.key === "Enter" && event.target.matches?.("[data-setval]")) event.target.blur();
});

document.addEventListener("submit", async (event) => {
  const form = event.target.closest("form[data-form]");
  if (!form) return;
  event.preventDefault();
  const kind = form.dataset.form;
  const err = form.querySelector("[data-error]");
  if (err) err.hidden = true;
  const fd = new FormData(form);
  try {
    if (kind === "pair") {
      const res = await fetch("/api/v1/devices/pair", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ code: fd.get("code").trim(), name: fd.get("name").trim() }),
      });
      const data = await res.json();
      if (!res.ok) { showFormError(form, data.message || "Die Kopplung ist fehlgeschlagen."); return; }
      session.token = data.token;
      session.deviceId = data.deviceId;
      localStorage.setItem(KEYS.token, data.token);
      localStorage.setItem(KEYS.device, data.deviceId);
      await start();
      return;
    }
    if (kind === "soon") {
      const days = Number(fd.get("soonDays"));
      await write(() => api("PATCH", "/settings", { soonDays: days }), "Gespeichert.");
      return;
    }
    if (kind === "grams") {
      const a = state.articles.get(form.dataset.id);
      if (!a) return;
      const raw = String(fd.get("grams") || "").trim();
      const grams = raw === "" ? null : Number(raw);
      if (grams !== null && (!Number.isInteger(grams) || grams < 0 || grams > 100000)) {
        toast("Gramm als Zahl von 0 bis 100000 eingeben.");
        return;
      }
      if (grams === (a.grams ?? null)) return;
      await write(() => api("PATCH", `/articles/${a.id}`, { version: a.version, grams }), "Gewicht gespeichert.");
      return;
    }
    if (kind === "freezer-add") {
      const name = String(fd.get("name") || "").trim();
      await write(() => api("POST", "/freezers", { name, sortOrder: state.freezers.size }), "Gefrierschrank angelegt.");
      form.reset();
      return;
    }
    if (kind === "category") {
      const body = {
        name: String(fd.get("name")).trim(),
        color: String(fd.get("color")),
        parentId: fd.get("parentId") || null,
      };
      const id = form.dataset.id;
      if (id) {
        const c = state.categories.get(id);
        await write(() => api("PATCH", `/categories/${id}`, { version: c.version, ...body }), "Gespeichert.");
      } else {
        await write(() => api("POST", "/categories", body), "Kategorie angelegt.");
      }
      closeDialog();
      return;
    }
    if (kind === "article") {
      await saveArticle(form, fd);
    }
  } catch (error) {
    if (error instanceof ApiError) showFormError(form, error.message);
    else showFormError(form, "Keine Verbindung zum Server.");
  }
});

function showFormError(form, message) {
  const err = form.querySelector("[data-error]");
  if (err) { err.textContent = message; err.hidden = false; } else toast(message);
}

async function saveArticle(form, fd) {
  const id = form.dataset.id;
  const categoryIds = [...form.querySelectorAll("[data-cat-toggle][aria-pressed='true']")].map((b) => b.dataset.catToggle);
  const grams = fd.get("grams") === "" ? null : Number(fd.get("grams"));
  const portions = fd.get("portions") === "" ? null : Number(fd.get("portions"));
  const note = String(fd.get("note") || "").trim() || null;
  const name = String(fd.get("name") || "").trim();
  if (id) {
    const a = state.articles.get(id);
    const compartmentId = String(fd.get("compartmentId"));
    const packs = Number(fd.get("packs") || 0);
    await write(() => api("PATCH", `/articles/${id}`, {
      version: a.version, name, packs, grams, portions, note,
      frozenOn: fd.get("frozenOn"), bestBefore: fd.get("bestBefore"), categoryIds,
    }), "Gespeichert.");
    if (compartmentId !== a.compartmentId) {
      const fresh = state.articles.get(id);
      await write(() => api("POST", `/articles/${id}/move`, { compartmentId, version: fresh.version }));
    }
  } else {
    const packs = Number(fd.get("packs") || 1);
    const body = {
      name, packs, grams, portions, note, categoryIds,
      frozenOn: fd.get("frozenOn"), bestBefore: fd.get("bestBefore"), compartmentId: String(fd.get("compartmentId")),
    };
    await write(() => api("POST", "/articles", body), "Eingelagert.");
  }
  closeDialog();
}

async function exportData() {
  const res = await fetch("/api/v1/export", { headers: { Authorization: `Bearer ${session.token}` } });
  if (!res.ok) { toast("Export fehlgeschlagen."); return; }
  const blob = await res.blob();
  const url = URL.createObjectURL(blob);
  const link = document.createElement("a");
  link.href = url;
  link.download = `frostock-export-${todayIso()}.json`;
  document.body.appendChild(link);
  link.click();
  link.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

async function importFile(file) {
  if (!file) return;
  let data;
  try {
    data = JSON.parse(await file.text());
  } catch (err) {
    toast("Die Datei ist kein gültiges JSON.");
    return;
  }
  if (data.format !== "frostock") { toast("Das ist keine Frostock-Exportdatei."); return; }
  const dlg = openDialog("Import bestätigen", `
    <p>Der Import ersetzt den gesamten Bestand durch die Datei (${Number(data.articles?.length) || 0} Artikel, ${Number(data.freezers?.length) || 0} Gefrierschränke).
      Vorher legt der Server eine Sicherung an.</p>
    <label class="field"><span>Zur Bestätigung ERSETZEN eingeben</span><input type="text" data-import-confirm autocomplete="off"></label>`,
  `<button class="btn" data-close>Abbrechen</button><button class="btn danger" data-import-go>Importieren</button>`);
  dlg.querySelector("[data-import-go]").addEventListener("click", async () => {
    if (dlg.querySelector("[data-import-confirm]").value !== "ERSETZEN") { toast("Bitte ERSETZEN eingeben."); return; }
    try {
      await api("POST", "/import", { ...data, confirm: "ERSETZEN" });
      closeDialog();
      toast("Import abgeschlossen.");
      state.epoch = null;
      clearState();
      await sync();
    } catch (err) {
      toast(err.message || "Import fehlgeschlagen.");
    }
  });
}

/* Kopplungscode für ein weiteres Gerät. Als Dialog, damit ihn ein Sync im Hintergrund nicht überschreibt. */
async function openPairingCode() {
  try {
    const { code } = await api("POST", "/devices/codes");
    openDialog("Kopplungscode", `
      <p class="pair-code">${esc(code.slice(0, 3))} ${esc(code.slice(3))}</p>
      <p>Gib ihn auf dem neuen Gerät ein. Die Adresse des Servers:<br><b>${esc(location.origin)}</b></p>
      <p class="hint">5 Minuten gültig, einmal verwendbar. Ein neuer Code macht den vorigen ungültig.</p>`,
    `<button class="btn primary" data-close>Fertig</button>`);
  } catch (err) {
    toast(err instanceof ApiError ? err.message : "Keine Verbindung zum Server.");
  }
}

/* Zuletzt geladene Geräte, damit die Liste beim Neuzeichnen nach einem Sync stehen bleibt (null = noch nicht geladen) */
let devices = null;

function devicesHtml() {
  if (!devices) return '<p class="muted">Lade …</p>';
  return devices.map((d) => `
    <div class="row" style="padding:6px 0;border-top:1px solid #E2E8F0">
      <div class="grow"><b>${esc(d.name)}</b>${d.id === session.deviceId ? ' <span class="muted">(dieses Gerät)</span>' : ""}
        <div class="muted" style="font-size:13px">zuletzt aktiv ${d.lastSeenAt ? fmtDateTime(d.lastSeenAt) : "–"}</div></div>
      ${d.id === session.deviceId ? "" : `<button class="btn small danger" data-device-revoke="${d.id}">Abmelden</button>`}
    </div>`).join("");
}

async function loadDevices() {
  try {
    devices = await api("GET", "/devices");
    const el = $("#devices");
    if (el) el.innerHTML = devicesHtml();
  } catch (err) {
    // Die bisherige Liste bleibt stehen, wenn der Server nicht antwortet
  }
}

/* ---------- Start ---------- */

async function start() {
  try {
    state.health = await api("GET", "/health").catch(() => null);
    await sync();
    render();
    loadKeywords();
    listenEvents();
    setInterval(scheduleSync, 60000);
    document.addEventListener("visibilitychange", () => { if (!document.hidden) scheduleSync(); });
  } catch (err) {
    if (session.token) toast("Der Server antwortet nicht. Die Anzeige wird aktualisiert, sobald er wieder erreichbar ist.");
    setTimeout(() => { if (session.token) start(); }, 5000);
  }
}

if ("serviceWorker" in navigator) {
  window.addEventListener("load", () => navigator.serviceWorker.register("/sw.js").catch(() => {}));
}

if (session.token) start(); else renderSetup();
