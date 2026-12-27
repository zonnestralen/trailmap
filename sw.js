// Stage 1: cache the app shell so the app opens without a connection.
// Map tiles are NOT cached yet (that is stage 2).
const SHELL = 'trailmap-shell-v1.10';
const FILES = ['./', 'index.html', 'manifest.webmanifest', 'leaflet.js', 'leaflet.css',
  'icon-192.png', 'icon-512.png', 'icon-180.png', 'look/look.js', 'look/look.css', 'look/archivo.woff2'];

self.addEventListener('install', e => {
  e.waitUntil(caches.open(SHELL).then(c => c.addAll(FILES)).then(() => self.skipWaiting()));
});
self.addEventListener('activate', e => {
  e.waitUntil(caches.keys().then(keys => Promise.all(
    keys.filter(k => k.startsWith('trailmap-shell-') && k !== SHELL).map(k => caches.delete(k))
  )).then(() => self.clients.claim()));
});
self.addEventListener('fetch', e => {
  const url = new URL(e.request.url);
  if (url.origin !== location.origin) return; // tiles: straight to network
  // network first (so updates show up at once), cache as offline fallback
  e.respondWith(fetch(e.request).then(r => { if (r.ok) { const c = r.clone(); caches.open(SHELL).then(x => x.put(e.request, c)); } return r; })
    .catch(() => caches.match(e.request, {ignoreSearch: true})));
});
