#!/usr/bin/env node
/*
 * Banc d'essai de fluidité de la carte (Playwright + Chromium sans écran, WebGL logiciel SwiftShader).
 *
 *   node tools/map-harness/bench.js [--throttle 1,4,6] [--quality auto|lite|full] [--assets <dossier map>]
 *                                   [--net cache|live|none] [--cache <dossier>] [--scenario full|quick]
 *                                   [--viewport 393x852] [--dpr 2] [--label nom] [--json sortie.json] [--keep-tier]
 *
 * Scénario joué à chaque ralentissement CPU (CDP Emulation.setCPUThrottlingRate : 1 = machine du banc, 4 = téléphone
 * moyen, 6 = entrée de gamme) : globe + rotation d'accueil, vol vers une ville, pan au doigt (avec inertie), rotation
 * et inclinaison à deux doigts, pincement, sélection de 8 épingles (par l'API puis au toucher), 60 épingles photo,
 * changement de playlist (nouvelles épingles + itinéraire + cadrage).
 * Rapport par phase : durée entre deux images dessinées (médiane, p95, nombre > 33 ms et > 50 ms), coût JS d'une
 * image, tâches longues (> 50 ms) ; puis la latence des sélections (ms et nombre d'images avant l'épingle choisie à
 * l'écran) et le palier atteint par le moteur adaptatif (state().tier / perf()).
 *
 * ATTENTION : le rendu est logiciel (SwiftShader) et le CPU n'est ralenti que sur le fil principal de la page. Les
 * chiffres sont RELATIFS : ils comparent deux versions du code entre elles (même machine, même réseau rejoué), ils ne
 * prédisent pas les ms d'un vrai GPU de téléphone. Le réseau est mis en cache disque à la première exécution (--net cache) :
 * les suivantes rejouent les mêmes tuiles, sans internet, de façon reproductible. Les vignettes sont les 7 photos du dépôt.
 */
'use strict';
const { chromium } = require('playwright');
const http = require('http'), fs = require('fs'), path = require('path'), crypto = require('crypto');

const ROOT = path.resolve(__dirname, '..', '..');

// ---------- arguments ----------
const argv = process.argv.slice(2);
function opt(name, def) { const i = argv.indexOf('--' + name); return i >= 0 && i + 1 < argv.length && !argv[i + 1].startsWith('--') ? argv[i + 1] : (i >= 0 ? true : def); }
const A = {
  throttle: String(opt('throttle', '1,4,6')).split(',').map(Number),
  quality: opt('quality', 'auto'),
  assets: path.resolve(opt('assets', path.join(ROOT, 'app/src/main/assets/map'))),
  net: opt('net', 'cache'),
  cache: path.resolve(opt('cache', path.join(__dirname, '.bench-cache'))),
  scenario: opt('scenario', 'full'),
  viewport: String(opt('viewport', '393x852')).split('x').map(Number),
  dpr: Number(opt('dpr', 2)),
  label: opt('label', ''),
  json: opt('json', ''),
  hw: opt('hw', ''),             // JSON : profil matériel simulé { cores, memory, dpr, w, h } (voir page.addInitScript)
  settle: Number(opt('settle', 0)),   // secondes d'usage avant de mesurer (laisse le moteur se régler)
  fade: opt('fade', ''),              // essai : durée de fondu des étiquettes (map._fadeDuration, ms) ; vide = valeur de la page
  tier: opt('tier', ''),              // essai : fige le moteur adaptatif sur ce palier (0-3) une fois la carte dessinée ; vide = moteur libre
};
const QUICK = A.scenario === 'quick';
const THUMBS = path.join(ROOT, 'app/src/main/res/drawable-nodpi');
const SAT = 'https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}';
const STYLE = 'https://tiles.openfreemap.org/styles/liberty';
const PROXY = process.env.HTTPS_PROXY ? { server: process.env.HTTPS_PROXY, bypass: 'localhost,127.0.0.1' } : undefined;

// ---------- données ----------
const EMOJIS = ['🍝', '☕', '🏛️', '🍷', '🍕', '🥐', '🍜', '🌳', '🍔', '🌄'];
function rnd(seed) { let s = seed >>> 0; return function () { s = (s * 1664525 + 1013904223) >>> 0; return s / 4294967296; }; }
/** 60 épingles photo : 44 dans Rome (rue par rue), 16 dans d'autres villes d'Italie. */
function makePins(tag, seed, center) {
  const r = rnd(seed), pins = [];
  for (let i = 0; i < 60; i++) {
    const near = i < 44;
    const lat = near ? center[0] + (r() - 0.5) * 0.06 : 38 + r() * 7, lon = near ? center[1] + (r() - 0.5) * 0.08 : 8 + r() * 6;
    pins.push({ id: tag + i, lat: lat, lon: lon, emoji: EMOJIS[i % EMOJIS.length], title: 'Lieu ' + tag + i, subtitle: 'Catégorie', photo: '__T__/thumbs/' + ((i + seed) % 7) });
  }
  return pins;
}

// ---------- serveur local + réseau rejoué ----------
function serve() {
  return new Promise(function (res) {
    const files = fs.existsSync(THUMBS) ? fs.readdirSync(THUMBS).filter(function (f) { return /^nk_photo_.*\.webp$/.test(f); }).sort() : [];
    const srv = http.createServer(function (q, r) {
      const u = decodeURIComponent(q.url.split('?')[0]);
      let f;
      if (u.indexOf('/thumbs/') === 0 && files.length) f = path.join(THUMBS, files[Number(u.slice(8)) % files.length]);
      else f = path.join(A.assets, u === '/' ? 'map.html' : u);
      if (f.indexOf(u.indexOf('/thumbs/') === 0 ? THUMBS : A.assets) !== 0) { r.writeHead(403); return r.end(); }
      fs.readFile(f, function (e, d) {
        if (e) { r.writeHead(404); return r.end(); }
        const ext = path.extname(f);
        r.writeHead(200, { 'content-type': { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css', '.json': 'application/json', '.geojson': 'application/json', '.webp': 'image/webp', '.pbf': 'application/x-protobuf' }[ext] || 'application/octet-stream', 'cache-control': 'no-store' });
        r.end(d);
      });
    }).listen(0, '127.0.0.1', function () { res(srv); });
  });
}
async function routeNet(ctx, origin, stats) {
  fs.mkdirSync(A.cache, { recursive: true });
  await ctx.route('**/*', async function (route) {
    const url = route.request().url();
    if (url.indexOf(origin) === 0 || url.indexOf('data:') === 0 || url.indexOf('blob:') === 0) return route.continue();
    if (A.net === 'live') { stats.live++; return route.continue(); }
    const key = path.join(A.cache, crypto.createHash('sha1').update(url).digest('hex'));
    try {
      if (fs.existsSync(key + '.bin')) {
        const meta = JSON.parse(fs.readFileSync(key + '.json', 'utf8'));
        stats.hit++;
        return route.fulfill({ status: meta.status, headers: Object.assign({}, meta.headers, { 'access-control-allow-origin': '*' }), body: fs.readFileSync(key + '.bin') });
      }
      if (A.net === 'none') { stats.miss++; return route.fulfill({ status: 404, body: '' }); }
      const resp = await route.fetch();
      const body = await resp.body();
      const h = resp.headers();
      fs.writeFileSync(key + '.bin', body);
      fs.writeFileSync(key + '.json', JSON.stringify({ url: url, status: resp.status(), headers: { 'content-type': h['content-type'] || 'application/octet-stream' } }));
      stats.fetched++;
      return route.fulfill({ response: resp, body: body, headers: Object.assign({}, h, { 'access-control-allow-origin': '*' }) });
    } catch (e) { stats.err++; return route.abort(); }
  });
}

// ---------- injecté dans la page ----------
const BRIDGE = `
window.__events = [];
window.NutkinBridge = { onEvent: function (s) { var e = JSON.parse(s); e.t = performance.now(); window.__events.push(e); } };
window.__phase = 'boot';
window.__R = { frames: [], long: [] };
try { new PerformanceObserver(function (l) { l.getEntries().forEach(function (e) { window.__R.long.push({ phase: window.__phase, start: e.startTime, dur: e.duration }); }); }).observe({ entryTypes: ['longtask'] }); } catch (e) { }
window.__hook = function () {
  var P = maplibregl.Map.prototype, R = P._render;
  P._render = function () { var t = performance.now(); var out = R.apply(this, arguments); window.__R.frames.push({ phase: window.__phase, t: t, dur: performance.now() - t }); return out; };
};
window.__selLatency = function (id, timeout) {
  return new Promise(function (res) {
    var t0 = performance.now(), n = 0, f0 = window.__R.frames.length;
    NutkinMap.setSelected(id);
    (function f() {
      n++;
      var hit = false;
      try { hit = window.__map.queryRenderedFeatures({ layers: ['nk-pin-selected'] }).some(function (x) { return x.properties.id === id; }); } catch (e) { }
      if (hit) res({ ms: performance.now() - t0, frames: window.__R.frames.length - f0 });
      else if (performance.now() - t0 > (timeout || 2000)) res({ ms: null, frames: window.__R.frames.length - f0 });
      else requestAnimationFrame(f);
    })();
  });
};
window.__pinsVisible = function (prefix) {
  try { return window.__map.queryRenderedFeatures({ layers: ['nk-pins', 'nk-clusters'] }).filter(function (x) { return x.properties.cluster || String(x.properties.id).indexOf(prefix) === 0; }).length; } catch (e) { return -1; }
};
`;

// ---------- outils ----------
function pct(a, p) { if (!a.length) return null; const s = a.slice().sort(function (x, y) { return x - y; }); return s[Math.min(s.length - 1, Math.floor(p * s.length))]; }
const r1 = function (x) { return x == null ? null : Math.round(x * 10) / 10; };
const sleep = function (ms) { return new Promise(function (r) { setTimeout(r, ms); }); };

function phaseStats(frames, long, phase, tasks) {
  const fr = frames.filter(function (f) { return f.phase === phase; });
  const iv = [];
  for (let i = 1; i < fr.length; i++) { const d = fr[i].t - fr[i - 1].t; if (d < 500) iv.push(d); }
  const dur = fr.map(function (f) { return f.dur; });
  const lg = long.filter(function (l) { return l.phase === phase; });
  return {
    frames: fr.length, med: r1(pct(iv, 0.5)), p95: r1(pct(iv, 0.95)), over33: iv.filter(function (x) { return x > 33.4; }).length, over50: iv.filter(function (x) { return x > 50; }).length,
    jsMed: r1(pct(dur, 0.5)), jsP95: r1(pct(dur, 0.95)), long: lg.length, longMax: lg.length ? Math.round(Math.max.apply(null, lg.map(function (l) { return l.dur; }))) : 0,
    taskMs: tasks && tasks[phase] != null ? Math.round(tasks[phase]) : null
  };
}

// gestes tactiles par CDP
async function touch(cdp, type, pts) { await cdp.send('Input.dispatchTouchEvent', { type: type, touchPoints: pts.map(function (p, i) { return { x: p[0], y: p[1], id: i, radiusX: 4, radiusY: 4, force: 1 }; }) }); }
async function drag(cdp, x0, y0, x1, y1, steps, dt) {
  await touch(cdp, 'touchStart', [[x0, y0]]);
  for (let i = 1; i <= steps; i++) { await touch(cdp, 'touchMove', [[x0 + (x1 - x0) * i / steps, y0 + (y1 - y0) * i / steps]]); await sleep(dt); }
  await touch(cdp, 'touchEnd', []);
}
async function twoFingers(cdp, fn, steps, dt) {
  await touch(cdp, 'touchStart', fn(0));
  for (let i = 1; i <= steps; i++) { await touch(cdp, 'touchMove', fn(i / steps)); await sleep(dt); }
  await touch(cdp, 'touchEnd', []);
}

async function runOne(browser, srv, throttle) {
  const port = srv.address().port, origin = 'http://127.0.0.1:' + port;
  const [W, H] = A.viewport;
  const ctx = await browser.newContext({ viewport: { width: W, height: H }, deviceScaleFactor: A.dpr, hasTouch: true, isMobile: true, ignoreHTTPSErrors: true });
  const netStats = { hit: 0, fetched: 0, miss: 0, live: 0, err: 0 };
  if (A.net !== 'live') await routeNet(ctx, origin, netStats);
  const pg = await ctx.newPage();
  const errs = [];
  pg.on('pageerror', function (e) { errs.push(String(e.message).slice(0, 160)); });
  const cdp = await ctx.newCDPSession(pg);
  await cdp.send('Performance.enable');
  await cdp.send('Emulation.setCPUThrottlingRate', { rate: throttle });
  if (A.hw) await pg.addInitScript('(' + function (hw) {
    // profil matériel simulé : lu par le moteur adaptatif (hardwareConcurrency, deviceMemory)
    if (hw.cores) Object.defineProperty(navigator, 'hardwareConcurrency', { get: function () { return hw.cores; } });
    if (hw.memory) Object.defineProperty(navigator, 'deviceMemory', { get: function () { return hw.memory; } });
  } + ')(' + A.hw + ')');
  await pg.addInitScript(BRIDGE);
  await pg.goto(origin + '/map.html');
  await pg.evaluate('window.__hook()');

  const taskTotals = {};
  let lastTask = null;
  async function taskNow() { const m = await cdp.send('Performance.getMetrics'); const o = {}; m.metrics.forEach(function (x) { o[x.name] = x.value; }); return o.TaskDuration * 1000; }
  async function phase(name, fn) {
    await pg.evaluate('window.__phase = ' + JSON.stringify(name));
    const t0 = await taskNow();
    await fn();
    taskTotals[name] = (await taskNow()) - t0;
  }
  async function until(js, ms) {
    const t0 = Date.now();
    while (Date.now() - t0 < ms) { if (await pg.evaluate(js)) return true; await sleep(100); }
    return false;
  }
  const idleMap = '(function(){ var m = window.__map; return !!m && !m.isMoving() && m.loaded(); })()';

  const pinsA = makePins('a', 7, [41.8986, 12.4769]).map(function (p) { p.photo = p.photo.replace('__T__', origin); return p; });
  const pinsB = makePins('b', 31, [41.9028, 12.4964]).map(function (p) { p.photo = p.photo.replace('__T__', origin); return p; });
  const init = { styles: { light: STYLE, dark: '' }, satellite: SAT, dark: true, mode: 'satellite', spin: true, center: [30, 10], zoom: 1.75, pitch: 20, bearing: 0, quality: A.quality, lang: 'fr' };
  const report = { throttle: throttle, label: A.label, quality: A.quality, phases: {}, net: netStats };

  // ---- démarrage ----
  const tStart = Date.now();
  await pg.evaluate(function (o) { NutkinMap.init(o); }, init);
  await pg.evaluate(function (p) { NutkinMap.setPins(p); }, pinsA);
  const gotIdle = await until("window.__events.some(function(e){return e.type==='idle'})", 60000);
  report.idleMs = gotIdle ? await pg.evaluate("window.__events.filter(function(e){return e.type==='idle'})[0].ms") : null;
  report.bootMs = Date.now() - tStart;
  if (A.fade !== '') await pg.evaluate('window.__map._fadeDuration = ' + Number(A.fade));
  if (A.tier !== '') await pg.evaluate('NutkinMap._tier(' + Number(A.tier) + ')');

  await phase('globe', async function () { await sleep(5000); });
  await until("window.__events.some(function(e){return e.type==='detail'})", 45000);
  await sleep(1500);
  if (A.settle) { await phase('usage', async function () {
    // usage préalable (laisse le moteur adaptatif se régler) : allers-retours globe / ville
    const end = Date.now() + A.settle * 1000;
    while (Date.now() < end) {
      await pg.evaluate("NutkinMap.flyTo(41.8986, 12.4769, 13)"); await sleep(3500);
      await drag(cdp, W * 0.7, H * 0.5, W * 0.3, H * 0.5, 24, 16); await sleep(700);
      await pg.evaluate("NutkinMap.flyTo(35, 10, 2)"); await sleep(3500);
    }
  }); await sleep(1500); }

  // ---- vol vers la ville ----
  await phase('zoom', async function () {
    await pg.evaluate("NutkinMap.flyTo(41.8986, 12.4769, 14)");
    await sleep(400);
    await until("window.__map && !window.__map.isMoving()", 30000);
    await sleep(300);
  });
  await until(idleMap, 20000);
  await sleep(1500);   // les photos arrivent

  // ---- pan au doigt ----
  await phase('pan', async function () {
    for (let k = 0; k < 6; k++) {
      const dir = k % 2 ? -1 : 1;
      await drag(cdp, W * (0.5 - 0.25 * dir), H * 0.5, W * (0.5 + 0.25 * dir), H * (0.5 + 0.05 * dir), 24, 16);
      await sleep(900);   // inertie
    }
  });
  await sleep(1200);

  // ---- rotation puis inclinaison à deux doigts ----
  if (!QUICK) await phase('rotate', async function () {
    const cx = W / 2, cy = H / 2, rad = 90;
    for (const a of [Math.PI / 2, -Math.PI / 2]) {
      await twoFingers(cdp, function (t) { const an = a * t; return [[cx - rad * Math.cos(an), cy - rad * Math.sin(an)], [cx + rad * Math.cos(an), cy + rad * Math.sin(an)]]; }, 36, 16);
      await sleep(500);
    }
  });
  if (!QUICK) await phase('tilt', async function () {
    const cx = W / 2, cy = H / 2;
    await twoFingers(cdp, function (t) { const dy = -160 * t; return [[cx - 70, cy + dy + 60], [cx + 70, cy + dy + 60]]; }, 30, 16);
    await sleep(700);
    await twoFingers(cdp, function (t) { const dy = 160 * t; return [[cx - 70, cy + dy - 100], [cx + 70, cy + dy - 100]]; }, 30, 16);
    await sleep(700);
  });
  await sleep(800);

  // ---- pincement ----
  if (!QUICK) await phase('pinch', async function () {
    const cx = W / 2, cy = H / 2;
    await twoFingers(cdp, function (t) { const d = 40 + 130 * t; return [[cx - d, cy], [cx + d, cy]]; }, 30, 16);
    await sleep(700);
    await twoFingers(cdp, function (t) { const d = 170 - 130 * t; return [[cx - d, cy], [cx + d, cy]]; }, 30, 16);
    await sleep(900);
  });

  // ---- sélection d'épingles ----
  const sel = { api: [], tap: [] };
  await pg.evaluate("NutkinMap.flyTo(41.8986, 12.4769, 15.2)");
  await sleep(500); await until("window.__map && !window.__map.isMoving()", 20000); await sleep(1800);
  await phase('select', async function () {
    const vis = await pg.evaluate("(function(){ var m = window.__map; var q = m.queryRenderedFeatures({ layers: ['nk-pins'] }); var o = {}; q.forEach(function(f){ o[f.properties.id] = 1; }); return Object.keys(o); })()");
    const ids = vis.slice(0, QUICK ? 4 : 8);
    report.selectablePins = vis.length;
    for (const id of ids) {
      sel.api.push(await pg.evaluate(function (i) { return window.__selLatency(i, 2500); }, id));
      await sleep(500);
    }
    await pg.evaluate("NutkinMap.setSelected(null)"); await sleep(400);
    // au toucher : la durée entre le doigt posé et l'évènement « select » reçu par Kotlin
    for (const id of ids.slice(0, 8)) {
      const pt = await pg.evaluate(function (i) { var m = window.__map; var f = m.queryRenderedFeatures({ layers: ['nk-pins'] }).filter(function (x) { return x.properties.id === i; })[0]; if (!f) return null; var p = m.project(f.geometry.coordinates); return [p.x, p.y - 20]; }, id);
      if (!pt || pt[0] < 10 || pt[0] > W - 10 || pt[1] < 60 || pt[1] > H - 60) continue;
      const mark = await pg.evaluate("(function(){ window.__tapT = performance.now(); window.__events.length = window.__events.length; return window.__events.length; })()");
      await touch(cdp, 'touchStart', [pt]); await sleep(40); await touch(cdp, 'touchEnd', []);
      const ok = await until("window.__events.slice(" + mark + ").some(function(e){return e.type==='select'})", 2500);
      if (ok) {
        const ms = await pg.evaluate("(function(){ var e = window.__events.slice(" + mark + ").filter(function(e){return e.type==='select'})[0]; return e.t - window.__tapT; })()");
        sel.tap.push(r1(ms - 40));
      }
      await sleep(400);
    }
    await pg.evaluate("NutkinMap.setSelected(null)"); await sleep(300);
  });
  report.select = {
    apiMsMed: r1(pct(sel.api.map(function (x) { return x.ms; }).filter(function (x) { return x != null; }), 0.5)),
    apiMsMax: r1(Math.max.apply(null, [0].concat(sel.api.map(function (x) { return x.ms; }).filter(function (x) { return x != null; })))),
    apiFramesMed: pct(sel.api.map(function (x) { return x.frames; }), 0.5), apiMissed: sel.api.filter(function (x) { return x.ms == null; }).length,
    tapToEventMsMed: r1(pct(sel.tap, 0.5)), taps: sel.tap.length
  };

  // ---- changement de playlist : nouvelles épingles + itinéraire + cadrage ----
  const pl = [];
  await phase('playlist', async function () {
    for (let k = 0; k < (QUICK ? 2 : 3); k++) {
      const set = k % 2 ? pinsA : pinsB;
      const prefix = k % 2 ? 'a' : 'b';
      const t0 = await pg.evaluate("performance.now()");
      await pg.evaluate(function (a) {
        NutkinMap.setPins(a.pins); NutkinMap.setRoute(a.pins.slice(0, 12).map(function (p) { return [p.lat, p.lon]; }));
        NutkinMap.fitBounds(a.pins.slice(0, 44).map(function (p) { return [p.lat, p.lon]; }), true);
        window.__plT = performance.now();
      }, { pins: set });
      // temps jusqu'à ce que des épingles de la nouvelle playlist soient à l'écran
      const ok = await until("window.__pinsVisible(" + JSON.stringify(prefix) + ") > 0", 4000);
      const t1 = await pg.evaluate("performance.now()");
      pl.push(ok ? t1 - t0 : null);
      await sleep(2500);
    }
  });
  report.playlistFirstPinsMs = pl.map(r1);

  // ---- fin ----
  await sleep(500);
  const raw = await pg.evaluate("({ frames: window.__R.frames, long: window.__R.long })");
  const names = ['globe', 'usage', 'zoom', 'pan', 'rotate', 'tilt', 'pinch', 'select', 'playlist'];
  names.forEach(function (n) { if (raw.frames.some(function (f) { return f.phase === n; })) report.phases[n] = phaseStats(raw.frames, raw.long, n, taskTotals); });
  report.state = await pg.evaluate("(function(){ var s = NutkinMap.state(); var p = NutkinMap.perf ? NutkinMap.perf() : null; return { tier: s.tier == null ? null : s.tier, quality: s.quality, pixelRatio: s.pixelRatio, images: s.images, layers: s.layers, perf: p }; })()");
  report.events = await pg.evaluate("window.__events.filter(function(e){ return e.type === 'lite' || e.type === 'tier' || e.type === 'tilesError' || e.type === 'fatal'; })");
  report.errors = errs;
  report.heapMb = r1((await cdp.send('Performance.getMetrics')).metrics.filter(function (m) { return m.name === 'JSHeapUsedSize'; })[0].value / 1e6);
  await ctx.close();
  return report;
}

function table(rep) {
  const L = [];
  L.push('--- ralentissement CPU x' + rep.throttle + (rep.label ? '  [' + rep.label + ']' : '') + '  qualité=' + rep.quality + '  palier final=' + (rep.state.tier == null ? '(n/a)' : rep.state.tier) + '  démarrage→idle=' + rep.idleMs + ' ms');
  L.push('phase      images  méd   p95  >33  >50  jsMéd jsP95  tâchesLongues(max)  tâcheCPU');
  Object.keys(rep.phases).forEach(function (n) {
    const p = rep.phases[n];
    L.push((n + '          ').slice(0, 10) + ' ' + String(p.frames).padStart(5) + ' ' + String(p.med).padStart(5) + ' ' + String(p.p95).padStart(5) + ' ' + String(p.over33).padStart(4) + ' ' + String(p.over50).padStart(4) + ' ' + String(p.jsMed).padStart(5) + ' ' + String(p.jsP95).padStart(5) + '  ' + String(p.long).padStart(4) + ' (' + p.longMax + ' ms)       ' + p.taskMs);
  });
  L.push('sélection par l\'API : méd ' + rep.select.apiMsMed + ' ms, max ' + rep.select.apiMsMax + ' ms, ' + rep.select.apiFramesMed + ' images (ratées : ' + rep.select.apiMissed + ') | toucher → évènement select : ' + rep.select.tapToEventMsMed + ' ms (' + rep.select.taps + ' touchers)');
  L.push('playlist : 1res épingles visibles après ' + JSON.stringify(rep.playlistFirstPinsMs) + ' ms | tas JS ' + rep.heapMb + ' Mo | erreurs ' + JSON.stringify(rep.errors) + ' | réseau ' + JSON.stringify(rep.net));
  if (rep.events.length) L.push('évènements : ' + JSON.stringify(rep.events.filter(function (e) { return e.type !== 'tilesError'; }).map(function (e) { return { t: Math.round(e.t), type: e.type, tier: e.tier, on: e.on, auto: e.auto, why: e.why }; })));
  return L.join('\n');
}

// ---------- scénario « sim » : le moteur adaptatif seul, avec des durées d'image SIMULÉES (rapide, déterministe) ----------
// Vérifie la descente rapide, la remontée prudente, l'hystérésis (pas de yo-yo), la détection 60/90/120 Hz et l'indication
// « lite » du natif. Aucun rendu : NutkinMap._sim / _feed / _advance injectent des images et une horloge simulée.
async function runSim(browser, srv) {
  const origin = 'http://127.0.0.1:' + srv.address().port;
  const results = [];
  async function scenario(name, init, hw, steps, expect) {
    const ctx = await browser.newContext({ viewport: { width: 393, height: 852 }, deviceScaleFactor: 1, ignoreHTTPSErrors: true });
    await routeNet(ctx, origin, { hit: 0, fetched: 0, miss: 0, live: 0, err: 0 });
    const pg = await ctx.newPage();
    await pg.addInitScript(BRIDGE);
    if (hw && hw.memory) await pg.addInitScript('Object.defineProperty(navigator, "deviceMemory", { get: function () { return ' + hw.memory + '; } });');
    if (hw && hw.cores) await pg.addInitScript('Object.defineProperty(navigator, "hardwareConcurrency", { get: function () { return ' + hw.cores + '; } });');
    await pg.goto(origin + '/map.html');
    await pg.evaluate(function (o) { NutkinMap.init(o); }, Object.assign({ styles: { light: STYLE, dark: '' }, satellite: SAT, dark: true, mode: 'satellite', spin: false, center: [30, 10], zoom: 1.75, lang: 'fr' }, init));
    for (let i = 0; i < 300 && !(await pg.evaluate("window.__events.some(function(e){return e.type==='idle'})")); i++) await sleep(200);
    await pg.evaluate("NutkinMap._sim(true)");
    const trace = [];
    for (const st of steps) {
      if (st[0] === 'feed') {
        // par rafales de 2 s simulées, avec un temps mort réel pour laisser le moteur appliquer le palier (travail différé)
        let left = st[2];
        const per = Math.max(1, Math.floor(2000 / st[1]));
        while (left > 0) { const n = Math.min(per, left); left -= n; await pg.evaluate(function (a) { NutkinMap._feed(a[0], a[1]); }, [st[1], n]); await sleep(60); }
      } else if (st[0] === 'adv') { await pg.evaluate(function (ms) { NutkinMap._advance(ms); }, st[1]); await sleep(60); }
      else if (st[0] === 'wait') await sleep(st[1]);
      else if (st[0] === 'mark') { await sleep(300); trace.push(st[1] + ' : palier ' + (await pg.evaluate("NutkinMap.perf().tier"))); }
    }
    await sleep(500);
    const p = await pg.evaluate("NutkinMap.perf()");
    const ok = expect(p);
    results.push({ name: name, ok: ok });
    const t0 = p.log.length ? p.log[0].at : 0;
    console.log((ok ? 'OK   ' : 'ÉCHEC') + ' ' + name + '\n      palier final ' + p.tier + ' (' + p.name + '), le plus riche permis ' + p.min + ', ' + p.hz + ' Hz, départ ' + JSON.stringify(p.device) +
      '\n      journal ' + JSON.stringify(p.log.map(function (l) { return l.from + '→' + l.to + ' @' + Math.round((l.at - t0) / 1000) + ' s (' + l.why + ')'; })) + (trace.length ? '\n      ' + trace.join('\n      ') : ''));
    await ctx.close();
  }
  const GOOD = 16.7;
  await scenario('saccades franches (28 ms) depuis le palier 1 : descente en 2 rafales', { quality: 'auto' }, { memory: 4, cores: 8 }, [['feed', 28, 140], ['wait', 500], ['feed', 28, 140]], function (p) { return p.tier === 3; });
  await scenario('un seul à-coup de 300 ms au milieu d\'images fluides : pas de descente', { quality: 'auto' }, { memory: 4, cores: 8 }, [['feed', GOOD, 120], ['feed', 300, 1], ['feed', GOOD, 200]], function (p) { return p.tier === 1 && !p.log.length; });
  await scenario('images fluides depuis le palier 3 : remontée prudente (un palier par ≥ 45 s)', { quality: 'auto' }, { memory: 2, cores: 8 }, [['feed', GOOD, 1500], ['mark', 'après ~25 s simulées'], ['adv', 25000], ['feed', GOOD, 500], ['mark', 'après ~65 s'], ['adv', 30000], ['feed', GOOD, 500], ['adv', 30000], ['feed', GOOD, 500], ['adv', 30000], ['feed', GOOD, 500], ['adv', 30000], ['feed', GOOD, 500]], function (p) { return p.tier <= 1 && p.log.every(function (l) { return l.to < l.from; }); });
  await scenario('yo-yo : remontée, puis saccades dans les 25 s → descente et palier « brûlé » 5 min', { quality: 'auto' }, { memory: 2, cores: 8 }, [
    ['feed', GOOD, 600], ['adv', 50000], ['feed', GOOD, 300], ['mark', 'après la 1re remontée'], ['feed', 30, 160], ['mark', 'après les saccades (redescendu)'],
    ['adv', 60000], ['feed', GOOD, 600], ['adv', 60000], ['feed', GOOD, 600], ['adv', 60000], ['feed', GOOD, 600], ['mark', 'après 3 min fluides (palier brûlé : encore bas)'],
    ['adv', 240000], ['feed', GOOD, 600], ['adv', 60000], ['feed', GOOD, 300], ['mark', 'après > 5 min : remontée de nouveau permise']], function (p) {
    const ups = p.log.filter(function (l) { return l.to < l.from; }).length, downs = p.log.filter(function (l) { return l.to > l.from; }).length;
    return downs >= 1 && ups >= 2 && ups <= 4;
  });
  await scenario('écran 120 Hz, images à 8,3 ms : fréquence détectée, remontée permise', { quality: 'auto' }, { memory: 2, cores: 8 }, [['feed', 8.3, 3000], ['adv', 50000], ['feed', 8.3, 3000]], function (p) { return p.hz === 120 && p.tier <= 2; });
  await scenario('écran 90 Hz, images à 11,1 ms', { quality: 'auto' }, { memory: 2, cores: 8 }, [['feed', 11.1, 2500], ['adv', 50000], ['feed', 11.1, 2500]], function (p) { return p.hz === 90 && p.tier <= 2; });
  await scenario('écran 120 Hz mais images à 20 ms (60 Hz effectifs) : pas de remontée (marge trop faible), pas de descente', { quality: 'auto' }, { memory: 4, cores: 8 }, [['feed', 8.3, 600], ['feed', 20, 700], ['adv', 60000], ['feed', 20, 700]], function (p) { return p.tier === 1; });
  await scenario('indication « lite » du natif, 8 Go : jamais mieux que le palier 1', { quality: 'lite' }, { memory: 8, cores: 8 }, [['feed', GOOD, 600], ['adv', 50000], ['feed', GOOD, 600], ['adv', 50000], ['feed', GOOD, 600], ['adv', 50000], ['feed', GOOD, 600]], function (p) { return p.min === 1 && p.tier === 1; });
  await scenario('indication « lite » du natif, 2 Go : jamais mieux que le palier 2', { quality: 'lite' }, { memory: 2, cores: 8 }, [['feed', GOOD, 600], ['adv', 50000], ['feed', GOOD, 600], ['adv', 50000], ['feed', GOOD, 600], ['adv', 50000], ['feed', GOOD, 600]], function (p) { return p.min === 2 && p.tier === 2; });
  const bad = results.filter(function (r) { return !r.ok; }).length;
  console.log('\n' + (bad ? bad + ' scénario(s) en échec' : 'Tous les scénarios sont conformes'));
  return bad;
}

(async function () {
  const srv = await serve();
  const browser = await chromium.launch({ proxy: PROXY, args: ['--use-gl=angle', '--use-angle=swiftshader', '--enable-unsafe-swiftshader', '--ignore-gpu-blocklist', '--ignore-certificate-errors', '--enable-precise-memory-info'] });
  if (A.scenario === 'sim') { const bad = await runSim(browser, srv); await browser.close(); srv.close(); process.exit(bad ? 1 : 0); }
  const out = [];
  for (const t of A.throttle) {
    const rep = await runOne(browser, srv, t);
    out.push(rep);
    console.log(table(rep));
  }
  if (A.json) fs.writeFileSync(A.json, JSON.stringify(out, null, 1));
  await browser.close(); srv.close();
  console.log('\nRappel : SwiftShader = rendu logiciel ; chiffres relatifs (comparer deux versions), pas des ms de vrai GPU.');
})().catch(function (e) { console.error(e); process.exit(1); });
