// Service Worker: hält nur die Oberfläche (HTML, CSS, JS, Icons) bereit. Daten kommen immer frisch vom Server,
// die API wird nie zwischengespeichert.
const CACHE = "frostock-shell-v10";
const SHELL = [
  "/",
  "/index.html",
  "/styles.css",
  "/app.js",
  "/category-keywords.json",
  "/manifest.webmanifest",
  "/icons/icon-192.png",
  "/icons/icon-512.png",
  "/icons/apple-touch-icon.png",
];

self.addEventListener("install", (event) => {
  // "reload" umgeht den HTTP-Cache des Browsers, damit nach einem Update wirklich die neuen Dateien in den Cache kommen
  event.waitUntil(
    caches.open(CACHE)
      .then((cache) => Promise.all(SHELL.map((url) =>
        fetch(new Request(url, { cache: "reload" })).then((response) => (response.ok ? cache.put(url, response) : null)))))
      .then(() => self.skipWaiting()),
  );
});

self.addEventListener("activate", (event) => {
  event.waitUntil(
    caches.keys()
      .then((keys) => Promise.all(keys.filter((key) => key !== CACHE).map((key) => caches.delete(key))))
      .then(() => self.clients.claim()),
  );
});

self.addEventListener("fetch", (event) => {
  const url = new URL(event.request.url);
  if (event.request.method !== "GET" || url.pathname.startsWith("/api/")) return;
  event.respondWith(
    fetch(event.request, { cache: "no-cache" })
      .then((response) => {
        const copy = response.clone();
        caches.open(CACHE).then((cache) => cache.put(event.request, copy));
        return response;
      })
      .catch(() => caches.match(event.request).then((hit) => hit || caches.match("/index.html"))),
  );
});
