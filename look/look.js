/* The one look of all apps: light, dark or automatic, the colour of the phone's own bars, and the update
   bar and pop-up. Load it in <head>, before anything is drawn, so a forced theme never flashes. */
(() => {
  const root = document.documentElement, system = matchMedia('(prefers-color-scheme:dark)');
  const nl = root.lang === 'nl', T = nl
    ? { title: 'Uiterlijk', light: 'Licht', dark: 'Donker', auto: 'Automatisch', hint: 'Automatisch volgt je telefoon.', ready: n => `Build ${n} staat klaar`, now: 'Nu bijwerken', later: 'Later' }
    : { title: 'Appearance', light: 'Light', dark: 'Dark', auto: 'Automatic', hint: `Automatic follows your ${root.dataset.app === 'meeting' ? 'computer' : 'phone'}.`, ready: n => `Build ${n} is ready`, now: 'Update now', later: 'Later' };
  const svg = p => `<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">${p}</svg>`;
  const ICON = {
    light: svg('<circle cx="12" cy="12" r="4"/><path d="M12 2.5v2M12 19.5v2M2.5 12h2M19.5 12h2M5.3 5.3l1.4 1.4M17.3 17.3l1.4 1.4M18.7 5.3l-1.4 1.4M6.7 17.3l-1.4 1.4"/>'),
    dark: svg('<path d="M20 14.5A8.5 8.5 0 0 1 9.500 4 8.500 8.500 0 1 0 20 14.500z"/>'),
    auto: svg('<circle cx="12" cy="12" r="8.5"/><path d="M12 3.500a8.500 8.500 0 0 1 0 17z" fill="currentColor"/>'),
    down: svg('<path d="M12 4v11M7 11l5 5 5-5M5 20h14"/>')
  };
  const el = (tag, cls, html) => { const e = document.createElement(tag); if (cls) e.className = cls; if (html) e.innerHTML = html; return e; };
  const read = () => { try { const t = localStorage.theme; return t === 'light' || t === 'dark' ? t : 'auto'; } catch (e) { return 'auto'; } };
  const isDark = () => read() === 'dark' || (read() === 'auto' && system.matches);

  function bars() { // needs <body>: the colour comes from the page itself
    const c = document.createElement('canvas').getContext('2d', { willReadFrequently: true });
    const hex = name => { // any CSS colour to #rrggbb
      const p = el('i'); p.style.cssText = `display:none;color:var(${name})`; document.body.append(p);
      c.fillStyle = getComputedStyle(p).color; p.remove(); c.fillRect(0, 0, 1, 1);
      return '#' + [...c.getImageData(0, 0, 1, 1).data].slice(0, 3).map(v => v.toString(16).padStart(2, '0')).join('');
    };
    const top = hex('--bg'), bottom = document.querySelector('[data-tabs]') ? hex('--card') : top;
    document.querySelectorAll('meta[name=theme-color]').forEach(m => { m.removeAttribute('media'); m.content = top; });
    const cap = window.Capacitor;
    if (!cap?.isNativePlatform?.()) return;
    try { Promise.resolve((cap.registerPlugin ? cap.registerPlugin('Look') : cap.Plugins.Look).bars({ top, bottom, dark: isDark() })).catch(() => {}); } catch (e) { /* an older build without the plugin */ }
  }
  function apply() {
    const t = read();
    if (t === 'auto') delete root.dataset.theme; else root.dataset.theme = t;
    if (!document.body) return;
    document.querySelectorAll('.l-look button').forEach(b => b.setAttribute('aria-pressed', b.dataset.v === t));
    bars();
    dispatchEvent(new Event('lookchange')); // charts drawn on a canvas draw again
  }
  function appearance(box) { // fills <div data-appearance>
    box.classList.add('l-look');
    const seg = el('div', 'l-seg'); seg.setAttribute('role', 'group'); seg.setAttribute('aria-label', T.title);
    for (const v of ['light', 'dark', 'auto']) {
      const b = el('button', '', ICON[v] + T[v]); b.type = 'button'; b.dataset.v = v;
      b.onclick = () => { try { if (v === 'auto') localStorage.removeItem('theme'); else localStorage.theme = v; } catch (e) { root.dataset.theme = v; } apply(); };
      seg.append(b);
    }
    const p = el('p'); p.textContent = T.hint; box.replaceChildren(seg, p);
  }

  window.Look = {
    isDark,
    /** The bar at the top of the app; box is an empty element in the page. */
    bar(box, n, url) {
      const s = el('span'), a = el('a'); s.textContent = T.ready(n); a.textContent = T.now; a.href = url; a.target = '_blank'; a.rel = 'noopener';
      box.className = 'l-bar'; box.replaceChildren(s, a); box.hidden = false; box.style.display = '';
    }
  };
  /** o: {title, text, url, news}. Shown once per start of the app. */
  let shown = false;
  window.updPopup = o => {
    if (shown) return; shown = true;
    const d = el('div'), box = el('div'), h = el('h2'), p = el('p'), a = el('a', 'l-btn main', ICON.down), l = el('button', 'l-btn');
    d.id = 'updPop'; box.setAttribute('role', 'dialog'); box.setAttribute('aria-modal', 'true'); box.setAttribute('aria-label', o.title);
    h.textContent = o.title; p.textContent = o.text; a.append(T.now); a.href = o.url; a.target = '_blank'; a.rel = 'noopener'; l.type = 'button'; l.textContent = T.later;
    box.append(h, p); if (o.news) { const n = el('div'); n.dataset.n = ''; n.textContent = o.news; box.append(n); } box.append(a, l); d.append(box);
    const close = () => d.remove();
    l.onclick = close; a.addEventListener('click', () => setTimeout(close, 300)); d.addEventListener('click', e => { if (e.target === d) close(); });
    document.body.append(d);
  };

  apply();
  system.addEventListener('change', apply);
  document.addEventListener('DOMContentLoaded', () => { document.querySelectorAll('[data-appearance]').forEach(appearance); apply(); });
})();
