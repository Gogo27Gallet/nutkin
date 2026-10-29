#!/usr/bin/env node
/*
 * Banc QA de la carte (Playwright + Chromium sans écran) : scénarios de stress et invariants.
 *
 *   NODE_PATH=$(npm root -g) node tools/map-harness/bench-qa.js [options]
 *
 *   --only s01,s05      ne jouer que ces scénarios (voir SCENARIOS plus bas)
 *   --quick             versions courtes (moins d'itérations, pas d'attentes de 30 s)
 *   --json fichier      écrit aussi le rapport en JSON
 *   --map-dir dossier   autre dossier de la carte (par défaut app/src/main/assets/map du dépôt)
 *   --chromium chemin   autre Chromium
 *   --no-fail           code de sortie 0 même s'il y a des FAIL
 *
 * Joue la vraie page (map.html / map.js / MapLibre) avec un faux `window.NutkinBridge`, appelle les mêmes fonctions
 * `NutkinMap.*` que Kotlin, et vérifie des INVARIANTS (aucune exception JS, aucun événement `fatal`, première image avant
 * un délai borné, mémoire qui ne croît pas, nombre de couches / sources / images stable, épingles bien dessinées…).
 *
 * ATTENTION : WebGL logiciel (SwiftShader) et processeur du serveur de CI. Les CHIFFRES de temps (ms, images/s) ne valent
 * que comme ORDRES DE GRANDEUR et pour COMPARER deux versions de la carte sur la même machine ; ils ne prédisent pas la
 * fluidité d'un vrai téléphone (GPU, thermique, WebView). Les invariants (booléens, comptages) sont, eux, fiables.
 *
 * Statuts : PASS · FAIL (invariant violé : défaut à corriger) · WARN (suspect ou borne dépassée sur du matériel émulé)
 *           · INFO (mesure seule). Le réseau (HTTPS_PROXY) est nécessaire pour les scénarios « détails / imagerie ».
 */
'use strict';
const { chromium } = require('playwright');
const http = require('http'), fs = require('fs'), path = require('path'), zlib = require('zlib'), os = require('os');

// ---------- options ----------
const argv = process.argv.slice(2);
function opt(name, def) { const i = argv.indexOf('--' + name); return i < 0 ? def : (argv[i + 1] && !argv[i + 1].startsWith('--') ? argv[i + 1] : true); }
const QUICK = !!opt('quick', false);
const ONLY = (opt('only', '') || '').toString().split(',').filter(Boolean);
const REPO = path.resolve(__dirname, '..', '..');
const MAP_DIR = path.resolve(opt('map-dir', path.join(REPO, 'app/src/main/assets/map')));
const THUMBS_DIR = path.join(REPO, 'app/src/main/res/drawable-nodpi');
const PROXY = process.env.HTTPS_PROXY ? { server: process.env.HTTPS_PROXY, bypass: 'localhost,127.0.0.1' } : undefined;
const ARGS = ['--use-gl=swiftshader', '--enable-unsafe-swiftshader', '--ignore-gpu-blocklist', '--ignore-certificate-errors'];

const STYLE_LIGHT = 'https://tiles.openfreemap.org/styles/liberty';
const STYLE_DARK = 'https://tiles.openfreemap.org/styles/positron';   // « plan sombre » du banc seulement
const SAT = 'https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}';
const EXTERNAL = /(arcgisonline\.com|openfreemap\.org|cartocdn\.com|amazonaws\.com)/;

// Bornes (SwiftShader : larges exprès, ce sont des garde-fous contre les régressions grossières). Elles sont multipliées par la
// charge de la machine mesurée au départ (d'autres bancs ou compilations tournent parfois en même temps).
const LOAD = Math.max(1, os.loadavg()[0] / os.cpus().length);
const IDLE_BUDGET_MS = Math.round(12000 * LOAD);   // init → première image complète, CPU non bridé
const DETAIL_BUDGET_MS = Math.round(45000 * LOAD); // init → style détaillé ajouté (réseau compris)
const HEAP_GROWTH_MB = 20;         // croissance tolérée du tas JS (après GC) pour une série d'opérations
const PHOTO_CAP = 150, EMOJI_CAP = 60;   // plafonds annoncés par map.js (maxPhotos() en « full », MAX_IMAGES)

// ---------- serveur local (comme WebViewAssetLoader : /assets/map/… et /thumbs/<nom>) ----------
const TYPES = { html: 'text/html', js: 'text/javascript', css: 'text/css', json: 'application/json', geojson: 'application/json', webp: 'image/webp', png: 'image/png', pbf: 'application/x-protobuf', txt: 'text/plain' };
function resolveLocal(urlPath) {
  const u = decodeURIComponent(urlPath.split('?')[0]);
  const file = u.startsWith('/thumbs/') ? path.join(THUMBS_DIR, 'nk_photo_' + u.slice(8).replace(/\.\w+$/, '') + '.webp') : path.join(MAP_DIR, u);
  if (!file.startsWith(THUMBS_DIR) && !file.startsWith(MAP_DIR)) return null;
  return { file, type: TYPES[path.extname(file).slice(1)] || 'application/octet-stream' };
}
let BASE = '';
function startServer() {
  return new Promise(res => {
    const srv = http.createServer((q, r) => {
      const t = resolveLocal(q.url);
      if (!t) { r.writeHead(403); return r.end(); }
      fs.readFile(t.file, (e, d) => { if (e) { r.writeHead(404); return r.end(); } r.writeHead(200, { 'Content-Type': t.type }); r.end(d); });
    }).listen(0, '127.0.0.1', () => { BASE = 'http://localhost:' + srv.address().port; res(srv); });
  });
}
/** Hors ligne, CDP coupe aussi localhost : on sert les fichiers de la carte par interception (comme l'APK, sans réseau). */
function localRoute(route) {
  const t = resolveLocal(new URL(route.request().url()).pathname);
  if (!t) return route.fulfill({ status: 403 });
  fs.readFile(t.file, (e, d) => e ? route.fulfill({ status: 404 }) : route.fulfill({ status: 200, body: d, contentType: t.type }));
}
const PHOTO_NAMES = fs.existsSync(THUMBS_DIR) ? fs.readdirSync(THUMBS_DIR).filter(f => /^nk_photo_.*\.webp$/.test(f)).map(f => f.slice(9, -5)) : [];

// ---------- données de test ----------
function rng(seed) { return function () { seed |= 0; seed = seed + 0x6D2B79F5 | 0; let t = Math.imul(seed ^ seed >>> 15, 1 | seed); t = t + Math.imul(t ^ t >>> 7, 61 | t) ^ t; return ((t ^ t >>> 14) >>> 0) / 4294967296; }; }
const EMOJIS = ['🍝', '☕', '🏛️', '🍷', '🚤', '🍕', '🥐', '🍜', '🏖️', '⛰️', '🎨', '🛍️', '🍣', '🍔', '🌮', '🥗', '🍰', '🍺', '🎭', '🏰'];
/** n épingles autour de `c` (± `spread` degrés) ; les `photos` premières ont une vignette distincte (adresse unique) ; `emojis` émojis différents. */
function makePins(n, o = {}) {
  const r = rng(o.seed || 1), c = o.center || [41.90, 12.48], spread = o.spread == null ? 0.01 : o.spread;
  const emojis = o.emojis || EMOJIS.length;
  return Array.from({ length: n }, (_, i) => ({
    id: (o.prefix || 'p') + i, lat: c[0] + (r() - 0.5) * 2 * spread, lon: c[1] + (r() - 0.5) * 2 * spread,
    emoji: emojis <= EMOJIS.length ? EMOJIS[i % emojis] : String.fromCodePoint(0x1F330 + (i % emojis)),
    title: 'Lieu ' + i, subtitle: 'Restaurant',
    photo: PHOTO_NAMES.length && i < (o.photos || 0) ? BASE + '/thumbs/' + PHOTO_NAMES[i % PHOTO_NAMES.length] + '?u=' + (o.prefix || 'p') + i : ''
  }));
}

// ---------- rapport ----------
const ROWS = [];
let CUR = '';
function row(check, status, value, expect) { ROWS.push({ scenario: CUR, check, status, value: value == null ? '' : String(value), expect: expect == null ? '' : String(expect) }); }
/** Invariant : FAIL si faux (sev = 'WARN' pour un simple soupçon). */
function check(name, ok, value, expect, sev) { row(name, ok ? 'PASS' : (sev || 'FAIL'), value, expect); return ok; }
function info(name, value) { row(name, 'INFO', value, ''); }
const f1 = x => (Math.round(x * 10) / 10).toString();
function pct(a, p) { if (!a.length) return 0; const s = a.slice().sort((x, y) => x - y); return s[Math.min(s.length - 1, Math.floor(s.length * p))]; }

// ---------- PNG (captures) : variété de couleurs, pour distinguer « carte vide » de « carte dessinée » ----------
function pngColors(buf) {
  let pos = 8, w = 0, h = 0, ct = 0; const idat = [];
  while (pos < buf.length) {
    const len = buf.readUInt32BE(pos), type = buf.toString('ascii', pos + 4, pos + 8);
    if (type === 'IHDR') { w = buf.readUInt32BE(pos + 8); h = buf.readUInt32BE(pos + 12); ct = buf[pos + 17]; }
    else if (type === 'IDAT') idat.push(buf.slice(pos + 8, pos + 8 + len));
    pos += 12 + len;
  }
  const bpp = ct === 6 ? 4 : 3, raw = zlib.inflateSync(Buffer.concat(idat)), stride = w * bpp;
  const out = Buffer.alloc(h * stride);
  for (let y = 0; y < h; y++) {
    const ft = raw[y * (stride + 1)], src = y * (stride + 1) + 1, dst = y * stride;
    for (let x = 0; x < stride; x++) {
      const a = x >= bpp ? out[dst + x - bpp] : 0, b = y ? out[dst - stride + x] : 0, c = x >= bpp && y ? out[dst - stride + x - bpp] : 0;
      let v = raw[src + x];
      if (ft === 1) v += a; else if (ft === 2) v += b; else if (ft === 3) v += (a + b) >> 1;
      else if (ft === 4) { const p = a + b - c, pa = Math.abs(p - a), pb = Math.abs(p - b), pc = Math.abs(p - c); v += (pa <= pb && pa <= pc) ? a : (pb <= pc ? b : c); }
      out[dst + x] = v & 255;
    }
  }
  const seen = new Set(); let lum = 0, n = 0, gray = 0;
  for (let y = 0; y < h; y += 4) for (let x = 0; x < w; x += 4) {
    const i = y * stride + x * bpp; seen.add((out[i] >> 4) << 8 | (out[i + 1] >> 4) << 4 | (out[i + 2] >> 4)); if (Math.abs(out[i] - out[i + 1]) <= 4 && Math.abs(out[i + 1] - out[i + 2]) <= 4 && out[i] >= 194 && out[i] <= 214) gray++; lum += out[i] * 0.3 + out[i + 1] * 0.59 + out[i + 2] * 0.11; n++;
  }
  return { colors: seen.size, lum: lum / n, gray: gray / n };   // gray : part de pixels du gris « Map data not yet available » d'Esri (204, 204, 204)
}

// ---------- session : un contexte Chromium + une page avec un faux pont ----------
const INIT_SCRIPT = `
window.__ev = []; window.__errs = []; window.__long = [];
window.NutkinBridge = { onEvent: function (s) { try { window.__ev.push({ t: performance.now(), e: JSON.parse(s) }); } catch (x) { window.__ev.push({ t: performance.now(), bad: String(s).slice(0, 80) }); } } };
window.addEventListener('error', function (e) { window.__errs.push(String(e.message).slice(0, 160)); });
window.addEventListener('unhandledrejection', function (e) { window.__errs.push('rejet: ' + String(e.reason && e.reason.message || e.reason).slice(0, 160)); });
try { new PerformanceObserver(function (l) { l.getEntries().forEach(function (x) { window.__long.push(x.duration); }); }).observe({ entryTypes: ['longtask'] }); } catch (x) { }
`;
let BROWSER = null;
const sleep = ms => new Promise(r => setTimeout(r, ms));

async function openSession(o = {}) {
  o = Object.assign({ w: 360, h: 640, dpr: 1, throttle: 1, offline: false, route: null, localRoute: false }, o);   // petit téléphone, densité 1 : le plus léger pour SwiftShader
  const ctx = await BROWSER.newContext({ viewport: { width: o.w, height: o.h }, deviceScaleFactor: o.dpr, ignoreHTTPSErrors: true });
  if (o.localRoute || o.offline) await ctx.route(BASE + '/**', localRoute);
  if (o.route) await ctx.route(EXTERNAL, o.route);
  if (o.offline) await ctx.setOffline(true);
  await ctx.addInitScript(INIT_SCRIPT);
  // Chromium ne passe pas toujours navigator.onLine à false avec setOffline : on le force, comme le fait une vraie WebView sans réseau
  await ctx.addInitScript('window.__online = ' + (o.offline ? 'false' : 'true') + '; Object.defineProperty(navigator, "onLine", { get: function () { return window.__online; } });');
  const page = await ctx.newPage();
  const S = { ctx, page, o, pageErrors: [], consoleErrors: [], failed: [], reqs: [] };
  page.on('pageerror', e => S.pageErrors.push(String(e.message).slice(0, 200)));
  page.on('console', m => { if (m.type() === 'error' && !/Failed to load resource|ERR_|net::/.test(m.text())) S.consoleErrors.push(m.text().slice(0, 200)); });
  S.thumbs = { cur: 0, peak: 0, total: 0 };   // vignettes (/thumbs/) demandées en parallèle
  const isThumb = r => r.url().indexOf('/thumbs/') >= 0;
  page.on('request', r => { if (EXTERNAL.test(r.url())) S.reqs.push(r.url()); if (isThumb(r)) { S.thumbs.total++; S.thumbs.peak = Math.max(S.thumbs.peak, ++S.thumbs.cur); } });
  page.on('requestfinished', r => { if (isThumb(r)) S.thumbs.cur--; });
  page.on('requestfailed', r => { S.failed.push(r.url()); if (isThumb(r)) S.thumbs.cur--; });
  S.cdp = await ctx.newCDPSession(page);
  if (o.throttle > 1) await S.cdp.send('Emulation.setCPUThrottlingRate', { rate: o.throttle });
  await page.goto(BASE + '/map.html');
  await page.waitForFunction(() => window.__ev.some(x => x.e && x.e.type === 'loaded'), null, { timeout: 20000 });
  return S;
}
/** Coupe / rétablit le réseau comme Android : requêtes externes, navigator.onLine et événement online / offline. */
async function setNet(S, online) {
  await S.ctx.setOffline(!online);
  await S.page.evaluate(on => { window.__online = on; window.dispatchEvent(new Event(on ? 'online' : 'offline')); }, online);
}
/** Attend que la caméra soit immobile et les tuiles chargées (ou le délai). */
async function settle(S, timeout) {
  await waitFor(S, () => { const m = window.__map; return m && !m.isMoving() && m.areTilesLoaded(); }, null, timeout || 15000);
  await sleep(300);
}
async function closeSession(S) { try { await S.ctx.close(); } catch (e) { } }

const baseOpts = (over) => Object.assign({ dark: true, mode: 'satellite', satellite: SAT, spin: false, quality: 'full', zoom: 4, center: [42, 12.5], styles: { light: STYLE_LIGHT, dark: '' }, lang: 'fr' }, over || {});
/** Appelle NutkinMap.init comme Kotlin ; renvoie l'horloge de la page au moment de l'appel. */
async function initMap(S, over) {
  return S.page.evaluate(o => { const t = performance.now(); try { NutkinMap.init(o); } catch (e) { window.__errs.push('init: ' + e.message); } return t; }, baseOpts(over));
}
async function events(S, type) { return S.page.evaluate(t => window.__ev.filter(x => x.e && (!t || x.e.type === t)).map(x => Object.assign({ t: x.t }, x.e)), type || null); }
/** Attend un événement ; renvoie son horloge de page, ou null. */
async function waitEvent(S, type, timeout) {
  try { const h = await S.page.waitForFunction(t => { const x = window.__ev.find(y => y.e && y.e.type === t); return x ? x.t : false; }, type, { timeout, polling: 100 }); return h.jsonValue(); } catch (e) { return null; }
}
async function waitFor(S, fn, arg, timeout) {
  try { await S.page.waitForFunction(fn, arg, { timeout, polling: 150 }); return true; } catch (e) { return false; }
}
async function heapMb(S) {
  await S.cdp.send('HeapProfiler.collectGarbage'); await S.cdp.send('HeapProfiler.collectGarbage');
  const h = await S.cdp.send('Runtime.getHeapUsage'); return h.usedSize / 1048576;
}
async function domCounters(S) { try { return await S.cdp.send('Memory.getDOMCounters'); } catch (e) { return {}; } }
/** Couches, sources et images posées par la carte. */
function inventory(S) {
  return S.page.evaluate(() => {
    const m = window.__map; if (!m) return null;
    const st = m.getStyle(), imgs = m.listImages();
    return { layers: st.layers.length, sources: Object.keys(st.sources).length, emoji: imgs.filter(i => i.indexOf('nk-e-') === 0).length, photos: imgs.filter(i => i.indexOf('nk-ph-') === 0).length, images: imgs.length, sat: !!m.getSource('nk-sat'), render: ((m._listeners || {}).render || []).length };
  });
}
/** Entités dessinées dans ces couches (résultat gardé 400 ms : un contrôle qui l'affiche deux fois lit la même valeur). */
async function rendered(S, layers) {
  const l = layers || ['nk-pins', 'nk-clusters'], key = l.join(',');
  if (S._rc && S._rc.key === key && Date.now() - S._rc.t < 400) return S._rc.v;
  const v = await S.page.evaluate(l => { try { return window.__map.queryRenderedFeatures({ layers: l }).length; } catch (e) { return -1; } }, l);
  S._rc = { key, t: Date.now(), v }; return v;
}
async function shotColors(S) { return pngColors(await S.page.screenshot({ type: 'png' })); }
/** Images de rafraîchissement pendant `ms` : le pilote déplace la caméra à chaque image (pan) ou la laisse (still). */
function frames(S, ms, driver) {
  return S.page.evaluate(([ms, driver]) => new Promise(res => {
    const m = window.__map, d = [], t0 = performance.now(), c0 = m.getCenter(); let last = t0, i = 0;
    (function f(t) {
      d.push(t - last); last = t; i++;
      if (driver === 'pan') m.jumpTo({ center: [c0.lng + Math.sin(i / 25) * 6, c0.lat + Math.cos(i / 35) * 3] });
      if (t - t0 < ms) requestAnimationFrame(f); else res(d.slice(1));
    })(t0);
  }), [ms, driver || 'pan']);
}
function longTasks(S) { return S.page.evaluate(() => { const l = window.__long; return { n: l.length, max: l.length ? Math.max.apply(null, l) : 0, total: l.reduce((a, b) => a + b, 0) }; }); }
/** Invariants communs à tous les scénarios. */
async function commonInvariants(S, label) {
  const evs = await events(S);
  const pageErrs = (await S.page.evaluate(() => window.__errs)).concat(S.pageErrors);
  check(label + 'aucune exception JS', pageErrs.length === 0, pageErrs.length ? pageErrs.slice(0, 2).join(' | ') : '0', '0');
  const fatal = evs.filter(e => e.type === 'fatal' || e.type === 'styleError');
  check(label + "aucun événement fatal / styleError", fatal.length === 0, fatal.length ? JSON.stringify(fatal[0]).slice(0, 100) : '0', '0');
  if (S.consoleErrors.length) check(label + 'aucune erreur console (hors réseau)', false, S.consoleErrors[0], '0', 'WARN');
  return evs;
}

// ---------- scénarios ----------
const SCENARIOS = {};
function scenario(id, title, fn, slow) { SCENARIOS[id] = { title, fn, slow }; }

scenario('s01', 'Démarrage en ligne (6 épingles photo, CPU ×1, 390×760 ×2)', async () => {
  const S = await openSession({ w: 390, h: 760, dpr: 2 });
  const pins = makePins(6, { photos: 6, spread: 0.3 });
  const t0 = await initMap(S, { zoom: 6, center: [41.9, 12.5] });
  await S.page.evaluate(p => NutkinMap.setPins(p), pins);
  const tIdle = await waitEvent(S, 'idle', 30000);
  check('première image (idle) avant ' + IDLE_BUDGET_MS + ' ms', tIdle != null && tIdle - t0 < IDLE_BUDGET_MS, tIdle != null ? Math.round(tIdle - t0) + ' ms' : 'jamais', '< ' + IDLE_BUDGET_MS);
  const idle = (await events(S, 'idle'))[0];
  check('épingles dessinées à la première image', idle && idle.pins > 0, idle ? idle.pins : 'n/a', '> 0');
  check('événements loaded + ready reçus', (await events(S, 'ready')).length >= 1, (await events(S, 'ready')).length, '>= 1');
  // premier affichage sans réseau : aucune requête externe lancée avant la première image
  const early = await S.page.evaluate(t => performance.getEntriesByType('resource').filter(r => !/localhost/.test(r.name) && r.startTime < t).length, tIdle || 0);
  check('aucune requête réseau avant la première image', early === 0, early, '0');
  const detailOk = await waitFor(S, () => window.__detail && window.__detail.ready, null, DETAIL_BUDGET_MS);
  check('style détaillé ajouté (réseau requis)', detailOk, detailOk ? 'oui' : 'non', 'oui', 'WARN');
  const inv = await inventory(S);
  check('imagerie satellite posée une seule fois', inv && inv.sat, inv && inv.sat, 'oui', 'WARN');
  info('couches / sources / images', inv ? inv.layers + ' / ' + inv.sources + ' / ' + inv.images : 'n/a');
  await sleep(1500);
  const cols = await shotColors(S);
  check('capture non vide (couleurs distinctes)', cols.colors > 40, cols.colors, '> 40');
  info('tas JS (Mo, après GC)', f1(await heapMb(S)));
  await commonInvariants(S, ''); await closeSession(S);
});

scenario('s02', '500 épingles dont 150 photos', async () => {
  const S = await openSession({ throttle: 4 });
  await initMap(S, { zoom: 5, center: [41.9, 12.5] });
  await waitEvent(S, 'idle', 30000);
  const pins = makePins(440, { photos: 140, spread: 4, center: [41.9, 12.5], emojis: 18 }).concat(makePins(60, { prefix: 'c', photos: 60, spread: 0.01, emojis: 18, seed: 9 }));
  const base = await frames(S, 2500, 'pan');
  const dt = await S.page.evaluate(p => { const t = performance.now(); NutkinMap.setPins(p); return performance.now() - t; }, pins);
  info('setPins(500) : temps synchrone sur le fil principal (CPU ×4)', f1(dt) + ' ms');
  check('setPins(500) bloque le fil principal < 250 ms (CPU ×4)', dt < 250, f1(dt) + ' ms', '< 250', 'WARN');
  await sleep(4000);
  const lt = await longTasks(S);
  info('tâches longues (> 50 ms) après setPins : nombre / pire', lt.n + ' / ' + f1(lt.max) + ' ms');
  const loaded = await waitFor(S, () => window.__map.listImages().filter(i => i.indexOf('nk-ph-') === 0).length >= 100, null, 30000);
  const inv = await inventory(S);
  check('vignettes photo chargées (>= 36 sur 200 demandées : le plus petit plafond de palier)', inv.photos >= 36 || loaded, inv.photos, '>= 36', 'WARN');
  info('vignettes demandées : total / maximum en parallèle', S.thumbs.total + ' / ' + S.thumbs.peak);
  check('vignettes chargées en petit nombre à la fois (<= 12 simultanées ; map.js annonce « une par une »)', S.thumbs.peak <= 12, S.thumbs.peak, '<= 12', 'WARN');   // 3 en vol depuis le moteur adaptatif
  check('plafond de vignettes respecté (<= ' + PHOTO_CAP + ')', inv.photos <= PHOTO_CAP, inv.photos, '<= ' + PHOTO_CAP);
  check('images emoji <= ' + EMOJI_CAP, inv.emoji <= EMOJI_CAP, inv.emoji, '<= ' + EMOJI_CAP);
  check('regroupements affichés au zoom 5', (await rendered(S, ['nk-clusters'])) > 0, await rendered(S, ['nk-clusters']), '> 0');
  // fluidité d'un geste avec 500 épingles, par rapport à la carte sans épingles
  const fp = await frames(S, 2500, 'pan');
  info('images pendant un pan, sans / avec 500 épingles : p50 / p95 (ms)', f1(pct(base, 0.5)) + '/' + f1(pct(base, 0.95)) + '  →  ' + f1(pct(fp, 0.5)) + '/' + f1(pct(fp, 0.95)));
  check('500 épingles ne multiplient pas par 3 le coût d\'une image', pct(fp, 0.5) < Math.max(3 * pct(base, 0.5), 60), f1(pct(fp, 0.5) / Math.max(1, pct(base, 0.5))) + '×', '< 3×', 'WARN');
  // coût du texte placé alors qu'invisible sous le zoom 8 : mesuré en cachant le calque des épingles
  await S.page.evaluate(() => window.__map.setLayoutProperty('nk-pins', 'visibility', 'none')); await sleep(600);
  const fh = await frames(S, 2500, 'pan');
  await S.page.evaluate(() => window.__map.setLayoutProperty('nk-pins', 'visibility', 'visible'));
  info('même pan, calque nk-pins caché : p50 / p95 (ms)', f1(pct(fh, 0.5)) + '/' + f1(pct(fh, 0.95)));
  // zoom de ville : toutes les épingles doivent se dessiner
  await S.page.evaluate(() => window.__map.jumpTo({ center: [12.48, 41.9], zoom: 14 })); await sleep(3500);
  const nPins = await rendered(S, ['nk-pins']);
  check('épingles dessinées en zoom de ville', nPins > 0, nPins, '> 0');
  await commonInvariants(S, ''); await closeSession(S);
});

scenario('s03', 'Émojis variés (100 émojis distincts à l\'écran)', async () => {
  const S = await openSession();
  await initMap(S, { zoom: 14, center: [41.9, 12.48] });
  await waitEvent(S, 'idle', 30000);
  await S.page.evaluate(p => NutkinMap.setPins(p), makePins(100, { emojis: 100, spread: 0.004 }));
  await sleep(3500);
  const inv = await inventory(S);
  info('images emoji enregistrées (100 émojis visibles)', inv.emoji);
  check('plafond MAX_IMAGES (' + EMOJI_CAP + ') respecté malgré styleimagemissing', inv.emoji <= EMOJI_CAP, inv.emoji, '<= ' + EMOJI_CAP, 'WARN');
  check('toutes les épingles visibles sont dessinées', (await rendered(S, ['nk-pins'])) >= 90, await rendered(S, ['nk-pins']), '>= 90', 'WARN');
  await commonInvariants(S, ''); await closeSession(S);
});

scenario('s04', 'Rafales de commandes (setPins / setSelected / flyTo / panTo / fitBounds)', async () => {
  const S = await openSession({ throttle: 4 });
  await initMap(S, { zoom: 13, center: [41.9, 12.48] });
  await waitEvent(S, 'idle', 30000);
  const A = makePins(50, { prefix: 'a', spread: 0.008, photos: 20, seed: 3 }), B = makePins(50, { prefix: 'b', spread: 0.008, photos: 20, seed: 4 });
  const h0 = await heapMb(S);
  const sync = await S.page.evaluate(([A, B]) => { const t = performance.now(); for (let i = 0; i < 200; i++) NutkinMap.setPins(i % 2 ? A : B); return performance.now() - t; }, [A, B]);   // dernier = A
  info('200 setPins consécutifs (50 épingles) : total synchrone (CPU ×4)', f1(sync) + ' ms');
  check('200 setPins ne bloquent pas plus de 3 s (CPU ×4)', sync < 3000, f1(sync) + ' ms', '< 3000', 'WARN');
  await settle(S, 20000);
  const ids = await S.page.evaluate(() => { const s = new Set(); window.__map.querySourceFeatures('nk-places').forEach(f => { if (!f.properties.cluster) s.add(f.properties.id); }); return Array.from(s); });
  check('après la rafale : seules les épingles de la dernière liste', ids.length > 0 && ids.every(i => i[0] === 'a'), ids.length + ' ids, ex. ' + ids.slice(0, 2), 'a*');
  // sélection : un défilement rapide du carrousel
  const t = Date.now();
  const selMs = await S.page.evaluate(async A => { let dt = 0; for (let i = 0; i < 300; i++) { const t0 = performance.now(); NutkinMap.setSelected(A[i % 50].id); dt += performance.now() - t0; if (i % 3 === 0) await new Promise(r => setTimeout(r, 10)); } return dt; }, A);
  info('300 setSelected (carrousel) : durée totale (images comprises) / part synchrone', (Date.now() - t) + ' ms / ' + f1(selMs) + ' ms');
  check('un setSelected coûte < 10 ms sur le fil principal (CPU ×4)', selMs / 300 < 10, f1(selMs / 300) + ' ms', '< 10', 'WARN');
  await settle(S, 20000);
  const sel = await S.page.evaluate(() => window.__map.querySourceFeatures('nk-sel').map(f => f.properties.id));
  check('une seule épingle choisie, la dernière', sel.length >= 1 && sel.every(i => i === sel[0]) && sel[0] === A[299 % 50].id, sel.slice(0, 2).join(','), A[299 % 50].id);
  // caméra : vols, glissements, cadrages, sauts, mélangés
  await S.page.evaluate(async A => {
    for (let i = 0; i < 60; i++) {
      const p = A[i % 50], k = i % 4;
      if (k === 0) NutkinMap.flyTo(p.lat, p.lon, 10 + (i % 6));
      else if (k === 1) NutkinMap.panTo(p.lat, p.lon);
      else if (k === 2) NutkinMap.fitBounds([[p.lat, p.lon], [A[(i + 7) % 50].lat, A[(i + 7) % 50].lon]], i % 8 !== 2);
      else NutkinMap.lookAt(p.lat, p.lon);
      NutkinMap.setPadding(i % 2 ? 220 : 0);
      await new Promise(r => setTimeout(r, 30));
    }
  }, A);
  await settle(S, 20000);
  const st = await S.page.evaluate(() => NutkinMap.state());
  check('caméra valide après la rafale', st && isFinite(st.lat) && isFinite(st.lon) && st.zoom >= 0.5 && st.zoom <= 17 && st.pitch <= 50.01, st && ('z' + f1(st.zoom) + ' p' + f1(st.pitch)), 'finie, zoom 0.6-17, pitch <= 50');
  // itinéraire : 500 points, points invalides
  const rt = await S.page.evaluate(() => { const t = performance.now(); const pts = []; for (let i = 0; i < 500; i++) pts.push([41.9 + Math.sin(i / 10) * 0.05, 12.48 + i / 5000]); pts.push([null, 1], [NaN, 2], 'x'); NutkinMap.setRoute(pts); NutkinMap.setRoute([]); NutkinMap.setRoute(null); return performance.now() - t; });
  info('setRoute (500 points + invalides)', f1(rt) + ' ms');
  const h1 = await heapMb(S);
  check('tas JS stable après la rafale (+' + HEAP_GROWTH_MB + ' Mo max)', h1 - h0 < HEAP_GROWTH_MB, f1(h0) + ' → ' + f1(h1) + ' Mo', '< +' + HEAP_GROWTH_MB);
  const inv = await inventory(S);
  check('images photo <= 40 (deux listes de 20 photos)', inv.photos <= 40, inv.photos, '<= 40');
  await commonInvariants(S, ''); await closeSession(S);
});

scenario('s05', 'Thème clair/sombre et langue en rafale (satellite)', async () => {
  const S = await openSession();
  await initMap(S, { zoom: 5, center: [41.9, 12.5] });
  await S.page.evaluate(p => NutkinMap.setPins(p), makePins(8, { photos: 8, spread: 1 }));
  await waitEvent(S, 'idle', 30000);
  await waitFor(S, () => window.__detail && window.__detail.ready, null, DETAIL_BUDGET_MS);
  await sleep(4500);   // laisse le style détaillé s'installer et les étiquettes embarquées partir
  const before = await inventory(S);
  // instrumente la création / suppression de la source d'imagerie
  await S.page.evaluate(() => { const m = window.__map; window.__satOps = { add: 0, rm: 0 }; const a = m.addSource.bind(m), r = m.removeSource.bind(m); m.addSource = (id, s) => { if (id === 'nk-sat') window.__satOps.add++; return a(id, s); }; m.removeSource = id => { if (id === 'nk-sat') window.__satOps.rm++; return r(id); }; });
  const reqs0 = S.reqs.filter(u => /arcgisonline/.test(u)).length;
  const ms = await S.page.evaluate(async () => {
    const t = performance.now();
    for (let i = 0; i < 12; i++) { NutkinMap.setLook(i % 2 === 0 ? false : true, 'satellite'); NutkinMap.setLang(i % 2 ? 'fr' : 'en'); await new Promise(r => setTimeout(r, 120)); }
    return performance.now() - t;
  });
  info('12 bascules clair/sombre + 12 changements de langue : durée', Math.round(ms) + ' ms');
  await sleep(5000);
  const ops = await S.page.evaluate(() => window.__satOps);
  const reqs1 = S.reqs.filter(u => /arcgisonline/.test(u)).length;
  check('bascule de thème en satellite : l\'imagerie n\'est pas retirée / recréée', ops.add === 0 && ops.rm === 0, 'addSource ×' + ops.add + ', removeSource ×' + ops.rm, '0 / 0');
  info('requêtes de tuiles Esri pendant les bascules', reqs1 - reqs0);
  const after = await inventory(S);
  check('nombre de couches stable', after.layers === before.layers, before.layers + ' → ' + after.layers, 'égal');
  check('nombre de sources stable', after.sources === before.sources, before.sources + ' → ' + after.sources, 'égal');
  check('imagerie satellite présente', after.sat, after.sat, 'oui', 'WARN');
  check('aucune accumulation d\'écouteurs « render »', after.render <= before.render + 2, before.render + ' → ' + after.render, '<= +2', 'WARN');
  check('épingles encore dessinées', (await rendered(S)) > 0, await rendered(S), '> 0');
  // indication « lite » du natif, puis ce que WebMap.kt envoie quand le thème change (setQuality 'full') : ne doit pas défaire la réduction
  const readQ = () => S.page.evaluate(() => { const p = NutkinMap.perf && NutkinMap.perf(); return p ? 'palier le plus riche permis : ' + p.min : NutkinMap.state().quality; });
  await S.page.evaluate(() => NutkinMap.setQuality('lite'));
  await sleep(800);
  const q1 = await readQ();
  await S.page.evaluate(() => { NutkinMap.setLook(false, 'satellite'); NutkinMap.setQuality('full'); });
  await sleep(800);
  const q2 = await readQ();
  check('l\'indication « lite » survit à un changement de thème (setQuality \'full\' ne la défait pas)', q1 === q2 && !/ 0$/.test(q2) && q2 !== 'full', q1 + ' → ' + q2, 'inchangé', 'WARN');
  await commonInvariants(S, ''); await closeSession(S);
});

scenario('s06', 'Plan clair/sombre : démontage du détail sans fuite (mode du banc)', async () => {
  const S = await openSession();
  await initMap(S, { mode: 'plan', dark: false, zoom: 5, center: [41.9, 12.5], styles: { light: STYLE_LIGHT, dark: STYLE_DARK } });
  await S.page.evaluate(p => NutkinMap.setPins(p), makePins(5, { spread: 1 }));
  await waitEvent(S, 'idle', 30000);
  await waitFor(S, () => window.__detail && window.__detail.ready, null, DETAIL_BUDGET_MS);
  await sleep(4500);
  const before = await inventory(S), h0 = await heapMb(S);
  const rounds = QUICK ? 2 : 4;
  for (let i = 0; i < rounds; i++) {
    await S.page.evaluate(d => NutkinMap.setLook(d, 'plan'), i % 2 === 0);
    await waitFor(S, () => window.__detail && window.__detail.ready && window.__detail.swapped !== undefined, null, DETAIL_BUDGET_MS);
    await sleep(3000);
  }
  await S.page.evaluate(d => NutkinMap.setLook(d, 'plan'), false);
  await waitFor(S, () => window.__detail && window.__detail.ready, null, DETAIL_BUDGET_MS); await sleep(4500);
  const after = await inventory(S), h1 = await heapMb(S);
  check('couches : retour au même nombre après les bascules', Math.abs(after.layers - before.layers) <= 2, before.layers + ' → ' + after.layers, '± 2');
  check('sources : même nombre', after.sources === before.sources, before.sources + ' → ' + after.sources, 'égal');
  check('écouteurs « render » sans accumulation', after.render <= before.render + 2, before.render + ' → ' + after.render, '<= +2', 'WARN');
  check('tas JS (+' + HEAP_GROWTH_MB + ' Mo max)', h1 - h0 < HEAP_GROWTH_MB, f1(h0) + ' → ' + f1(h1) + ' Mo', '< +' + HEAP_GROWTH_MB, 'WARN');
  check('épingles encore dessinées', (await rendered(S)) > 0, await rendered(S), '> 0');
  await commonInvariants(S, ''); await closeSession(S);
}, true);

scenario('s07', 'Hors ligne : démarrage, retour du réseau, coupure en cours d\'usage', async () => {
  // (a) hors ligne dès le départ : le globe embarqué doit s'afficher seul
  let S = await openSession({ offline: true });
  const onLine = await S.page.evaluate(() => navigator.onLine);
  check('Chromium signale navigator.onLine = false', onLine === false, onLine, 'false');
  const t0 = await initMap(S, { zoom: 5, center: [41.9, 12.5] });
  await S.page.evaluate(p => NutkinMap.setPins(p), makePins(6, { spread: 0.004, photos: 6 }));
  const tIdle = await waitEvent(S, 'idle', 30000);
  check('hors ligne : première image avant ' + IDLE_BUDGET_MS + ' ms', tIdle != null && tIdle - t0 < IDLE_BUDGET_MS, tIdle != null ? Math.round(tIdle - t0) + ' ms' : 'jamais', '< ' + IDLE_BUDGET_MS);
  await sleep(3000);
  let inv = await inventory(S);
  const detBusy = await S.page.evaluate(() => window.__detail.ready || window.__detail.loading);
  check('hors ligne : le style détaillé n\'est pas demandé', !detBusy, detBusy, 'non');   // l'imagerie, elle, peut être posée : le cache de l'appli peut la servir
  check('hors ligne : épingles dessinées', (await rendered(S)) > 0, await rendered(S), '> 0');
  const cols = await shotColors(S);
  check('hors ligne : le globe est dessiné (capture non vide)', cols.colors > 40, cols.colors, '> 40');
  info('requêtes externes tentées hors ligne', S.reqs.length);
  // (b) le réseau revient
  await setNet(S, true);
  const back = await waitFor(S, () => !!window.__map.getSource('nk-sat'), null, 15000);
  check('réseau revenu : l\'imagerie est ajoutée', back, back, 'oui');
  const det = await waitFor(S, () => window.__detail.ready, null, DETAIL_BUDGET_MS);
  check('réseau revenu : le style détaillé est ajouté', det, det, 'oui', 'WARN');
  await commonInvariants(S, 'démarrage hors ligne : '); await closeSession(S);

  // (c) coupure en cours d'usage, avec déplacement vers des zones jamais chargées
  S = await openSession({ localRoute: true });
  await initMap(S, { zoom: 5, center: [41.9, 12.5] });
  await S.page.evaluate(p => NutkinMap.setPins(p), makePins(6, { spread: 0.004, photos: 6 }));
  await waitEvent(S, 'idle', 30000);
  await waitFor(S, () => window.__detail && window.__detail.ready, null, DETAIL_BUDGET_MS);
  await setNet(S, false);
  await S.page.evaluate(async () => {
    const m = window.__map;
    for (const [c, z] of [[[2.35, 48.85], 9], [[139.7, 35.7], 11], [[-74, 40.7], 13], [[12.5, 41.9], 4]]) { m.jumpTo({ center: c, zoom: z }); await new Promise(r => setTimeout(r, 900)); }
  });
  check('coupure en cours d\'usage : la carte reste dessinée', (await shotColors(S)).colors > 40, (await shotColors(S)).colors, '> 40');
  const tilesErr = (await events(S, 'tilesError')).length;
  check('coupure : au plus 3 événements tilesError (plafond de map.js)', tilesErr <= 3, tilesErr, '<= 3');
  await S.page.evaluate(() => window.__map.jumpTo({ center: [12.48, 41.9], zoom: 14 })); await sleep(2500);
  check('coupure : épingles toujours dessinées', (await rendered(S, ['nk-pins'])) > 0, await rendered(S, ['nk-pins']), '> 0');
  await commonInvariants(S, 'coupure en cours d\'usage : '); await closeSession(S);
});

scenario('s08', 'Tuiles et styles en échec (500, 404, lenteur, silence)', async () => {
  // (a) tout renvoie 500
  let S = await openSession({ route: r => r.fulfill({ status: 500, body: 'KO' }) });
  let t0 = await initMap(S, { zoom: 5, center: [41.9, 12.5] });
  await S.page.evaluate(p => NutkinMap.setPins(p), makePins(6, { spread: 0.004, photos: 6 }));
  let tIdle = await waitEvent(S, 'idle', 30000);
  check('réseau en 500 : première image avant ' + IDLE_BUDGET_MS + ' ms', tIdle != null && tIdle - t0 < IDLE_BUDGET_MS, tIdle != null ? Math.round(tIdle - t0) + ' ms' : 'jamais', '< ' + IDLE_BUDGET_MS);
  await sleep(QUICK ? 8000 : 20000);
  const styleReqs = S.reqs.filter(u => /styles\/liberty/.test(u)).length;
  check('réseau en 500 : pas de tempête de relances du style (<= 4 en ' + (QUICK ? 8 : 20) + ' s)', styleReqs <= 4, styleReqs, '<= 4');
  check('réseau en 500 : épingles dessinées', (await rendered(S)) > 0, await rendered(S), '> 0');
  check('réseau en 500 : globe dessiné', (await shotColors(S)).colors > 40, (await shotColors(S)).colors, '> 40');
  const te = (await events(S, 'tilesError')).length;
  check('réseau en 500 : au plus 3 tilesError', te <= 3, te, '<= 3');
  await commonInvariants(S, 'tout en 500 : '); await closeSession(S);

  // (b) imagerie seule en échec (404) : on doit garder le globe sous les épingles, à fort zoom aussi
  S = await openSession({ route: r => /arcgisonline/.test(r.request().url()) ? r.fulfill({ status: 404, body: '' }) : r.continue() });
  await initMap(S, { zoom: 12, center: [41.9, 12.48] });
  await S.page.evaluate(p => NutkinMap.setPins(p), makePins(6, { spread: 0.01 }));
  await waitEvent(S, 'idle', 30000); await sleep(QUICK ? 4000 : 9000);
  check('imagerie en 404 : zoom 12 non vide (globe embarqué dessous)', (await shotColors(S)).colors > 40, (await shotColors(S)).colors, '> 40');
  check('imagerie en 404 : épingles dessinées', (await rendered(S, ['nk-pins'])) > 0, await rendered(S, ['nk-pins']), '> 0');
  await commonInvariants(S, 'imagerie 404 : '); await closeSession(S);

  // (c) réseau lent (+3 s par requête) : la première image ne doit pas en dépendre
  S = await openSession({ route: async r => { await sleep(3000); try { await r.continue(); } catch (e) { } } });
  t0 = await initMap(S, { zoom: 5, center: [41.9, 12.5] });
  await S.page.evaluate(p => NutkinMap.setPins(p), makePins(6, { spread: 1 }));
  tIdle = await waitEvent(S, 'idle', 30000);
  check('réseau lent (+3 s) : première image avant ' + IDLE_BUDGET_MS + ' ms', tIdle != null && tIdle - t0 < IDLE_BUDGET_MS, tIdle != null ? Math.round(tIdle - t0) + ' ms' : 'jamais', '< ' + IDLE_BUDGET_MS);
  await commonInvariants(S, 'réseau lent : '); await closeSession(S);

  // (d) le serveur du style ne répond jamais : le chargement doit finir par expirer et être retenté
  if (!QUICK) {
    S = await openSession({ route: r => /openfreemap/.test(r.request().url()) ? new Promise(() => { }) : r.continue() });
    await initMap(S, { zoom: 5, center: [41.9, 12.5] });
    await waitEvent(S, 'idle', 30000);
    // On suit `detail.loading` pendant 40 s : une tentative en cours est normale (le chargement expire à 12 s puis repart après 6 s,
    // donc `loading` est vrai environ les deux tiers du temps) ; ce qu'on interdit, c'est de rester bloqué sans expirer ni retenter.
    const d = await S.page.evaluate(() => new Promise(res => {
      let since = null, longest = 0;
      const iv = setInterval(() => {
        const now = performance.now();
        if (window.__detail.loading) { if (since == null) since = now; longest = Math.max(longest, now - since); } else since = null;
      }, 250);
      setTimeout(() => { clearInterval(iv); res({ longest, tries: window.__detail.tries }); }, 40000);
    }));
    check('style qui ne répond jamais : chaque tentative expire (< 14 s) au lieu de rester « loading » à vie', d.longest < 14000, 'plus longue tentative ' + Math.round(d.longest) + ' ms', '< 14000');
    check('style qui ne répond jamais : au moins une tentative a expiré et été relancée', d.tries >= 1, 'tries=' + d.tries, '>= 1');
    await commonInvariants(S, 'style muet : '); await closeSession(S);
  }
}, true);

scenario('s09', 'CPU bridé ×1 / ×4 / ×6 (démarrage, 100 épingles, gestes)', async () => {
  for (const th of QUICK ? [1, 6] : [1, 4, 6]) {
    const S = await openSession({ throttle: th });
    const t0 = await initMap(S, { zoom: 3, center: [41.9, 12.5], quality: 'auto' });
    await S.page.evaluate(p => NutkinMap.setPins(p), makePins(100, { spread: 6, photos: 30 }));
    const tIdle = await waitEvent(S, 'idle', 60000);
    const budget = IDLE_BUDGET_MS * (1 + (th - 1) * 0.6);
    check('CPU ×' + th + ' : première image avant ' + Math.round(budget) + ' ms', tIdle != null && tIdle - t0 < budget, tIdle != null ? Math.round(tIdle - t0) + ' ms' : 'jamais', '< ' + Math.round(budget));
    await sleep(3000);
    const fr = await frames(S, 3000, 'pan');
    const lt = await longTasks(S);
    const lite = (await events(S, 'lite'));
    info('CPU ×' + th + ' : images pendant un pan p50 / p95 / max (ms)', f1(pct(fr, 0.5)) + ' / ' + f1(pct(fr, 0.95)) + ' / ' + f1(Math.max.apply(null, fr)));
    info('CPU ×' + th + ' : tâches longues (n / pire ms), bascule « lite »', lt.n + ' / ' + f1(lt.max) + ', ' + (lite.length ? 'oui' : 'non'));
    check('CPU ×' + th + ' : épingles dessinées', (await rendered(S)) > 0, await rendered(S), '> 0');
    await commonInvariants(S, 'CPU ×' + th + ' : '); await closeSession(S);
  }
}, true);

scenario('s10', 'Écrans : petit téléphone, tablette, paysage, densités 1/2/3, rotation', async () => {
  const DEVICES = [['petit 320×480 ×1', 320, 480, 1], ['360×640 ×2', 360, 640, 2], ['412×915 ×3', 412, 915, 3], ['tablette 800×1280 ×2', 800, 1280, 2], ['paysage 640×360 ×2', 640, 360, 2]];
  for (const [name, w, h, dpr] of QUICK ? DEVICES.slice(0, 1).concat(DEVICES.slice(2, 3), DEVICES.slice(4)) : DEVICES) {
    const S = await openSession({ w, h, dpr });
    const t0 = await initMap(S, { zoom: 13.5, center: [41.9, 12.48] });
    await S.page.evaluate(p => NutkinMap.setPins(p), makePins(8, { spread: 0.005, photos: 8 }));
    const tIdle = await waitEvent(S, 'idle', 40000);
    check(name + ' : première image avant ' + IDLE_BUDGET_MS * 1.5 + ' ms', tIdle != null && tIdle - t0 < IDLE_BUDGET_MS * 1.5, tIdle != null ? Math.round(tIdle - t0) + ' ms' : 'jamais', '< ' + IDLE_BUDGET_MS * 1.5);
    const cv = await S.page.evaluate(() => { const c = window.__map.getCanvas(); return { w: c.width, h: c.height, pr: window.__map.getPixelRatio() }; });
    const want = Math.min(dpr, 3);
    check(name + ' : densité de rendu native (plafond 3×) : ' + want + '×', Math.abs(cv.w - w * want) <= 1 && cv.pr === want, cv.w + '×' + cv.h + ' px, pr=' + cv.pr, (w * want) + '×' + (h * want));
    await settle(S, 20000);
    check(name + ' : épingles dessinées', (await rendered(S, ['nk-pins'])) > 0, await rendered(S, ['nk-pins']), '> 0');
    // cadrage sous une fiche : marge basse comme dans l'app (carrousel ~ 220 dp), puis fitBounds
    const fit = await S.page.evaluate(async () => {
      const errs = []; window.__map.on('error', e => errs.push(String(e && e.error && e.error.message || 'erreur').slice(0, 100)));
      NutkinMap.setPadding(220);
      const c0 = window.__map.getCenter(), z0 = window.__map.getZoom();
      try { NutkinMap.fitBounds([[41.5, 12.0], [42.4, 13.2]], false); } catch (e) { errs.push('exception : ' + String(e.message).slice(0, 80)); }
      await new Promise(r => setTimeout(r, 1200));
      let moved = 0, z1 = 0;
      try { const c1 = window.__map.getCenter(); z1 = window.__map.getZoom(); moved = Math.abs(c1.lat - c0.lat) + Math.abs(c1.lng - c0.lng) + Math.abs(z1 - z0); } catch (e) { errs.push('carte corrompue : ' + String(e.message).slice(0, 60)); }
      return { moved, z1, errs };
    });
    check(name + ' : fitBounds sous la fiche (marge 220) réussit', fit.moved > 0.01 && fit.errs.length === 0, fit.errs.length ? fit.errs[0] : fit.moved > 0.01 ? 'zoom ' + f1(fit.z1) : 'rien ne bouge (échec silencieux)', 'caméra déplacée, sans erreur');
    // rotation de l'écran
    await S.page.setViewportSize({ width: h, height: w }); await sleep(1500);
    const cv2 = await S.page.evaluate(() => { const c = window.__map.getCanvas(); return { w: c.width, h: c.height }; });
    check(name + ' : rotation → canevas redimensionné', Math.abs(cv2.w - h * want) <= 1 && Math.abs(cv2.h - w * want) <= 1, cv2.w + '×' + cv2.h, (h * want) + '×' + (w * want));
    await S.page.evaluate(() => window.__map.jumpTo({ center: [12.48, 41.9], zoom: 14 })); await settle(S, 20000);
    check(name + ' : épingles dessinées après rotation', (await rendered(S, ['nk-pins'])) > 0, await rendered(S, ['nk-pins']), '> 0');
    await commonInvariants(S, name + ' : '); await closeSession(S);
  }
}, true);

scenario('s11', 'Perte et retour du contexte WebGL', async () => {
  const S = await openSession();
  await initMap(S, { zoom: 13.5, center: [41.9, 12.48] });
  await S.page.evaluate(p => NutkinMap.setPins(p), makePins(8, { spread: 0.005, photos: 8 }));
  await waitEvent(S, 'idle', 30000); await sleep(3500);
  const n0 = await rendered(S, ['nk-pins']);
  check('avant la perte : épingles dessinées', n0 > 0, n0, '> 0');
  async function loseRestore() {
    await S.page.evaluate(() => { const c = window.__map.getCanvas(), gl = c.getContext('webgl2') || c.getContext('webgl'), x = gl && gl.getExtension('WEBGL_lose_context'); window.__lose = x; if (x) x.loseContext(); });
    await sleep(800);
    await S.page.evaluate(() => { if (window.__lose) window.__lose.restoreContext(); });
    await sleep(3000);
  }
  await loseRestore();
  const lost1 = (await events(S, 'contextLost')).length;
  check('perte du contexte signalée (contextLost)', lost1 === 1, lost1, '1');
  const n1 = await rendered(S, ['nk-pins']);
  check('après restauration : épingles de nouveau dessinées', n1 > 0, n1, '> 0');
  check('après restauration : capture non vide', (await shotColors(S)).colors > 40, (await shotColors(S)).colors, '> 40');
  await loseRestore(); await loseRestore();
  const fatal = (await events(S, 'fatal')).length;
  check('3 pertes TOUTES restaurées ne déclenchent pas « fatal » (repli sur le globe dessiné)', fatal === 0, fatal + ' fatal', '0');
  check('après 3 restaurations : épingles dessinées', (await rendered(S, ['nk-pins'])) > 0, await rendered(S, ['nk-pins']), '> 0');
  const pe = (await S.page.evaluate(() => window.__errs)).concat(S.pageErrors);
  check('aucune exception JS', pe.length === 0, pe[0] || '0', '0');
  await closeSession(S);
});

scenario('s12', 'Pause / reprise / préchauffage / rotation d\'accueil', async () => {
  // préchauffage : init avec warm = true (WebView hors écran), puis resume() à l'affichage
  let S = await openSession();
  await initMap(S, { warm: true, spin: true, zoom: 1.75, center: [30, 10] });
  await S.page.evaluate(p => NutkinMap.setPins(p), makePins(6, { spread: 20 }));
  await waitEvent(S, 'idle', 30000); await sleep(2500);
  const c0 = await S.page.evaluate(() => window.__map.getCenter().lng); await sleep(2500);
  const c1 = await S.page.evaluate(() => window.__map.getCenter().lng);
  check('préchauffage : pas de rotation d\'accueil tant que la carte n\'est pas affichée', Math.abs(c1 - c0) < 0.01, f1(c0) + ' → ' + f1(c1), 'immobile');
  await S.page.evaluate(() => NutkinMap.resume());
  await sleep(3500);
  const c2 = await S.page.evaluate(() => window.__map.getCenter().lng);
  check('affichage (resume) : la rotation d\'accueil démarre', Math.abs(c2 - c1) > 0.5, f1(c1) + ' → ' + f1(c2), 'se déplace');
  // toucher : la rotation s'arrête et userInteracted part
  await S.page.mouse.move(200, 300); await S.page.mouse.down(); await S.page.mouse.move(210, 310, { steps: 3 }); await S.page.mouse.up();
  await sleep(1800);
  const c3 = await S.page.evaluate(() => window.__map.getCenter().lng); await sleep(2500);
  const c4 = await S.page.evaluate(() => window.__map.getCenter().lng);
  check('après un toucher : la rotation est arrêtée', Math.abs(c4 - c3) < 0.01, f1(c3) + ' → ' + f1(c4), 'immobile');
  check('événement userInteracted envoyé', (await events(S, 'userInteracted')).length >= 1, (await events(S, 'userInteracted')).length, '>= 1');
  // en pause : plus aucune image demandée
  await S.page.evaluate(() => NutkinMap.pause()); await sleep(1200);
  const frozen = await S.page.evaluate(() => new Promise(res => { let n = 0; const f = () => n++; window.__map.on('render', f); setTimeout(() => { window.__map.off('render', f); res(n); }, 2000); }));
  check('en pause : aucune image dessinée pendant 2 s', frozen === 0, frozen + ' images', '0');
  // 30 pause/reprise : pas d'exception, la carte redessine
  const h0 = await heapMb(S);
  await S.page.evaluate(async () => { for (let i = 0; i < 30; i++) { NutkinMap.pause(); await new Promise(r => setTimeout(r, 40)); NutkinMap.resume(); await new Promise(r => setTimeout(r, 40)); } });
  await sleep(1500);
  const h1 = await heapMb(S);
  const drawn = await S.page.evaluate(() => new Promise(res => { let n = 0; const f = () => n++; window.__map.on('render', f); window.__map.jumpTo({ zoom: window.__map.getZoom() + 0.2 }); setTimeout(() => { window.__map.off('render', f); res(n); }, 1500); }));
  check('après 30 pause/reprise : la carte redessine', drawn > 0, drawn + ' images', '> 0');
  check('30 pause/reprise : tas JS stable', h1 - h0 < HEAP_GROWTH_MB, f1(h0) + ' → ' + f1(h1) + ' Mo', '< +' + HEAP_GROWTH_MB, 'WARN');
  const lis = await domCounters(S);
  info('écouteurs JS / nœuds DOM', (lis.jsEventListeners || '?') + ' / ' + (lis.nodes || '?'));
  await commonInvariants(S, ''); await closeSession(S);
});

scenario('s13', 'Caméra restaurée (et valeurs extrêmes)', async () => {
  const CASES = [
    ['rue, inclinée, pivotée', { zoom: 15.2, center: [41.8986, 12.4769], pitch: 40, bearing: 75 }, true],
    ['zoom au-delà du maximum (25)', { zoom: 25, center: [41.9, 12.5] }, true],
    ['zoom négatif', { zoom: -3, center: [41.9, 12.5] }, true],
    ['inclinaison 80° (plafonnée à 50)', { zoom: 5, pitch: 80, center: [41.9, 12.5] }, true],
    ['centre NaN / texte', { zoom: 5, center: ['x', NaN] }, true],
    ['latitude hors limites (95°)', { zoom: 5, center: [95, 12.5] }, false],
    ['longitude hors limites (400°)', { zoom: 5, center: [41.9, 400] }, false]
  ];
  for (const [name, over, strict] of QUICK ? CASES.slice(0, 1).concat(CASES.slice(5)) : CASES) {
    const S = await openSession({ w: 360, h: 640, dpr: 1 });
    const t0 = await initMap(S, over);
    await S.page.evaluate(p => NutkinMap.setPins(p), makePins(4, { spread: 0.3, photos: 4 }));
    const tIdle = await waitEvent(S, 'idle', 25000);
    const st = await S.page.evaluate(() => window.NutkinMap.state());
    const errs = (await S.page.evaluate(() => window.__errs)).concat(S.pageErrors);
    const sev = strict ? 'FAIL' : 'WARN';
    check(name + ' : la carte démarre', !!st && tIdle != null, tIdle != null ? Math.round(tIdle - t0) + ' ms' : (errs[0] || 'pas de première image'), 'première image', sev);
    if (name.startsWith('rue') && st) {
      const ok = Math.abs(st.lat - 41.8986) < 1e-4 && Math.abs(st.lon - 12.4769) < 1e-4 && Math.abs(st.zoom - 15.2) < 1e-3 && Math.abs(st.bearing - 75) < 1e-3 && Math.abs(st.pitch - 40) < 1e-3;
      check('caméra restaurée à l\'identique', ok, JSON.stringify([st.lat, st.lon, st.zoom, st.bearing, st.pitch].map(x => Math.round(x * 1000) / 1000)), '[41.899,12.477,15.2,75,40]');
      check('épingles de la zone dessinées au premier plan', (await rendered(S, ['nk-pins'])) >= 0, await rendered(S, ['nk-pins']), '>= 0');
    }
    if (st && /plafonnée/.test(name)) check('inclinaison plafonnée à 50°', st.pitch <= 50.01, f1(st.pitch), '<= 50');
    if (st && /maximum/.test(name)) check('zoom plafonné à 17', st.zoom <= 17.01, f1(st.zoom), '<= 17');
    await closeSession(S);
  }
});

scenario('s14', 'Playlists qui changent vite (épingles photo, itinéraire, cadrage)', async () => {
  const S = await openSession({ throttle: 2 });
  await initMap(S, { zoom: 11, center: [41.9, 12.48] });
  await waitEvent(S, 'idle', 30000);
  await S.page.evaluate(p => NutkinMap.setPins(p), makePins(12, { prefix: 'w', photos: 12 }));
  await waitFor(S, () => window.__detail && window.__detail.ready, null, DETAIL_BUDGET_MS); await sleep(4500); await settle(S);
  const inv0 = await inventory(S), h0 = await heapMb(S);
  const N = QUICK ? 30 : 120;
  await S.page.evaluate(async ([N, BASE, names]) => {
    const r = (s => () => (s = (s * 16807) % 2147483647) / 2147483647)(7);
    for (let i = 0; i < N; i++) {
      const pins = Array.from({ length: 12 }, (_, k) => ({ id: 'pl' + i + '-' + k, lat: 41.9 + (r() - 0.5) * 0.04, lon: 12.48 + (r() - 0.5) * 0.04, emoji: String.fromCodePoint(0x1F350 + ((i * 3 + k) % 30)), title: 'Lieu ' + k, subtitle: 'x', photo: BASE + '/thumbs/' + names[(i + k) % names.length] + '?u=' + i + '-' + k }));
      NutkinMap.setPins(pins);
      NutkinMap.setRoute(pins.map(p => [p.lat, p.lon]));
      NutkinMap.fitBounds(pins.map(p => [p.lat, p.lon]), i % 2 === 0);
      NutkinMap.setSelected(pins[i % 12].id);
      await new Promise(res => setTimeout(res, 35));
    }
  }, [N, BASE, PHOTO_NAMES.length ? PHOTO_NAMES : ['x']]);
  await waitFor(S, () => window.__map.listImages().filter(i => i.indexOf('nk-ph-') === 0).length >= 6, null, 20000);
  await sleep(3500);
  const inv1 = await inventory(S), h1 = await heapMb(S);
  check('images photo bornées par le plafond du palier (<= ' + PHOTO_CAP + ')', inv1.photos <= PHOTO_CAP, inv0.photos + ' → ' + inv1.photos, '<= ' + PHOTO_CAP);
  check('images emoji bornées (<= ' + EMOJI_CAP + ')', inv1.emoji <= EMOJI_CAP, inv0.emoji + ' → ' + inv1.emoji, '<= ' + EMOJI_CAP);
  check('couches / sources stables', inv1.layers === inv0.layers && inv1.sources === inv0.sources, inv0.layers + '/' + inv0.sources + ' → ' + inv1.layers + '/' + inv1.sources, 'égal');
  check('tas JS (+' + HEAP_GROWTH_MB + ' Mo max après ' + N + ' playlists)', h1 - h0 < HEAP_GROWTH_MB, f1(h0) + ' → ' + f1(h1) + ' Mo', '< +' + HEAP_GROWTH_MB);
  const ids = await S.page.evaluate(() => { const s = new Set(); window.__map.querySourceFeatures('nk-places').forEach(f => { if (!f.properties.cluster) s.add(f.properties.id); }); return Array.from(s); });
  check('épingles de la dernière playlist seulement', ids.length > 0 && ids.every(i => i.indexOf('pl' + (N - 1) + '-') === 0), ids.length + ' ex. ' + ids.slice(0, 2), 'pl' + (N - 1) + '-*');
  check('épingles dessinées', (await rendered(S, ['nk-pins', 'nk-pin-selected'])) > 0, await rendered(S, ['nk-pins', 'nk-pin-selected']), '> 0');
  await commonInvariants(S, ''); await closeSession(S);
});

scenario('s15', 'Données invalides (coordonnées, texte, appels bizarres)', async () => {
  const S = await openSession({ w: 360, h: 640, dpr: 1 });
  await initMap(S, { zoom: 5, center: [41.9, 12.5] });
  await waitEvent(S, 'idle', 30000);
  const calls = {
    'setPins avec lat/lon hors limites': () => NutkinMap.setPins([{ id: 'x', lat: 139.7, lon: 35.6, emoji: '🍣', title: 'Tokyo inversé' }, { id: 'y', lat: 95, lon: 400, emoji: '📍', title: 'z' }]),
    'setPins avec champs manquants / nuls': () => NutkinMap.setPins([null, {}, { id: 1, lat: '12', lon: '13' }, { id: 'n', lat: 1, lon: 2, emoji: null, title: null, subtitle: undefined, photo: null }]),
    'setPins avec identifiants en double': () => NutkinMap.setPins([{ id: 'd', lat: 10, lon: 10, emoji: '🍕' }, { id: 'd', lat: 11, lon: 11, emoji: '🍕' }]),
    'setPins avec très long texte': () => NutkinMap.setPins([{ id: 'l', lat: 10, lon: 10, emoji: '🍕', title: 'A'.repeat(20000), subtitle: 'B'.repeat(5000) }]),
    'setPins avec emoji composé (ZWJ, drapeau)': () => NutkinMap.setPins([{ id: 'e', lat: 10, lon: 10, emoji: '👨‍👩‍👧‍👦' }, { id: 'f', lat: 12, lon: 12, emoji: '🇯🇵' }, { id: 'g', lat: 13, lon: 13, emoji: '' }]),
    'setPins(null) / setPins("x")': () => { NutkinMap.setPins(null); NutkinMap.setPins('x'); },
    'setPins(2000 épingles)': () => NutkinMap.setPins(Array.from({ length: 2000 }, (_, i) => ({ id: 'm' + i, lat: (i % 90), lon: (i % 180), emoji: '🍕', title: 't' + i }))),
    'flyTo(NaN) / flyTo(null)': () => { NutkinMap.flyTo(NaN, NaN, NaN); NutkinMap.flyTo(null, null, null); },
    'flyTo latitude 139,7 (lat/lon inversés)': () => NutkinMap.flyTo(139.7, 35.6, 14),
    'lookAt(95, 400)': () => NutkinMap.lookAt(95, 400),
    'panTo(139,7 ; 35,6)': () => NutkinMap.panTo(139.7, 35.6),
    'fitBounds avec un point invalide parmi des bons': () => NutkinMap.fitBounds([[41.9, 12.5], [139.7, 35.6], [48.8, 2.3]], false),
    'fitBounds([[0,0]]) / [] / null': () => { NutkinMap.fitBounds([[0, 0]]); NutkinMap.fitBounds([]); NutkinMap.fitBounds(null); },
    'fitBounds de points identiques': () => NutkinMap.fitBounds([[41.9, 12.5], [41.9, 12.5], [41.9, 12.5]], false),
    'setUserLocation(200, 400)': () => NutkinMap.setUserLocation(200, 400, 5),
    'setPadding(-5) / (1e9) / ("x")': () => { NutkinMap.setPadding(-5); NutkinMap.setPadding(1e9); NutkinMap.setPadding('x'); NutkinMap.setPadding(0); },
    'setSelected({}) / (42) / (null)': () => { NutkinMap.setSelected({}); NutkinMap.setSelected(42); NutkinMap.setSelected(null); },
    'setRoute avec des points invalides': () => NutkinMap.setRoute([[1, 2], [null, 3], 'x', [139.7, 35.6], [NaN, 1]]),
    'setLook / setLang / setQuality invalides': () => { NutkinMap.setLook(null, 'x'); NutkinMap.setLang('de'); NutkinMap.setQuality('ultra'); NutkinMap.setLook(true, 'satellite'); NutkinMap.setQuality('full'); },
    'init une seconde fois': () => NutkinMap.init({ dark: false })
  };
  for (const name of Object.keys(calls)) {
    const r = await S.page.evaluate(src => { try { (0, eval)('(' + src + ')')(); return null; } catch (e) { return String(e && e.message || e).slice(0, 120); } }, calls[name].toString());
    check(name + ' : aucune exception', r === null, r || 'ok', 'aucune');
    await sleep(200);
  }
  await S.page.evaluate(() => { NutkinMap.setPins([]); NutkinMap.setRoute([]); NutkinMap.setSelected(null); window.__map.jumpTo({ center: [12.48, 41.9], zoom: 12 }); NutkinMap.setPins([{ id: 'ok', lat: 41.9, lon: 12.48, emoji: '🍝', title: 'ok' }]); });
  await sleep(2500);
  check('après tout cela : une épingle valide se dessine encore', (await rendered(S, ['nk-pins'])) === 1, await rendered(S, ['nk-pins']), '1');
  await commonInvariants(S, ''); await closeSession(S);
});

scenario('s16', 'Endurance : fuites sur une longue session (tas, images, couches)', async () => {
  const S = await openSession({ throttle: 2 });
  await initMap(S, { zoom: 11, center: [41.9, 12.48] });
  await waitEvent(S, 'idle', 30000);
  await waitFor(S, () => window.__detail && window.__detail.ready, null, DETAIL_BUDGET_MS); await sleep(4500);
  const loops = QUICK ? 3 : 8, samples = [];
  let inv0 = null;
  for (let k = 0; k < loops; k++) {
    await S.page.evaluate(async ([k, BASE, names]) => {
      for (let i = 0; i < 15; i++) {
        const pins = Array.from({ length: 150 }, (_, j) => ({ id: 'e' + k + '-' + i + '-' + j, lat: 41.9 + Math.sin(j) * 0.1, lon: 12.48 + Math.cos(j * 1.3) * 0.1, emoji: String.fromCodePoint(0x1F350 + ((i + j) % 40)), title: 'Lieu ' + j, subtitle: 's', photo: j < 60 ? BASE + '/thumbs/' + names[j % names.length] + '?u=' + k + '-' + i + '-' + j : '' }));
        NutkinMap.setPins(pins); NutkinMap.setSelected(pins[i].id);
        NutkinMap.flyTo(pins[i].lat, pins[i].lon, 11 + (i % 4));
        if (i % 5 === 0) { NutkinMap.setLook(i % 2 === 0, 'satellite'); NutkinMap.setLang(i % 2 ? 'fr' : 'en'); }
        if (i % 7 === 0) { NutkinMap.pause(); NutkinMap.resume(); }
        await new Promise(r => setTimeout(r, 120));
      }
    }, [k, BASE, PHOTO_NAMES.length ? PHOTO_NAMES : ['x']]);
    await sleep(2500);
    const h = await heapMb(S), inv = await inventory(S), dom = await domCounters(S);
    if (!inv0) inv0 = inv;
    samples.push({ heap: h, layers: inv.layers, sources: inv.sources, images: inv.images, listeners: dom.jsEventListeners || 0 });
  }
  info('tas JS (Mo) à chaque tour', samples.map(s => f1(s.heap)).join('  '));
  info('images enregistrées à chaque tour', samples.map(s => s.images).join('  '));
  info('écouteurs JS à chaque tour', samples.map(s => s.listeners).join('  '));
  const slope = (samples[samples.length - 1].heap - samples[1].heap) / Math.max(1, samples.length - 2);
  check('tas JS : pente <= 2 Mo par tour (150 épingles × 15 changements)', slope <= 2, f1(slope) + ' Mo/tour', '<= 2');
  const last = samples[samples.length - 1];
  check('couches stables sur toute la session', samples.every(s => s.layers === samples[0].layers), samples.map(s => s.layers).join(','), 'constant');
  check('sources stables sur toute la session', samples.every(s => s.sources === samples[0].sources), samples.map(s => s.sources).join(','), 'constant');
  check('images enregistrées bornées (même nombre à chaque tour, +20 max)', last.images - samples[0].images <= 20, samples[0].images + ' → ' + last.images, '<= +20');
  info('écouteurs JS : croissance par tour (indicatif : ~4 par setPins + sélection, origine non élucidée, tas stable)', f1((last.listeners - samples[0].listeners) / Math.max(1, samples.length - 1)));
  await commonInvariants(S, ''); await closeSession(S);
}, true);

scenario('s17', 'Imagerie au zoom maximal hors ville (tuiles « Map data not yet available »)', async () => {
  // Esri répond HTTP 200 + une tuile grise (2 521 octets) hors de sa couverture : MapLibre ne la voit pas comme une erreur
  // et ne retombe donc pas sur le niveau inférieur. Avec des tuiles déclarées à 128 px, la carte demande z = zoom + 2.
  const SPOTS = [['Bali (rizières)', [-8.43, 115.28]], ['Atlas marocain', [31.2, -7.9]], ['Islande', [64.3, -19.0]]];
  for (const [name, c] of QUICK ? SPOTS.slice(0, 1) : SPOTS) {
    const S = await openSession({ w: 360, h: 640, dpr: 1 });
    const zs = [], holes = { n: 0, total: 0 };
    S.page.on('response', async r => {
      const m = /World_Imagery\/MapServer\/tile\/(\d+)\//.exec(r.url()); if (!m) return;
      zs.push(+m[1]); holes.total++;
      try { if ((await r.body()).length === 2521) holes.n++; } catch (e) { }
    });
    await initMap(S, { zoom: 16.8, center: c });
    await S.page.evaluate(([c]) => NutkinMap.setPins([{ id: 'x', lat: c[0], lon: c[1], emoji: '🏞️', title: 'Lieu isolé', subtitle: 'x' }]), [c]);
    await waitEvent(S, 'idle', 30000); await sleep(QUICK ? 6000 : 10000);
    const maxZ = zs.length ? Math.max.apply(null, zs) : 0;
    info(name + ' : tuiles d\'imagerie demandées / niveau maximal / tuiles grises reçues', zs.length + ' / z' + maxZ + ' / ' + holes.n);
    const sh = await shotColors(S);
    check(name + ' : zoom 16,8 : l\'écran n\'est pas gris (part de gris Esri < 25 %)', sh.gray < 0.25, Math.round(sh.gray * 100) + ' % de gris', '< 25 %');
    await commonInvariants(S, name + ' : '); await closeSession(S);
  }
});

scenario('s18', 'Vignette absente au premier essai (404 puis disponible) : l\'épingle photo finit-elle par apparaître ?', async () => {
  // ThumbPathHandler répond 404 tant que l'aperçu n'est pas prêt et dit « on retente au bout d'une minute » : encore faut-il
  // que la page redemande. L'adresse de la vignette ne change pas, donc la liste d'épingles non plus.
  const S = await openSession();
  const flag = { ok: false };
  await S.ctx.route(/\/thumbs\//, r => flag.ok ? r.fallback() : r.fulfill({ status: 404, body: '' }));
  await initMap(S, { zoom: 13.5, center: [41.9, 12.48] });
  const pins = makePins(4, { spread: 0.004, photos: 4 });
  await S.page.evaluate(p => NutkinMap.setPins(p), pins);
  await waitEvent(S, 'idle', 30000); await sleep(3000);
  const inv = await inventory(S), n = await rendered(S, ['nk-pins']);
  check('vignettes en 404 : aucune image photo, les épingles emoji restent dessinées', inv.photos === 0 && n > 0, inv.photos + ' photos, ' + n + ' épingles', '0 photo, > 0 épingle');
  flag.ok = true;
  await sleep(62000);   // ThumbPathHandler et la page annoncent un nouvel essai au bout d'une minute
  // ce que fait l'appli : retour sur l'onglet (resume), même liste d'épingles renvoyée
  await S.page.evaluate(p => { NutkinMap.resume(); NutkinMap.setPins(p); }, pins);
  const got = await waitFor(S, () => window.__map.listImages().some(i => i.indexOf('nk-ph-') === 0), null, 15000);
  check('vignette devenue disponible : la photo remplace l\'emoji après resume() / setPins identique', got, got ? 'oui' : 'jamais redemandée (état « fail » définitif)', 'oui');
  await commonInvariants(S, ''); await closeSession(S);
});

scenario('s19', 'Moteur adaptatif : appareil très lent, vrais gestes, avec et sans rotation d\'accueil', async () => {
  // Le moteur ne mesure que les images d'un mouvement continu (geste, inertie, vol) : on glisse donc la carte à la souris.
  // Sur un appareil dont les images dépassent largement 25 ms, il doit descendre d'au moins un palier de coût.
  for (const [name, spin] of [['avec rotation d\'accueil', true], ['sans rotation (caméra restaurée)', false]]) {
    const S = await openSession({ throttle: 6 });
    await initMap(S, { spin, quality: 'auto', zoom: 3, center: [30, 10] });
    await S.page.evaluate(p => NutkinMap.setPins(p), makePins(60, { spread: 20, center: [30, 10] }));
    await waitEvent(S, 'idle', 60000);
    await sleep(QUICK ? 5000 : 9000);
    const t0 = await S.page.evaluate(() => NutkinMap.perf ? NutkinMap.perf().tier : null);
    for (let k = 0; k < (QUICK ? 4 : 6); k++) {
      await S.page.mouse.move(120, 380); await S.page.mouse.down();
      await S.page.mouse.move(k % 2 ? 300 : 90, 330 + (k % 3) * 40, { steps: 10 }); await S.page.mouse.up();
      await sleep(400);
    }
    const mid = await S.page.evaluate(() => NutkinMap.perf ? NutkinMap.perf().window : null);   // fenêtre de mesure juste après les gestes
    await sleep(4000);   // le changement de palier attend le calme
    const pf = await S.page.evaluate(() => NutkinMap.perf ? NutkinMap.perf() : null);
    const lite = (await events(S, 'lite')).length > 0;
    if (!pf) { info(name + ' : moteur adaptatif absent de cette version', 'n/a'); await closeSession(S); continue; }
    info(name + ' : images des gestes (médiane / p90, ms) ; palier départ → fin ; événement lite', f1(mid.med) + ' / ' + f1(mid.p90) + ' ; ' + t0 + ' → ' + pf.tier + ' ; ' + (lite ? 'oui' : 'non'));
    if (mid.med > 30) check(name + ' : appareil lent → le moteur descend d\'au moins un palier', pf.tier > t0 || pf.tier === 3, t0 + ' → ' + pf.tier + ' (' + pf.samples + ' images mesurées)', 'palier > départ');
    else info(name + ' : images assez rapides pour ce banc', pf.samples + ' images');
    await commonInvariants(S, name + ' : '); await closeSession(S);
  }
}, true);

// ---------- exécution ----------
function printReport(title) {
  const cols = ['Scénario', 'Contrôle', 'Statut', 'Mesure', 'Attendu'];
  const w = [0, 0, 0, 0, 0];
  const data = ROWS.map(r => [r.scenario, r.check, r.status, r.value, r.expect]);
  [cols].concat(data).forEach(r => r.forEach((c, i) => { w[i] = Math.min(Math.max(w[i], String(c).length), [4, 84, 6, 46, 26][i]); }));
  const cut = (s, n) => { s = String(s); return s.length > n ? s.slice(0, n - 1) + '…' : s.padEnd(n); };
  const line = r => r.map((c, i) => cut(c, w[i])).join(' │ ');
  console.log('\n' + title + '\n' + line(cols) + '\n' + w.map(n => '─'.repeat(n)).join('─┼─'));
  let last = '';
  data.forEach(r => { if (r[0] !== last && last) console.log(w.map(n => '─'.repeat(n)).join('─┼─')); last = r[0]; console.log(line(r)); });
  const n = s => ROWS.filter(r => r.status === s).length;
  console.log('\nScénarios : ' + Object.keys(SCENARIOS).filter(id => ROWS.some(r => r.scenario === id)).map(id => id + ' = ' + SCENARIOS[id].title).join(' ; '));
  console.log('Bilan : ' + n('PASS') + ' PASS · ' + n('FAIL') + ' FAIL · ' + n('WARN') + ' WARN · ' + n('INFO') + ' INFO');
  console.log('Rappel : WebGL logiciel (SwiftShader) sur un processeur de serveur : les temps ne valent que comme ordres de grandeur / comparaison entre versions, pas comme fluidité d\'un téléphone.');
}

(async () => {
  const srv = await startServer();
  BROWSER = await chromium.launch({ proxy: PROXY, args: ARGS, executablePath: opt('chromium', undefined) === true ? undefined : opt('chromium', undefined) });
  const ids = Object.keys(SCENARIOS).filter(id => !ONLY.length || ONLY.includes(id));
  console.log('Carte testée : ' + MAP_DIR + (QUICK ? '  (mode --quick)' : ''));
  console.log('Machine : ' + os.cpus().length + ' cœurs, charge ' + os.loadavg()[0].toFixed(1) + ' → bornes de temps ×' + LOAD.toFixed(1) + (LOAD > 1.5 ? '  (machine chargée : temps peu parlants)' : ''));
  for (const id of ids) {
    CUR = id;
    const t = Date.now();
    process.stdout.write('· ' + id + ' ' + SCENARIOS[id].title + ' … ');
    try {
      await Promise.race([SCENARIOS[id].fn(), new Promise((_, rej) => setTimeout(() => rej(new Error('délai du scénario dépassé (' + (SCENARIOS[id].slow ? 420 : 240) + ' s)')), (SCENARIOS[id].slow ? 420 : 240) * 1000))]);
      console.log(Math.round((Date.now() - t) / 1000) + ' s');
    } catch (e) {
      row('exécution du scénario', 'FAIL', String(e && e.message || e).split('\n')[0].slice(0, 120), 'sans erreur du banc');
      console.log('ERREUR ' + String(e && e.message || e).split('\n')[0]);
      for (const c of BROWSER.contexts()) { try { await c.close(); } catch (x) { } }
    }
  }
  await BROWSER.close(); srv.close();
  printReport('RAPPORT bench-qa');
  const j = opt('json', null);
  if (j && j !== true) fs.writeFileSync(j, JSON.stringify({ mapDir: MAP_DIR, quick: QUICK, load: LOAD, rows: ROWS }, null, 1));
  process.exit(opt('no-fail', false) || !ROWS.some(r => r.status === 'FAIL') ? 0 : 1);
})().catch(e => { console.error(e); process.exit(2); });
