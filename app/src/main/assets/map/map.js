/*
 * Carte Nutkin : MapLibre GL JS 5 dans une WebView. Globe 3D vu de l'espace quand on dézoome, carte détaillée de près.
 * Rendu à la demande : aucune boucle d'images permanente (rotation d'accueil limitée à quelques secondes), rendu
 * suspendu quand l'onglet est caché, densité de pixels native plafonnée à 2 (jamais de flou pour gagner en vitesse),
 * couches inutiles au loin coupées.
 * Moteur adaptatif (voir « moteur adaptatif » plus bas) : 4 paliers de coût, du plus riche (0) au plus économe (3), qui ne
 * touchent jamais à la netteté (atmosphère, antialiasing, nombre de noms et de routes, regroupement des épingles, cache de
 * tuiles, photos chargées…). Palier de départ déduit du téléphone (et du dernier palier mesuré sur lui), puis réglage continu
 * d'après la durée réelle des images pendant les gestes : descente rapide si ça saccade, remontée prudente, changements
 * visibles seulement quand le doigt est levé. L'init accepte toujours quality = 'lite' | 'auto' | 'full' (indication du natif,
 * pas un réglage : 'lite' = téléphone modeste, on ne dépasse pas le palier 1 ou 2). Dans tous les cas la carte est le globe 3D :
 * jamais de carte plate, sauf la transition automatique de MapLibre quand on zoome tout près.
 *
 * Globe instantané : le style de départ est construit ici, sans réseau : tuiles raster embarquées (basemap/{z}/{x}/{y}.webp,
 * zoom 0-3, le zoom 4 ensuite : la Terre vue de l'espace, Blue Marble de la NASA), frontières et étiquettes locales (GeoJSON), glyphes locaux
 * (fonts/). Après la première image (`idle`), si on est en ligne, l'imagerie satellite (Esri) prend le relais en zoomant
 * et le style détaillé (OpenFreeMap) est ajouté couche par couche (addSource / addLayer, jamais setStyle) : en satellite,
 * seulement ses routes, frontières et noms, posés sur l'imagerie. Les épingles vivent sur le style de départ et ne sont
 * jamais recréées. Le mode « plan » (fond vectoriel, sans imagerie) reste disponible pour le banc d'essai.
 *
 * Kotlin → JS : NutkinMap.init / setLook / setPins / setSelected / flyTo / fitBounds / lookAt / resetNorth / setTilt /
 *               setUserLocation / setPadding / pause / resume / setQuality / state / perf (arguments JSON uniquement).
 * JS → Kotlin : NutkinBridge.onEvent(json) : loaded, ready, select, deselect, camera, bearing, styleError, tilesError,
 *               userInteracted, lite (passage de la frontière palier 1/2), tier (chaque changement de palier), contextLost, fatal.
 * Aucun appel Kotlin → JS ne bloque : chacun fait un travail court (les gros travaux passent par later(), hors geste).
 */
(function () {
  'use strict';

  var map = null;
  var opts = {
    styles: { dark: '', light: '' }, satellite: '', dark: true, mode: 'satellite',
    center: [10, 30], zoom: 1.75, pitch: 20, bearing: 0, spin: true, quality: 'auto', warm: false, lang: 'fr', hw: {}
  };
  function en() { return opts.lang === 'en'; }
  var quality = 'full';          // « lite » dès le palier 2 (pour le code qui ne connaît que deux niveaux) ; le moteur règle le palier
  var pins = [];
  var pinsKey = '';
  var selected = null;
  var me = null;
  var BASE = location.href.replace(/[?#].*$/, '').replace(/[^/]*$/, '');   // dossier de la page (https://appassets…/assets/map/)
  var LOCAL_FONT = ['NotoSans-Regular'], LOCAL_BOLD = ['NotoSans-Bold'];  // glyphes embarqués (fonts/)
  var LOCAL_GLYPHS = BASE + 'fonts/{fontstack}/{range}.pbf';
  var font = LOCAL_FONT;
  var boldFont = LOCAL_BOLD;
  var detail = { url: '', ids: [], sources: [], ready: false, loading: false, swapped: false, gen: 0, timer: null, tries: 0, glyphs: LOCAL_GLYPHS, bg: null };
  var themeDirty = false;
  var rasterGone = false;       // le fond embarqué s'efface de près (détail prêt)
  var styleLoaded = false;
  var paused = false;
  var touched = false;
  var spinUntil = 0;
  var spinning = false;
  var errors = 0;
  var lost = 0;
  var pendingCamera = null;      // ordre de caméra reçu avant la carte
  var originals = {};            // valeurs d'origine des propriétés modifiées (retour Plan ↔ Satellite sans recharger)
  var MAX_IMAGES = 60;
  var shown = true;              // la carte est à l'écran (faux pendant le préchauffage de la WebView, hors écran)
  var idleSent = false;          // première image complète dessinée : c'est seulement alors qu'on ajoute les détails (satellite, style détaillé)
  var spun = false;

  function send(ev) {
    try {
      var s = JSON.stringify(ev);
      if (window.NutkinBridge && window.NutkinBridge.onEvent) window.NutkinBridge.onEvent(s);
    } catch (e) { /* pont absent (navigateur de test) */ }
  }

  function num(x, d) { x = Number(x); return isFinite(x) ? x : d; }
  /** Latitude / longitude bornées à ±90 / ±180 (MapLibre lève « Invalid LngLat object » au-delà ; une latitude de 95° empêchait même la carte de naître). */
  function nlat(x, d) { return Math.max(-90, Math.min(90, num(x, d))); }
  function nlon(x, d) { return Math.max(-180, Math.min(180, num(x, d))); }
  /** Coordonnée utilisable telle quelle (nombre ou texte numérique, dans les limites) : sinon l'appel est ignoré, jamais une exception. */
  function okLL(lat, lon) {
    if (lat == null || lon == null || lat === '' || lon === '') return false;
    lat = Number(lat); lon = Number(lon);
    return isFinite(lat) && isFinite(lon) && Math.abs(lat) <= 90 && Math.abs(lon) <= 180;
  }
  // densité native, plafonnée à 3 (au-delà, le gain ne se voit plus ; en dessous la WebView étire l'image : étiquettes et routes
  // floues sur un grand téléphone). Identique à tous les paliers : pour gagner en vitesse le moteur coupe des détails, jamais
  // des pixels (une carte floue est pire qu'une carte sobre).
  function dpr() { return Math.max(1, Math.min(window.devicePixelRatio || 1, 3)); }

  var C = {
    dark: {
      ink: '#FFF6EA', muted: '#D2C2AE', halo: '#1A120C', cluster: '#FF7A33', clusterText: '#FFFFFF',
      ring: 'rgba(255,122,51,0.3)', blue: '#5B8CFF', flag: '#3D7BFF',
      land: '#2E2620', water: '#132530', water2: '#1A2E38', border: 'rgba(240,226,206,0.35)', label: '#F1E6D6', labelHalo: 'rgba(26,18,12,0.85)',
      continent: 'rgba(240,226,206,0.5)', shadow: '#081226', highlight: '#5D7398', accent: '#24406F', bg: '#132530', nkBorder: 'rgba(240,226,206,0.28)',
      landFill: '#332A22', lakeFill: '#132530', relief: 0.32
    },
    light: {
      ink: '#231C15', muted: '#7A6C5D', halo: '#FFFDF9', cluster: '#E8590C', clusterText: '#FFFFFF',
      ring: 'rgba(232,89,12,0.22)', blue: '#2F6BFF', flag: '#2F6BFF',
      land: null, water: '#BFDDE6', continent: 'rgba(60,72,96,0.45)', shadow: '#8C9AB3', highlight: '#FFFFFF', accent: '#9DB6DA',
      label: '#3D3227', labelHalo: 'rgba(255,253,249,0.9)', bg: '#BFDDE6', nkBorder: 'rgba(110,90,66,0.35)',
      landFill: '#F4ECDD', lakeFill: '#BFDDE6', relief: 0.3
    }
  };
  function sat() { return opts.mode === 'satellite'; }
  function darkLook() { return opts.dark || sat(); }
  function pal() { return darkLook() ? C.dark : C.light; }

  // ---------- WebGL disponible ? ----------

  function webglOk() {
    try {
      var c = document.createElement('canvas');
      var gl = c.getContext('webgl2') || c.getContext('webgl');
      if (!gl) return false;
      // ce contexte de test ne sert qu'à savoir si WebGL existe : on le rend tout de suite (la WebView en limite le nombre)
      try { var x = gl.getExtension('WEBGL_lose_context'); if (x) x.loseContext(); } catch (e) { }
      return true;
    } catch (e) { return false; }
  }

  // ---------- épingles : autocollant emoji + fanion, une image par emoji, en cache ----------

  function iconId(emoji) {
    var out = [];
    for (var i = 0; i < emoji.length; i++) out.push(emoji.charCodeAt(i).toString(16));
    return 'nk-e-' + out.join('-');
  }

  var canvases = null;
  var PIN_ORANGE = '#E8590C';
  /** Rapport image / pixels d'écran des épingles : suit la densité de l'écran (1, 1,5 ou 2), pour qu'elles restent nettes partout. */
  function pinRatio() { return Math.max(1, Math.min(2.5, Math.round(dpr() * 2) / 2)); }
  /** Contexte 2D pensé pour relire les pixels (getImageData) : logiciel, donc sans aller-retour avec le GPU. */
  function ctx2d(c) { return c.getContext('2d', { willReadFrequently: true }) || c.getContext('2d'); }
  var pinBase = null;
  /**
   * La goutte orange (ombre, liseré, disque blanc) dessinée UNE fois par rapport d'image ; chaque emoji la recopie.
   * L'ombre floue est ce qui coûte cher dans un canvas : avec 60 emojis différents, c'était 60 ombres.
   */
  function pinTemplate(ratio) {
    if (pinBase && pinBase.ratio === ratio) return pinBase;
    var w = Math.round(34 * ratio), h = Math.round(44 * ratio), pad = Math.round(4 * ratio);
    var fw = w + pad * 2, fh = h + pad * 2;
    var c = document.createElement('canvas'); c.width = fw; c.height = fh;
    var g = ctx2d(c);
    var cx = fw / 2, r = w / 2, cy = pad + r, tip = pad + h;
    g.save();
    g.shadowColor = 'rgba(35,28,21,0.45)'; g.shadowBlur = 4 * ratio; g.shadowOffsetY = 1.5 * ratio;
    g.beginPath();
    g.moveTo(cx, tip);
    g.bezierCurveTo(cx - r * 0.35, tip - r * 0.55, cx - r, cy + r * 0.62, cx - r, cy);
    g.arc(cx, cy, r, Math.PI, 0, false);
    g.bezierCurveTo(cx + r, cy + r * 0.62, cx + r * 0.35, tip - r * 0.55, cx, tip);
    g.closePath();
    g.fillStyle = PIN_ORANGE; g.fill();
    g.restore();
    g.lineWidth = 1.6 * ratio; g.strokeStyle = '#FFFFFF'; g.stroke();
    g.beginPath(); g.arc(cx, cy, r * 0.74, 0, Math.PI * 2); g.fillStyle = '#FFFDF9'; g.fill();
    pinBase = { ratio: ratio, c: c, fw: fw, fh: fh, cx: cx, cy: cy, r: r };
    return pinBase;
  }
  /** Épingle Nutkin : une goutte orange, pointe en bas, l'emoji dans un disque blanc. Image ancrée par sa pointe. */
  function drawPin(emoji) {
    var t = pinTemplate(pinRatio());
    if (!canvases || canvases.w !== t.fw) {
      var out = document.createElement('canvas'); out.width = t.fw; out.height = t.fh;
      canvases = { w: t.fw, out: out, g: ctx2d(out) };
    }
    var g = canvases.g;
    g.clearRect(0, 0, t.fw, t.fh);
    g.drawImage(t.c, 0, 0);
    g.textAlign = 'center'; g.textBaseline = 'middle';
    g.font = Math.round(t.r * 1.02) + 'px "Noto Color Emoji","Apple Color Emoji","Segoe UI Emoji",sans-serif';
    g.fillText(emoji, t.cx, t.cy + t.r * 0.06);
    return { data: g.getImageData(0, 0, t.fw, t.fh), ratio: t.ratio };
  }

  // ---------- épingles photo (carnet de voyage) : la vignette de la trouvaille dans un rond blanc, l'emoji en badge ----------
  // Les vignettes viennent de l'appli (même origine, /thumbs/<id>). Elles arrivent APRÈS la première image, par petits lots,
  // seulement quand le doigt est levé (later), les plus proches du centre de la carte d'abord ; le palier fixe combien restent
  // en mémoire. Tant qu'une photo n'est pas là (ou s'il n'y en a pas), l'épingle emoji reste. Les photos d'une playlist quittée
  // restent en réserve (jusqu'au plafond) : y revenir ne refait pas clignoter les épingles.
  var photos = {};          // id d'image → { url, emoji, state: '' | 'loading' | 'ready' | 'ok' | 'fail', used, img, failAt }
  var photoRelayout = null, photoPlanned = false, photoInflight = 0, photoDirty = false;
  var photoCanvas = null;
  function photoId(url, emoji) {
    var k = url + '|' + emoji, h = 0;
    for (var i = 0; i < k.length; i++) h = ((h << 5) - h + k.charCodeAt(i)) | 0;
    return 'nk-ph-' + (h >>> 0).toString(36);
  }
  function drawPhotoPin(img, emoji) {
    var ratio = pinRatio();
    var d = Math.round(44 * ratio), pad = Math.round(5 * ratio), tail = Math.round(8 * ratio);
    var w = d + pad * 2, h = d + pad * 2 + tail;
    if (!photoCanvas || photoCanvas.width !== w) { photoCanvas = document.createElement('canvas'); photoCanvas.width = w; photoCanvas.height = h; photoCanvas.g = ctx2d(photoCanvas); }
    var g = photoCanvas.g;
    g.clearRect(0, 0, w, h);
    var cx = w / 2, cy = pad + d / 2, r = d / 2;
    g.save();
    g.shadowColor = 'rgba(35,28,21,0.45)'; g.shadowBlur = 5 * ratio; g.shadowOffsetY = 2 * ratio;
    g.beginPath(); g.arc(cx, cy, r, 0, Math.PI * 2);
    g.moveTo(cx - 6 * ratio, cy + r - 3 * ratio); g.lineTo(cx, cy + r + tail - 1); g.lineTo(cx + 6 * ratio, cy + r - 3 * ratio);
    g.fillStyle = '#FFFFFF'; g.fill();
    g.restore();
    g.save();
    g.beginPath(); g.arc(cx, cy, r - 3 * ratio, 0, Math.PI * 2); g.clip();
    var side = Math.min(img.width, img.height);
    g.drawImage(img, (img.width - side) / 2, (img.height - side) / 2, side, side, cx - r, cy - r, d, d);
    g.restore();
    var br = 9 * ratio, bx = cx + r * 0.74, by = cy + r * 0.74;
    g.beginPath(); g.arc(bx, by, br, 0, Math.PI * 2); g.fillStyle = '#FFFFFF'; g.fill();
    g.textAlign = 'center'; g.textBaseline = 'middle';
    g.font = Math.round(br * 1.25) + 'px "Noto Color Emoji","Apple Color Emoji","Segoe UI Emoji",sans-serif';
    g.fillText(emoji, bx, by + br * 0.08);
    return { data: g.getImageData(0, 0, w, h), ratio: ratio };
  }
  function loadPhoto(id) {
    var ph = photos[id];
    if (!ph || ph.state || !map) return;
    ph.state = 'loading'; photoInflight++;
    var img = new Image();
    var over = false, guard = null;
    function done(ok) {
      if (over) return;                                    // une seule fin par requête (réponse ou minuterie)
      over = true; clearTimeout(guard);
      photoInflight = Math.max(0, photoInflight - 1);
      if (!map || photos[id] !== ph) { kickPhotos(); return; }      // plus voulue entre-temps
      if (!ok) { ph.state = 'fail'; ph.failAt = performance.now(); retryPhotosLater(); kickPhotos(); return; }
      ph.img = img; ph.state = 'ready';
      later(drawReadyPhoto);
      kickPhotos();
    }
    img.onload = function () {
      // décodage hors du fil principal quand le navigateur sait le faire : le dessin dans le canvas n'a plus rien à décoder
      if (img.decode) img.decode().then(function () { done(true); }, function () { done(false); });
      else done(true);
    };
    img.onerror = function () { done(false); };
    // une requête qui ne finit jamais ne doit pas garder l'un des 3 créneaux : au bout de 15 s on l'abandonne (réessai dans une minute)
    guard = setTimeout(function () { img.onload = img.onerror = null; try { img.src = ''; } catch (e) { } done(false); }, 15000);
    img.src = ph.url;
  }
  /** Une vignette en échec (404 : aperçu pas encore prêt) est redemandée au bout d'une minute, même sans nouvel appel du natif. */
  var photoRetry = null;
  function retryPhotosLater() {
    clearTimeout(photoRetry);
    photoRetry = setTimeout(function () { photoRetry = null; if (!paused) kickPhotos(); }, 60500);
  }
  /** Dessine UNE photo décodée (≈ 1 à 3 ms) ; later() en enchaîne autant que le budget de la tranche le permet. */
  function drawReadyPhoto() {
    if (!map) return;
    for (var id in photos) {
      var ph = photos[id];
      if (ph.state !== 'ready') continue;
      try {
        var out = drawPhotoPin(ph.img, ph.emoji);
        if (!map.hasImage(id)) map.addImage(id, out.data, { pixelRatio: out.ratio });
        ph.state = 'ok';
      } catch (e) { ph.state = 'fail'; ph.failAt = performance.now(); retryPhotosLater(); }
      ph.img = null;
      photoDirty = true;
      break;
    }
    if (photoDirty) schedulePhotoRelayout();
  }
  /** Plusieurs photos arrivent d'affilée : une seule mise à jour des épingles, hors geste. */
  function schedulePhotoRelayout() {
    clearTimeout(photoRelayout);
    photoRelayout = setTimeout(function () {
      later(function () {
        if (!photoDirty || !map || !styleLoaded) return;
        photoDirty = false;
        var src = map.getSource('nk-places');
        if (src) src.setData(features());
      });
    }, 140);
  }
  function kickPhotos() {
    if (!idleSent || !map || !styleLoaded || photoPlanned) return;
    photoPlanned = true;
    later(planPhotos);
  }
  /** Quelles photos garder et lesquelles charger : les plus proches du centre d'abord, dans la limite du palier (3 en vol à la fois). */
  function planPhotos() {
    photoPlanned = false;
    if (!map || !styleLoaded) return;
    var cap = TD().photos, now = performance.now();
    var c = map.getCenter(), k = Math.cos(c.lat * Math.PI / 180);
    var list = [], seen = {};
    pins.forEach(function (p) {
      if (!p.photo) return;
      var id = p.pid;
      if (seen[id]) return;
      seen[id] = true;
      var dx = (p.lon - c.lng) * k, dy = p.lat - c.lat;
      list.push({ id: id, p: p, d: p.id === selected ? -1 : dx * dx + dy * dy });
    });
    list.sort(function (a, b) { return a.d - b.d; });
    var keep = {}, n = 0;
    list.slice(0, cap).forEach(function (x) { keep[x.id] = true; n++; });
    // réserve : photos des playlists quittées, les plus récentes d'abord, tant qu'il reste de la place
    Object.keys(photos).filter(function (id) { return !seen[id] && photos[id].state === 'ok'; })
      .sort(function (a, b) { return photos[b].used - photos[a].used; })
      .forEach(function (id) { if (n < cap) { keep[id] = true; n++; } });
    Object.keys(photos).forEach(function (id) {
      var ph = photos[id];
      // échec ancien (≥ 60 s) : on oublie l'entrée, elle est recréée plus bas et la vignette est redemandée
      var retry = ph.state === 'fail' && seen[id] && now - ph.failAt >= 60000;
      if (keep[id] && !retry) { if (seen[id]) ph.used = now; return; }
      if (ph.state === 'fail' && seen[id] && now - ph.failAt < 60000) return;       // on réessaiera dans une minute
      if (ph.state === 'ok') { try { map.removeImage(id); } catch (e) { } photoDirty = true; }
      delete photos[id];
    });
    list.slice(0, cap).forEach(function (x) {
      var ph = photos[x.id];
      if (!ph) ph = photos[x.id] = { url: x.p.photo, emoji: x.p.emoji, state: '', used: now };
      if (!ph.state && photoInflight < 3) loadPhoto(x.id);
    });
    if (photoDirty) schedulePhotoRelayout();
  }

  /** Ajoute les images d'emoji manquantes (peu coûteux : la goutte est en cache) ; au-delà du plafond, retire celles qui ne servent plus. */
  var FALLBACK_EMOJI = '📍', iconAllowed = null;   // iconAllowed : null tant que le plafond n'est pas atteint, sinon { id d'image : true }
  function syncImages() {
    var want = {};
    pins.forEach(function (p) { want[iconId(p.emoji)] = p.emoji; });
    // plafond respecté jusque dans styleimagemissing : au-delà de MAX_IMAGES emojis différents, les derniers partagent l'épingle 📍
    // (réservée) au lieu d'ajouter une image chacun ; une épingle sans image serait invisible, donc on ne la laisse jamais sans icône
    var fb = iconId(FALLBACK_EMOJI), ids = Object.keys(want);
    if (ids.length > MAX_IMAGES) {
      ids = ids.filter(function (id) { return id !== fb; }).slice(0, MAX_IMAGES - 1).concat(fb);
      want[fb] = FALLBACK_EMOJI;
      iconAllowed = {};
      ids.forEach(function (id) { iconAllowed[id] = true; });
      Object.keys(want).forEach(function (id) { if (!iconAllowed[id]) delete want[id]; });
    } else iconAllowed = null;
    ids.forEach(function (id) {
      if (!map.hasImage(id)) { var img = drawPin(want[id]); map.addImage(id, img.data, { pixelRatio: img.ratio }); }
    });
    var have = (map.listImages ? map.listImages() : []).filter(function (id) { return id.indexOf('nk-e-') === 0; });
    if (have.length > MAX_IMAGES) have.forEach(function (id) { if (!want[id]) { try { map.removeImage(id); } catch (e) { } } });
  }

  // Chaque épingle a un numéro stable : l'état « choisie » (feature-state) s'en sert, sans recalculer les regroupements ni recharger les tuiles.
  var pinNums = {}, pinNumNext = 1, pinById = {};
  function pinNum(id) { return pinNums[id] || (pinNums[id] = pinNumNext++); }
  function pinIcon(p) { var id = iconId(p.emoji); return iconAllowed && !iconAllowed[id] ? iconId(FALLBACK_EMOJI) : id; }
  function pinFeature(p) {
    var ph = '';
    if (p.photo) { var e = photos[p.pid]; if (e && e.state === 'ok') ph = p.pid; }
    return {
      type: 'Feature', id: pinNum(p.id),
      geometry: { type: 'Point', coordinates: [p.lon, p.lat] },
      properties: { id: p.id, name: p.title, cat: p.subtitle, icon: pinIcon(p), ph: ph }
    };
  }
  function features() {
    var out = { type: 'FeatureCollection', features: pins.map(pinFeature) };
    kickPhotos();
    return out;
  }
  /** L'épingle choisie, à part : la changer ne recalcule pas les regroupements (glisser d'un lieu à l'autre reste fluide). */
  function selFeatures() {
    var p = selected == null ? null : pinById[selected];
    return { type: 'FeatureCollection', features: p ? [pinFeature(p)] : [] };
  }
  function pinsFilter() { return ['!', ['has', 'point_count']]; }
  var selNum = null;        // numéro de l'épingle d'origine masquée sous la grande épingle choisie
  /**
   * Choisir une épingle : la grande épingle (source à un seul point) apparaît, l'originale se masque par feature-state, une
   * propriété de peinture : pas de setFilter, donc aucun rechargement des tuiles des épingles (c'était la latence de la sélection).
   */
  function applySelection() {
    if (!styleLoaded || !map) return;
    var s2 = map.getSource('nk-sel');
    if (s2) s2.setData(selFeatures());
    var next = selected == null || !pinById[selected] ? null : pinNum(selected);
    if (next === selNum) return;
    try {
      if (selNum != null) map.removeFeatureState({ source: 'nk-places', id: selNum }, 'sel');
      if (next != null) map.setFeatureState({ source: 'nk-places', id: next }, { sel: true });
    } catch (e) { }
    selNum = next;
  }

  // ---------- itinéraire d'une playlist (pointillés, dans l'ordre où les lieux ont été gardés) ----------
  var route = [];
  function routeData() {
    var coords = route.filter(function (p) { return Array.isArray(p) && okLL(p[0], p[1]); }).map(function (p) { return [+p[1], +p[0]]; });
    return { type: 'FeatureCollection', features: coords.length >= 2 ? [{ type: 'Feature', geometry: { type: 'LineString', coordinates: coords }, properties: {} }] : [] };
  }

  // ---------- polices : locales au départ (fonts/), celles du style détaillé ensuite ----------

  function pickDetailFonts(layers) {
    var stacks = [];
    (layers || []).forEach(function (l) {
      var f = l.layout && l.layout['text-font'];
      if (Array.isArray(f) && f.length && f.every(function (x) { return typeof x === 'string'; })) stacks.push(f);
    });
    if (!stacks.length) return { regular: LOCAL_FONT, bold: LOCAL_BOLD };
    function find(re) { for (var i = 0; i < stacks.length; i++) if (re.test(stacks[i][0]) && !/italic/i.test(stacks[i][0])) return stacks[i]; return null; }
    var reg = find(/regular|book/i) || find(/medium/i) || stacks[0];
    return { regular: reg, bold: find(/semibold|bold/i) || find(/medium/i) || reg };
  }

  function pinTextField() {
    return ['format', ['get', 'name'], { 'text-font': ['literal', boldFont] }, '\n', {}, ['get', 'cat'], { 'font-scale': 0.82, 'text-color': pal().muted }];
  }

  var LABEL_IDS = [];                       // étiquettes locales (pays, villes) : remplacées par celles du style détaillé
  function lset(id, prop, v) { if (map.getLayer(id)) { try { map.setLayoutProperty(id, prop, v); } catch (e) { } } }
  function pset(id, prop, v) { if (map.getLayer(id)) { try { map.setPaintProperty(id, prop, v); } catch (e) { } } }

  /** Police (et serveur de glyphes) des couches de l'app : les épingles gardent donc leur texte après la mise à niveau. */
  function useFonts(reg, bold, glyphs) {
    font = reg; boldFont = bold;
    if (glyphs && glyphs !== detail.glyphs) { try { map.setGlyphs(glyphs); } catch (e) { } detail.glyphs = glyphs; }
    LABEL_IDS.concat(['nk-continents']).forEach(function (id) { lset(id, 'text-font', font); });
    lset('nk-cluster-count', 'text-font', boldFont);
    ['nk-pins', 'nk-pin-selected'].forEach(function (id) { lset(id, 'text-font', font); lset(id, 'text-field', pinTextField()); });
  }

  // ---------- modifications réversibles du style (Plan ↔ Satellite sans recharger) ----------

  // Dernières valeurs posées : on ne rappelle pas MapLibre pour une valeur identique (chaque réglage de mise en page d'une
  // couche vectorielle fait recharger les tuiles du style détaillé). C'est ce qui rend restyle() rejouable à chaque
  // changement de palier : seuls les réglages qui changent vraiment coûtent quelque chose.
  var cur = {};
  function setProp(id, kind, prop, value) {
    var key = id + '|' + kind + '|' + prop;
    var sig = JSON.stringify(value === undefined ? null : value);
    if (cur[key] === sig) return;
    try {
      if (!(key in originals)) originals[key] = kind === 'p' ? map.getPaintProperty(id, prop) : map.getLayoutProperty(id, prop);
      if (kind === 'p') map.setPaintProperty(id, prop, value); else map.setLayoutProperty(id, prop, value);
      cur[key] = sig;
    } catch (e) { /* propriété absente pour ce type */ }
  }
  function setZoom(id, minz, maxz) {
    var key = id + '|z';
    var l = map.getLayer(id);
    if (!l) return;
    if (!(key in originals)) originals[key] = [l.minzoom, l.maxzoom];
    if (l.minzoom === minz && l.maxzoom === maxz) return;
    try { map.setLayerZoomRange(id, minz, maxz); } catch (e) { }
  }
  /** Montre une couche que le palier avait cachée (sans rien faire si elle n'a jamais été cachée). */
  function unhide(id) { if (cur[id + '|l|visibility'] === '"none"') setProp(id, 'l', 'visibility', 'visible'); }
  function restoreAll() {
    Object.keys(originals).forEach(function (key) {
      var parts = key.split('|');
      if (!map.getLayer(parts[0])) return;
      try {
        if (parts[1] === 'z') map.setLayerZoomRange(parts[0], originals[key][0] == null ? 0 : originals[key][0], originals[key][1] == null ? 24 : originals[key][1]);
        else if (parts[1] === 'p') map.setPaintProperty(parts[0], parts[2], originals[key]);
        else map.setLayoutProperty(parts[0], parts[2], originals[key]);
      } catch (e) { }
    });
    originals = {}; cur = {};
  }

  function isWater(l) { return /water|ocean|sea|lake|river/i.test(l.id) && !/label|name/i.test(l.id); }
  function isBoundary(l) { return /boundar|admin|border/i.test(l.id); }
  /** Routes du style détaillé (pas les tunnels ni les voies ferrées) : gardées par-dessus l'imagerie satellite. */
  function isRoad(l) { return l.type === 'line' && /^(road|bridge|highway)[_-]/i.test(l.id) && !/rail|tunnel|area/i.test(l.id); }
  function isPlaceLabel(l) { return l.type === 'symbol' && /place|country|state|city|town|continent|capital/i.test(l.id); }
  function isCountryLabel(l) { return l.type === 'symbol' && /country/i.test(l.id); }
  function isMajorPlace(l) { return l.type === 'symbol' && /country|continent|capital|city/i.test(l.id) && !/town|village|hamlet|suburb|neighbou?rhood/i.test(l.id); }

  /** Couches du style détaillé posées par nous : { id, type, minzoom, maxzoom } (valeurs d'origine du style, avant nos réglages). */
  var DL = [];

  /** Réglages d'UNE couche du style détaillé selon le thème, le mode (plan / satellite) et le palier de coût courant. */
  function restyleLayer(l) {
    var p = pal(), T = TD();
    var sat = opts.mode === 'satellite';
    var id = l.id;
    if (!map.getLayer(id)) return;
    // budget : bâtiments, petites routes et lieux d'intérêt seulement de près (de plus en plus tard quand le palier est économe)
    if (/building/i.test(id)) setZoom(id, T.building, 24);
    else if (l.type === 'line' && /road|street|highway|path|rail|minor|service|track|bridge|tunnel/i.test(id)) setZoom(id, Math.max(l.minzoom || 0, /motorway|trunk|major|primary/i.test(id) ? T.majorRoad : T.minorRoad), 24);
    else if (l.type === 'symbol' && /poi|housenum|road|street|transit|airport|water_?name|park/i.test(id)) setZoom(id, Math.max(l.minzoom || 0, T.poi), 24);
    else if (l.type === 'symbol' && T.minorSym && !isMajorPlace(l)) setZoom(id, Math.max(l.minzoom || 0, T.minorSym), 24);
    else if (l.type !== 'symbol' && !(l.type === 'line' && isBoundary(l))) setZoom(id, Math.max(l.minzoom || 0, 2.8), 24);   // sous le fond embarqué avant : inutile
    if (l.type === 'symbol') setProp(id, 'l', 'text-padding', T.textPad);
    // forêts, champs, sable : de près seulement (à l'échelle d'un pays, des taches sans intérêt)
    if (l.type === 'fill' && /landcover|landuse|wood|forest|grass|scrub|sand|farmland|wetland/i.test(id)) setZoom(id, Math.max(l.minzoom || 0, 7), 24);
    // pays, villes, mers : dans la langue de l'app quand la carte la connaît, sinon en alphabet latin, sinon le nom local
    if (l.type === 'symbol' && (isPlaceLabel(l) || /water_?name|label_(country|state|city|town|village)|ocean|sea/i.test(id))) {
      setProp(id, 'l', 'text-field', ['coalesce', ['get', en() ? 'name:en' : 'name:fr'], ['get', 'name:latin'], ['get', 'name']]);
    }

    if (sat) {
      // sur l'imagerie : routes (couleurs du plan, un peu transparentes), frontières, noms ; le reste est caché
      var keep = l.type === 'symbol' || isBoundary(l) || isRoad(l);
      if (!keep) { setProp(id, 'l', 'visibility', 'none'); return; }
      // paliers économes : plus de liserés de routes, de ponts, d'écussons, de sens uniques, d'aéroports (rien d'utile sur l'imagerie)
      if ((!T.casings && /casing/i.test(id)) || (!T.bridges && /^bridge[_-]/i.test(id)) || (!T.extras && l.type === 'symbol' && /shield|one_way|airport|transit|waterway/i.test(id))) {
        setProp(id, 'l', 'visibility', 'none');
        return;
      }
      unhide(id);
      if (l.type === 'symbol') {
        setProp(id, 'p', 'text-color', /water|ocean|sea/i.test(id) ? '#CFE6F5' : '#FFFFFF');
        setProp(id, 'p', 'text-halo-color', 'rgba(0,0,0,0.72)');
        setProp(id, 'p', 'text-halo-width', 1.3);
      } else if (isBoundary(l)) setProp(id, 'p', 'line-color', 'rgba(255,255,255,0.6)');
      else setProp(id, 'p', 'line-opacity', /casing/.test(id) ? 0.4 : /motorway|trunk|primary/.test(id) ? 0.9 : 0.72);
      return;
    }
    if (!opts.dark) {
      if (l.type === 'fill' && isWater(l)) setProp(id, 'p', 'fill-color', p.water);
      return;
    }
    // mers bleu nuit, terres brun chaud, frontières claires (les couleurs du globe en sombre)
    if (l.type === 'background') setProp(id, 'p', 'background-color', p.land);
    else if (l.type === 'fill' && isWater(l)) setProp(id, 'p', 'fill-color', p.water);
    else if (l.type === 'line' && isWater(l)) setProp(id, 'p', 'line-color', p.water2);
    else if (l.type === 'fill' && /landcover|landuse|park|wood|grass|glacier|ice/i.test(id)) setProp(id, 'p', 'fill-color', 'rgba(120,104,78,0.28)');
    else if (l.type === 'fill' && /building/i.test(id)) setProp(id, 'p', 'fill-color', '#3A3028');
    else if (l.type === 'line' && isBoundary(l)) setProp(id, 'p', 'line-color', p.border);
    else if (l.type === 'line' && /road|street|highway|motorway|bridge|tunnel|path/i.test(id)) setProp(id, 'p', 'line-color', 'rgba(230,212,186,0.18)');
    if (isPlaceLabel(l)) {
      setProp(id, 'p', 'text-color', p.label);
      setProp(id, 'p', 'text-halo-color', p.labelHalo);
      setProp(id, 'p', 'text-halo-width', 1.4);
    }
  }

  /** Rejouable à volonté (changement de palier, de langue, de thème) : les valeurs inchangées ne coûtent rien (voir setProp). */
  function restyle() {
    DL.forEach(restyleLayer);
    DL.forEach(function (l) {
      if (!isCountryLabel(l) || !map.getLayer(l.id)) return;
      setZoom(l.id, 1.4, l.maxzoom || 24);
      setProp(l.id, 'l', 'text-transform', 'none');
    });
  }

  /** Première couche posée sur l'imagerie (route ou frontière du style détaillé) : le satellite se place juste sous elle. */
  function firstOverSat() {
    var ls = map.getStyle().layers || [];
    for (var i = 0; i < ls.length; i++) if (ls[i].id.indexOf('nk-') !== 0 && (isRoad(ls[i]) || (ls[i].type === 'line' && isBoundary(ls[i])))) return ls[i].id;
    return map.getLayer('nk-borders') ? 'nk-borders' : 'nk-me-halo';   // avant addExtras : sous les épingles, les frontières embarquées viendront au-dessus
  }
  // ---------- imagerie Esri : jamais de carreau gris ni vide, netteté réglée sur la densité de l'écran ----------
  //
  // Esri ne couvre pas partout le même zoom : au-delà (océan et pôles dès le zoom 14, déserts et forêts vers 17, villes 19-20)
  // le serveur répond 200 avec une tuile grise « Map data not yet available ». MapLibre ne sait pas la reconnaître : il
  // l'aurait affichée telle quelle. Les tuiles passent donc par un protocole local (nksat://z/x/y) qui télécharge la vraie
  // tuile, reconnaît la grise (octet pour octet, d'après une tuile hors couverture demandée une fois) et la remplace par
  // la tuile parente la plus proche qui existe, découpée et agrandie sans coutures (même rendu que le sur-zoom de
  // MapLibre, mais sans le gris). Une tuile sans donnée est retenue : ses descendants ne la redemandent pas.
  var SAT_PROTO = 'nksat';
  var SAT_UP_MAX = 8;                // niveaux remontés au plus pour retrouver une tuile qui existe
  var SAT_GRAY_LEN = 2521;           // taille de la tuile grise d'Esri, tant que la tuile de référence n'est pas arrivée
  var satTpl = '';                   // modèle d'URL réel (…/tile/{z}/{y}/{x}) ; MapLibre demande nksat://{z}/{x}/{y}
  var satGray = {};                  // « z/x/y » des tuiles sans donnée
  var satGrayN = 0;
  var satRefP = null;                // promesse de la tuile grise de référence (octets) ou null si injoignable
  var satBufs = {}, satBufKeys = []; // tuiles parentes récentes (les 4 à 16 enfants d'une tuile grise s'en servent)
  var satFails = 0;                  // tuiles tombées en erreur réseau depuis la dernière (re)création de l'imagerie

  var NET_TIMEOUT = 12000;           // une requête qui ne répond jamais est abandonnée au bout de 12 s (les chemins de relance existent déjà)
  /**
   * fetch + lecture du corps (`read(réponse)`), avec un délai : au-delà, la requête est interrompue et la promesse rejetée.
   * `outer` : signal d'annulation de l'appelant (MapLibre abandonne une tuile qui sort de l'écran), relayé à la requête.
   */
  function fetchRead(url, ms, outer, read) {
    var ac = typeof AbortController === 'function' ? new AbortController() : null, timer = null;
    function stop() { if (ac) { try { ac.abort(); } catch (e) { } } }
    var p = new Promise(function (resolve, reject) {
      timer = setTimeout(function () { stop(); reject(new Error('délai dépassé')); }, ms);
      if (outer) { if (outer.aborted) stop(); else outer.addEventListener('abort', stop); }
      fetch(url, { credentials: 'omit', signal: ac ? ac.signal : undefined }).then(read).then(resolve, reject);
    });
    function end() { clearTimeout(timer); if (outer) outer.removeEventListener('abort', stop); }
    p.then(end, end);
    return p;
  }

  function satUrl(z, x, y) { return satTpl.replace('{z}', z).replace('{x}', x).replace('{y}', y); }
  function satKey(z, x, y) { return z + '/' + x + '/' + y; }

  /** La tuile grise d'Esri : une tuile qui n'existe sûrement pas (zoom 23, coin du monde), demandée une seule fois. */
  function satRef() {
    if (!satRefP) {
      satRefP = fetchRead(satUrl(23, 0, 0), NET_TIMEOUT, null, function (r) { return r.ok ? r.arrayBuffer() : null; })
        .then(function (b) { if (!b) throw new Error('ref'); return new Uint8Array(b); })
        .catch(function () { satRefP = null; return null; });
    }
    return satRefP;
  }
  function satIsGray(buf, ref) {
    var n = ref ? ref.length : SAT_GRAY_LEN;
    if (buf.byteLength !== n) return false;
    if (!ref) return true;
    var a = new Uint8Array(buf);
    for (var i = 0; i < n; i++) if (a[i] !== ref[i]) return false;
    return true;
  }

  /** Octets de la tuile ; null si elle n'a pas de donnée (grise, 404) ; rejette si le réseau échoue. */
  function satFetch(z, x, y, signal) {
    return Promise.all([fetchRead(satUrl(z, x, y), NET_TIMEOUT, signal, function (res) {
      if (res.status === 404 || res.status === 400) return null;
      if (!res.ok) throw new Error('http ' + res.status);
      return res.arrayBuffer();
    }), satRef()]).then(function (r) { return r[0] && satIsGray(r[0], r[1]) ? null : r[0]; });
  }
  function satFetchParent(z, x, y) {
    var key = satKey(z, x, y);
    if (satBufs[key]) return satBufs[key];
    var p = satFetch(z, x, y);          // sans signal : plusieurs tuiles se servent de la même réponse
    satBufs[key] = p;
    satBufKeys.push(key);
    p.catch(function () { delete satBufs[key]; });
    if (satBufKeys.length > 24) delete satBufs[satBufKeys.shift()];
    return p;
  }
  function satMarkGray(z, x, y) {
    if (++satGrayN > 5000) { satGray = {}; satGrayN = 1; }
    satGray[satKey(z, x, y)] = 1;
  }

  /** La tuile (x, y) vue dans son ancêtre k niveaux plus haut : le carré correspondant, agrandi à 256 px, bords continus. */
  function satCrop(buf, k, x, y) {
    return createImageBitmap(new Blob([buf])).then(function (bm) {
      var n = 256, mask = (1 << k) - 1;
      var cv = typeof OffscreenCanvas === 'function' ? new OffscreenCanvas(n, n) : document.createElement('canvas');
      cv.width = n; cv.height = n;
      var g = cv.getContext('2d');
      g.imageSmoothingEnabled = true; g.imageSmoothingQuality = 'high';
      // tout le parent, agrandi 2^k fois et décalé : seul le carré visible est dessiné, sans bord répété entre deux tuiles voisines
      g.drawImage(bm, -(x & mask) * n, -(y & mask) * n, n << k, n << k);
      bm.close();
      return createImageBitmap(cv);
    }).then(function (bmp) { return { data: bmp }; });
  }

  function satProtocol(params, abort) {
    var m = /(\d+)\/(\d+)\/(\d+)\s*$/.exec(params.url);
    if (!m || !satTpl) return Promise.reject(new Error('tuile satellite invalide'));
    var z = +m[1], x = +m[2], y = +m[3], signal = abort && abort.signal;
    // niveau de départ : sous le plus haut ancêtre déjà connu sans donnée (inutile de redemander les niveaux du dessous)
    var lvl = z;
    for (var k = 0; k <= z; k++) if (satGray[satKey(z - k, x >> k, y >> k)]) lvl = z - k - 1;
    var fails = 0;
    function step() {
      var up = z - lvl;
      if (lvl < 0 || up > SAT_UP_MAX) return Promise.reject(new Error('imagerie indisponible ici'));
      var px = x >> up, py = y >> up;
      return (up === 0 ? satFetch(lvl, px, py, signal) : satFetchParent(lvl, px, py)).then(function (buf) {
        if (buf) return up === 0 ? { data: buf } : satCrop(buf, up, x, y);
        satMarkGray(lvl, px, py);
        lvl--;
        return step();
      }, function (err) {
        // en ligne, un échec passager reste une erreur (MapLibre garde le parent déjà affiché) ; hors ligne, les tuiles
        // parentes encore dans le cache de l'app valent mieux que le globe flou
        if (signal && signal.aborted) throw err;
        if (onlineNow() || ++fails > 3) { satFails++; throw err; }
        lvl--;
        return step();
      });
    }
    return step();
  }
  var satProtoOk = false;
  function satInstall() {
    if (satProtoOk) return true;
    try { maplibregl.addProtocol(SAT_PROTO, satProtocol); satProtoOk = true; } catch (e) { }
    return satProtoOk;
  }

  /**
   * Taille de tuile déclarée : MapLibre en déduit le zoom des tuiles demandées (256 → un pixel de tuile par pixel CSS,
   * 128 → deux, 111 → 2,3…) et prend le zoom entier le plus proche, d'où 0,7 à 1,4 fois la densité visée selon le zoom.
   * On vise 1,15 pixel de tuile par pixel physique : jamais sous 0,8 (net à tout zoom, même au pire du réglage ; l'ancien
   * 128 fixe tombait à 0,7 sur un écran 2× et à 0,5 sur un 3×), jamais au-delà de 1,6 (du poids sans gain). Le coût en
   * tuiles suit le carré de ce chiffre : 1,15 ≈ +30 % de tuiles en moyenne par rapport à 1. « lite » : 256.
   */
  function satTileSize() { return Math.round(256 / Math.max(1, dpr() * (tier >= 3 ? 1 : 1.15))); }   // jamais de tuiles plus grossières que l'écran : seul le palier minimal gagne un peu de données

  /**
   * Imagerie Esri : prend le relais du globe embarqué à partir du zoom 2,5 (fondu), avant on reste sur la Terre embarquée
   * (hors ligne, instantané). Deux couches : l'imagerie nette (`nk-sat`) sur une imagerie grossière (`nk-sat-lo`, 4 fois
   * moins fine : 2 à 6 tuiles à l'écran, une centaine de Ko) qui comble les bords quand on fait glisser la carte et le
   * temps que les tuiles nettes arrivent : on voit de l'imagerie un peu floue, jamais le globe embarqué ni du vide.
   */
  function satSpec(lo) {
    var viaProto = satTpl && satInstall();
    return { type: 'raster', tiles: [viaProto ? SAT_PROTO + '://{z}/{x}/{y}' : opts.satellite], tileSize: satTileSize() * (lo ? 4 : 1), minzoom: 2, maxzoom: 19 };
  }
  function addSatellite() {
    // hors ligne aussi : les tuiles encore fraîches dans le cache de l'app (MapHttpCache, 24 h) s'affichent, les autres tombent en
    // erreur sans bruit et la Terre embarquée reste dessous
    if (!idleSent || opts.mode !== 'satellite' || !opts.satellite || map.getSource('nk-sat')) return;
    satTpl = opts.satellite;
    var before = firstOverSat();
    try {
      [true, false].forEach(function (lo) {
        var id = lo ? 'nk-sat-lo' : 'nk-sat';
        map.addSource(id, satSpec(lo));
        map.addLayer({
          id: id, type: 'raster', source: id, minzoom: 2.3,
          paint: { 'raster-fade-duration': 90, 'raster-opacity': ['interpolate', ['linear'], ['zoom'], 2.5, 0, 3.2, 1] }
        }, before);
      });
    } catch (e) { }
  }
  /** Le réseau revient : si des tuiles sont tombées en erreur, on recrée l'imagerie pour les redemander (MapLibre ne le fait pas seul). */
  function satRetry() {
    if (satFails > 0 && map.getSource('nk-sat')) removeSatellite();
    satFails = 0;
    addSatellite();
  }
  function removeSatellite() {
    ['nk-sat', 'nk-sat-lo'].forEach(function (id) {
      if (map.getLayer(id)) map.removeLayer(id);
      if (map.getSource(id)) map.removeSource(id);
    });
  }

  // ---------- style de départ : globe, sans aucun réseau ----------

  var CONTINENTS = [
    ['Afrique', 18, 4, 'Africa'], ['Europe', 15, 52, 'Europe'], ['Asie', 90, 45, 'Asia'], ['Amérique du Nord', -100, 45, 'North America'],
    ['Amérique du Sud', -60, -18, 'South America'], ['Océanie', 135, -25, 'Oceania'], ['Antarctique', 0, -78, 'Antarctica']
  ];
  function firstSources() { return sat() ? ['nk-base', 'nk-places'] : ['nk-land', 'nk-base', 'nk-places']; }
  var SAT_SEA = '#0A3550';   // mer du globe satellite (sous les tuiles, et au-delà du zoom 3 hors ligne)
  var COUNTRY_Z = [1.5, 2, 2.5, 3, 3.4], PLACE_Z = [2.8, 3.3];   // niveaux de basemap/labels.geojson (propriété z)

  function onlineNow() { return navigator.onLine !== false; }
  /** Couleur des terres du style détaillé : son fond en clair, notre brun en sombre et en satellite. */
  function landColor() { return darkLook() ? C.dark.land : (detail.bg || '#F8F4F0'); }

  function rasterPaint() {
    if (sat()) return { 'raster-brightness-min': 0, 'raster-brightness-max': 1, 'raster-saturation': 0, 'raster-contrast': 0 };
    // plan : l'image embarquée ne sert que de texture (ombres des montagnes) posée sur les terres vectorielles, nettes
    return darkLook()
      ? { 'raster-brightness-min': 0, 'raster-brightness-max': 0.75, 'raster-saturation': -1, 'raster-contrast': 0.2 }
      : { 'raster-brightness-min': 0.15, 'raster-brightness-max': 1, 'raster-saturation': -1, 'raster-contrast': 0.25 };
  }
  function reliefOpacity(gone) {
    if (sat()) return 1;
    var o = pal().relief;
    return gone ? ['interpolate', ['linear'], ['zoom'], 3.4, o, 5, 0] : o;
  }

  function skySpec() {
    var light = !darkLook();
    // le halo, c'est le globe : plus discret et sur moins de zooms aux paliers économes ; au palier minimal, plus de passe atmosphère
    // du tout (MapLibre saute le dessin quand atmosphere-blend vaut 0) mais le fond « espace » de la page garde le globe lisible
    var blend = TD().atmo;
    // satellite : l'atmosphère bleue de la Terre vue de l'espace
    if (sat()) return { 'sky-color': '#050d1f', 'horizon-color': '#7DB4FF', 'fog-color': '#0A1B36', 'atmosphere-blend': blend };
    return light
      ? { 'sky-color': '#f4dfc4', 'horizon-color': '#fff8ee', 'fog-color': '#fff8ee', 'atmosphere-blend': blend }
      : { 'sky-color': '#2a1a10', 'horizon-color': '#d98a52', 'fog-color': '#1c130c', 'atmosphere-blend': blend };
  }

  function continentsData() {
    return { type: 'FeatureCollection', features: CONTINENTS.map(function (c) { return { type: 'Feature', geometry: { type: 'Point', coordinates: [c[1], c[2]] }, properties: { name: (en() ? c[3] : c[0]).toUpperCase() } }; }) };
  }
  function labelField() { return en() ? ['coalesce', ['get', 'e'], ['get', 'n']] : ['get', 'n']; }

  function labelLayer(kind, z) {
    var p = pal();
    var id = 'nk-lbl-' + kind + '-' + String(z).replace('.', '_');
    LABEL_IDS.push(id);
    return {
      id: id, type: 'symbol', source: 'nk-labels', minzoom: z, maxzoom: 8,
      filter: ['all', ['==', ['get', 'k'], kind], ['==', ['get', 'z'], z]],
      layout: {
        'text-field': labelField(), 'text-font': font, 'text-max-width': 7, 'text-padding': 8,
        'text-size': kind === 'c' ? ['interpolate', ['linear'], ['zoom'], 1, 10, 4, 14] : 11.5
      },
      paint: { 'text-color': p.label, 'text-halo-color': p.labelHalo, 'text-halo-width': 1.3 }
    };
  }

  function baseStyle() {
    var p = pal();
    // départ minimal : océan + fond raster embarqué. Frontières, étiquettes et continents suivent juste après la première image
    // (addExtras) : le chemin critique du premier affichage ne garde que le fond, les glyphes et les épingles.
    if (sat()) return {
      version: 8, name: 'nutkin-globe',
      projection: { type: 'globe' }, sky: skySpec(), glyphs: LOCAL_GLYPHS,
      // tuiles 256 px (zoom 0-3 d'abord : peu de tuiles pour la première image ; le zoom 4 vient juste après, cf. addFine),
      // taille déclarée selon la densité de l'écran : le zoom 3 embarqué sert dès le zoom 1 de la carte
      sources: { 'nk-base': { type: 'raster', tiles: [BASE + 'basemap/{z}/{x}/{y}.webp'], tileSize: satTileSize(), minzoom: 0, maxzoom: 3 } },
      layers: [
        { id: 'nk-bg', type: 'background', paint: { 'background-color': SAT_SEA } },
        { id: 'nk-base', type: 'raster', source: 'nk-base', paint: Object.assign({ 'raster-opacity': 1, 'raster-fade-duration': 0 }, rasterPaint()) }
      ]
    };
    return {
      version: 8, name: 'nutkin-globe',
      projection: { type: 'globe' }, sky: skySpec(), glyphs: LOCAL_GLYPHS,
      sources: {
        'nk-land': { type: 'geojson', data: BASE + 'basemap/land.geojson', tolerance: 0.6, buffer: 16 },
        'nk-lakes': { type: 'geojson', data: BASE + 'basemap/lakes.geojson', tolerance: 0.6, buffer: 16 },
        'nk-base': { type: 'raster', tiles: [BASE + 'basemap/{z}/{x}/{y}.webp'], tileSize: 256, minzoom: 0, maxzoom: 3 }
      },
      // la mer (fond), les terres et les lacs en vecteurs (côtes nettes à toute taille), le relief en texture légère
      layers: [
        { id: 'nk-bg', type: 'background', paint: { 'background-color': p.bg } },
        { id: 'nk-land', type: 'fill', source: 'nk-land', paint: { 'fill-color': p.landFill, 'fill-antialias': true } },
        { id: 'nk-lakes', type: 'fill', source: 'nk-lakes', paint: { 'fill-color': p.lakeFill } },
        { id: 'nk-base', type: 'raster', source: 'nk-base', paint: Object.assign({ 'raster-opacity': reliefOpacity(false), 'raster-fade-duration': 0, 'raster-opacity-transition': { duration: 600, delay: 0 } }, rasterPaint()) }
      ]
    };
  }

  /**
   * Zoom 4 du globe embarqué (256 tuiles, 0,65 Mo), posé sur le zoom 3 après la première image : l'image de départ reste
   * légère (peu de tuiles à décoder), puis la Terre se précise en fondu. Hors ligne c'est lui qu'on voit de zoom 2 à 4,
   * net, avant (et sans) l'imagerie en ligne.
   */
  function addFine() {
    if (!sat() || map.getSource('nk-base4')) return;
    var ls = map.getStyle().layers || [], before;
    for (var i = 0; i < ls.length - 1; i++) if (ls[i].id === 'nk-base') { before = ls[i + 1].id; break; }
    map.addSource('nk-base4', { type: 'raster', tiles: [BASE + 'basemap/{z}/{x}/{y}.webp'], tileSize: satTileSize(), minzoom: 4, maxzoom: 4 });
    map.addLayer({ id: 'nk-base4', type: 'raster', source: 'nk-base4', paint: { 'raster-fade-duration': 300 } }, before);
  }

  var extrasAdded = false;
  /** Frontières, noms de pays et de villes, continents (GeoJSON embarqués), sous les épingles. */
  function addExtras() {
    if (extrasAdded || !map || !styleLoaded) return;
    extrasAdded = true;
    var p = pal();
    LABEL_IDS = [];
    try { addFine(); } catch (e) { }
    try {
      map.addSource('nk-borders', { type: 'geojson', data: BASE + 'basemap/borders.geojson' });
      map.addSource('nk-labels', { type: 'geojson', data: BASE + 'basemap/labels.geojson' });
      map.addSource('nk-continents', {
        type: 'geojson',
        data: continentsData()
      });
      var before = 'nk-me-halo';
      map.addLayer({
        id: 'nk-borders', type: 'line', source: 'nk-borders', layout: { 'line-join': 'round' },
        paint: { 'line-color': p.nkBorder, 'line-width': ['interpolate', ['linear'], ['zoom'], 1, 0.5, 4, 1.1] }
      }, before);
      map.addLayer({
        id: 'nk-continents', type: 'symbol', source: 'nk-continents', maxzoom: 3.2,
        layout: { 'text-field': ['get', 'name'], 'text-font': font, 'text-size': 14, 'text-letter-spacing': 0.28 },
        paint: { 'text-color': p.continent, 'text-halo-color': 'rgba(0,0,0,0.25)', 'text-halo-width': 1 }
      }, before);
      COUNTRY_Z.forEach(function (z) { map.addLayer(labelLayer('c', z), before); });
      PLACE_Z.forEach(function (z) { map.addLayer(labelLayer('p', z), before); });
    } catch (e) { }
    syncLocal();
  }

  /** Couleurs de l'app selon le thème (clair / sombre), sans recharger quoi que ce soit. */
  function applyTheme() {
    if (!map || !styleLoaded) return;
    var p = pal();
    pset('nk-bg', 'background-color', sat() ? SAT_SEA : rasterGone ? ['interpolate', ['linear'], ['zoom'], 3.4, p.bg, 5, landColor()] : p.bg);
    var rp = rasterPaint();
    Object.keys(rp).forEach(function (k) { pset('nk-base', k, rp[k]); });
    pset('nk-base', 'raster-opacity', reliefOpacity(rasterGone));
    pset('nk-land', 'fill-color', p.landFill); pset('nk-lakes', 'fill-color', p.lakeFill);
    pset('nk-borders', 'line-color', p.nkBorder);
    pset('nk-continents', 'text-color', p.continent);
    LABEL_IDS.forEach(function (id) { pset(id, 'text-color', p.label); pset(id, 'text-halo-color', p.labelHalo); });
    pset('nk-me-halo', 'circle-color', p.blue);
    pset('nk-route-casing', 'line-color', p.halo);
    ['nk-pins', 'nk-pin-selected'].forEach(function (id) {
      pset(id, 'text-color', p.ink); pset(id, 'text-halo-color', p.halo); lset(id, 'text-field', pinTextField());
    });
    applySky();
  }

  /** Étiquettes et frontières embarquées : seules au départ, puis remplacées par celles du style détaillé. */
  function syncLocal() {
    if (!map || !styleLoaded) return;
    var gone = detail.ready && detail.swapped;
    var places = TD().places;
    lset('nk-borders', 'visibility', gone ? 'none' : 'visible');
    LABEL_IDS.forEach(function (id) { lset(id, 'visibility', gone || (!places && id.indexOf('nk-lbl-p-') === 0) ? 'none' : 'visible'); });
    // le fond embarqué s'efface en douceur quand on s'approche (si le détail est là) ; sinon il reste, même flou.
    // En satellite il reste dessous : l'imagerie le couvre, et sans réseau on garde au moins la Terre (floue)
    if (gone !== rasterGone && !sat()) {
      rasterGone = gone;
      pset('nk-base', 'raster-opacity', reliefOpacity(gone));
      ['nk-land', 'nk-lakes'].forEach(function (id) { pset(id, 'fill-opacity', gone ? ['interpolate', ['linear'], ['zoom'], 3.4, 1, 5, 0] : 1); });
      ['nk-base', 'nk-land', 'nk-lakes'].forEach(function (id) { try { map.setLayerZoomRange(id, 0, gone ? 5.5 : 24); } catch (e) { } });
      // le style détaillé dessine les terres avec son fond (qu'on n'ajoute pas) : notre fond passe de la mer à la terre
      // pendant que nos terres s'effacent, sinon les continents prendraient la couleur de la mer
      pset('nk-bg', 'background-color', gone ? ['interpolate', ['linear'], ['zoom'], 3.4, pal().bg, 5, landColor()] : pal().bg);
    }
  }

  // ---------- couches de l'app (ajoutées au style de départ, jamais retirées) ----------

  var BADGE = [19, -50];   // pastille du nombre : coin haut droit de l'image du groupe (px écran)
  function addLayers() {
    var p = pal();
    map.addSource('nk-me', { type: 'geojson', data: { type: 'FeatureCollection', features: [] } });
    map.addLayer({ id: 'nk-me-halo', type: 'circle', source: 'nk-me', paint: { 'circle-color': p.blue, 'circle-opacity': 0.2, 'circle-radius': 20 } });
    map.addLayer({ id: 'nk-me', type: 'circle', source: 'nk-me', paint: { 'circle-color': '#4A86FF', 'circle-radius': 9, 'circle-stroke-color': '#FFFFFF', 'circle-stroke-width': 4 } });
    map.addSource('nk-route', { type: 'geojson', data: routeData(), tolerance: 0.6 });
    map.addLayer({ id: 'nk-route-casing', type: 'line', source: 'nk-route', layout: { 'line-join': 'round', 'line-cap': 'round' }, paint: { 'line-color': p.halo, 'line-width': 6.5, 'line-opacity': 0.9 } });
    map.addLayer({ id: 'nk-route', type: 'line', source: 'nk-route', layout: { 'line-join': 'round', 'line-cap': 'round' }, paint: { 'line-color': '#E8590C', 'line-width': 3, 'line-dasharray': [1.4, 1.8] } });
    map.addSource('nk-places', { type: 'geojson', data: features(), cluster: true, clusterMaxZoom: 11, clusterRadius: TD().cluster, buffer: 32, tolerance: 1,
      // l'image d'un des lieux du groupe (sa photo si elle est chargée, sinon sa goutte emoji) : c'est elle qu'on voit, pas un rond
      clusterProperties: { ci: [['case', ['!=', ['accumulated'], ''], ['accumulated'], ['get', 'ci']], ['case', ['!=', ['get', 'ph'], ''], ['get', 'ph'], ['get', 'icon']]] } });
    map.addSource('nk-sel', { type: 'geojson', data: selFeatures() });
    // groupe de lieux : la photo d'un des lieux, et le nombre dans une pastille blanche en haut à droite
    map.addLayer({
      id: 'nk-cluster-photo', type: 'symbol', source: 'nk-places', filter: ['has', 'point_count'],
      layout: { 'icon-image': ['get', 'ci'], 'icon-size': 1.12, 'icon-anchor': 'bottom', 'icon-allow-overlap': true, 'icon-ignore-placement': true }
    });
    map.addLayer({
      id: 'nk-clusters', type: 'circle', source: 'nk-places', filter: ['has', 'point_count'],
      paint: { 'circle-color': '#FFFFFF', 'circle-radius': ['step', ['get', 'point_count'], 10.5, 10, 12.5, 100, 15], 'circle-stroke-color': 'rgba(35,28,21,0.18)', 'circle-stroke-width': 1.5, 'circle-translate': BADGE }
    });
    map.addLayer({
      id: 'nk-cluster-count', type: 'symbol', source: 'nk-places', filter: ['has', 'point_count'],
      layout: { 'text-field': ['to-string', ['get', 'point_count']], 'text-font': boldFont, 'text-size': 12.5, 'text-allow-overlap': true, 'text-ignore-placement': true },
      paint: { 'text-color': '#231C15', 'text-translate': BADGE }
    });
    function pinLayer(id, sel) {
      var spec = {
        id: id, type: 'symbol', source: sel ? 'nk-sel' : 'nk-places',
        layout: {
          // la photo de la trouvaille quand elle est chargée, sinon la goutte emoji
          'icon-image': ['case', ['!=', ['get', 'ph'], ''], ['get', 'ph'], ['get', 'icon']], 'icon-size': sel ? 1.35 : 1, 'icon-anchor': 'bottom', 'icon-allow-overlap': true, 'icon-ignore-placement': true,
          'text-field': pinTextField(),
          'text-font': font, 'text-size': sel ? 16 : 13, 'text-anchor': 'top', 'text-justify': 'center',
          'text-offset': [0, 0.35], 'text-optional': true, 'text-max-width': 10, 'text-allow-overlap': sel, 'text-padding': 4
        },
        paint: {
          'text-color': p.ink, 'text-halo-color': p.halo, 'text-halo-width': 2,
          // l'épingle d'origine se masque quand elle est choisie (feature-state, voir applySelection) : la grande prend sa place
          'text-opacity': sel ? 1 : ['interpolate', ['linear'], ['zoom'], 8, 0, 9.5, ['case', ['boolean', ['feature-state', 'sel'], false], 0, 1]]
        }
      };
      if (!sel) spec.paint['icon-opacity'] = ['case', ['boolean', ['feature-state', 'sel'], false], 0, 1];
      if (!sel) spec.filter = pinsFilter();
      return spec;
    }
    map.addLayer(pinLayer('nk-pins', false));
    map.addLayer(pinLayer('nk-pin-selected', true));
    if (me) showMe();
  }

  function refresh() {
    if (!styleLoaded || !map) return;
    syncImages();
    var src = map.getSource('nk-places');
    if (src) src.setData(features());
    applySelection();
  }

  function applySky() {
    try { if (!map.getProjection || (map.getProjection() || {}).type !== 'globe') map.setProjection({ type: 'globe' }); } catch (e) { }
    try { map.setSky(skySpec()); } catch (e) { }
  }

  // ---------- détails : le style CARTO / OpenFreeMap, ajouté couche par couche après la première image ----------

  function fetchJson(url) {
    return fetchRead(url, NET_TIMEOUT, null, function (r) { if (!r.ok) throw new Error('http ' + r.status); return r.json(); });
  }

  /** Charge d'avance les glyphes latins du style détaillé : les épingles gardent leur texte quand on change de serveur de glyphes. */
  function preloadGlyphs(glyphs, fonts) {
    if (!glyphs) return Promise.resolve();
    var names = [fonts.regular.join(',')];
    if (fonts.bold.join(',') !== names[0]) names.push(fonts.bold.join(','));
    return Promise.all(names.map(function (n) {
      return fetchRead(glyphs.replace('{fontstack}', encodeURIComponent(n)).replace('{range}', '0-255'), NET_TIMEOUT, null, function (r) { return r.arrayBuffer(); }).catch(function () { return null; });
    }));
  }

  /** Planifie le chargement du détail : seulement après la première image, en ligne, carte à l'écran. */
  function scheduleDetail(delay) {
    clearTimeout(detail.timer);
    if (!map || !idleSent || detail.ready || detail.loading || !onlineNow()) return;
    detail.timer = setTimeout(loadDetail, delay == null ? 700 : delay);
  }

  function loadDetail() {
    if (!map || !idleSent || detail.ready || detail.loading || !onlineNow()) return;
    if (paused || !shown) return;                        // reprise : resume() replanifie
    var url = styleUrl(), gen = ++detail.gen;
    detail.loading = true;
    fetchJson(url).then(function (st) {
      if (gen !== detail.gen) return;
      var fonts = pickDetailFonts(st.layers);
      return preloadGlyphs(st.glyphs, fonts).then(function () { if (gen === detail.gen) installDetail(st, url, fonts, gen); });
    }).catch(function () {
      if (gen !== detail.gen) return;
      detail.loading = false;
      if (++detail.tries <= 3) scheduleDetail(6000 * detail.tries);
    });
  }

  function installDetail(st, url, fonts, gen) {
    addExtras();                       // ancres des couches (nk-borders, nk-continents) : au cas où la première image n'a pas eu lieu
    detail.url = url;
    var srcs = st.sources || {}, keep = {};
    Object.keys(srcs).forEach(function (k) {
      if (srcs[k] && srcs[k].type === 'vector') {
        try { map.addSource('d-' + k, srcs[k]); detail.sources.push('d-' + k); keep[k] = true; } catch (e) { }
      }
    });
    if (st.sprite) { try { map.setSprite(st.sprite); } catch (e) { } }
    var bgLayer = (st.layers || []).filter(function (l) { return l.type === 'background'; })[0];
    var bgColor = bgLayer && bgLayer.paint && bgLayer.paint['background-color'];
    detail.bg = typeof bgColor === 'string' ? bgColor : null;
    var layers = (st.layers || []).filter(function (l) { return l.type !== 'background' && l.type !== 'raster' && l.source && keep[l.source]; });
    // satellite : ni sols, ni eaux, ni bâtiments (l'imagerie les montre) ; seulement routes, frontières et noms
    if (sat()) layers = layers.filter(function (l) { return l.type === 'symbol' || isRoad(l) || (l.type === 'line' && isBoundary(l)); });
    var flat = layers.filter(function (l) { return l.type !== 'symbol'; });
    var syms = layers.filter(function (l) { return l.type === 'symbol'; });
    var i = 0;
    function addOne(l, before) {
      var spec = JSON.parse(JSON.stringify(l));
      spec.source = 'd-' + l.source;
      try {
        map.addLayer(spec, before); detail.ids.push(l.id);
        DL.push({ id: l.id, type: l.type, minzoom: l.minzoom, maxzoom: l.maxzoom });
        if (l.type !== 'symbol') restyleLayer(DL[DL.length - 1]);      // dès l'ajout : pas d'image avec une route non réglée
      } catch (e) { }
    }
    // fonds, routes… sous le fond embarqué (il s'efface en fondu) ; frontières au-dessus du satellite ; étiquettes sous les épingles
    function chunk() {
      if (gen !== detail.gen) return;
      // petites tranches : une couche coûte ~1 ms à ajouter ; pendant un geste on en ajoute encore moins à la fois
      var per = map.isMoving() ? Math.max(3, TD().chunk >> 1) : TD().chunk;
      for (var n = 0; i < flat.length && n < per; n++, i++) {
        var l = flat[i];
        // routes et frontières au-dessus de l'imagerie ; le reste (plan) sous le fond embarqué
        addOne(l, (l.type === 'line' && isBoundary(l)) || (isRoad(l) && sat()) ? 'nk-borders' : (map.getLayer('nk-land') ? 'nk-land' : 'nk-base'));
      }
      if (i < flat.length) { setTimeout(chunk, map.isMoving() ? 48 : 16); return; }
      finish();
    }
    function finish() {
      if (gen !== detail.gen) return;
      useFonts(fonts.regular, fonts.bold, st.glyphs);
      syms.forEach(function (l) { addOne(l, 'nk-continents'); });
      detail.ready = true; detail.loading = false; detail.tries = 0; detail.swapped = false;
      restyle();
      send({ type: 'detail' });
      // quand les tuiles du détail sont là (ou au bout de 4 s), on retire les étiquettes embarquées et le fond s'efface
      var done = false;
      var swapAt = 0;
      function swapCheck() {
        if (done || gen !== detail.gen) { map.off('render', swapCheck); return; }
        var now = performance.now();
        if (now - swapAt < 250) return;        // areTilesLoaded() parcourt toutes les tuiles : pas à chaque image
        swapAt = now;
        if (map.isStyleLoaded() && map.areTilesLoaded()) swap();
      }
      function swap() {
        if (done) return;
        done = true; map.off('render', swapCheck);
        if (gen !== detail.gen) return;
        detail.swapped = true;
        syncLocal();
      }
      map.on('render', swapCheck);
      setTimeout(swap, 4000);
      map.triggerRepaint();
    }
    chunk();
  }

  /** Retire le style détaillé (changement clair ↔ sombre) : le globe embarqué reprend, les épingles ne bougent pas. */
  function teardownDetail() {
    detail.gen++;
    clearTimeout(detail.timer);
    detail.loading = false;
    detail.ids.slice().reverse().forEach(function (id) { if (map.getLayer(id)) map.removeLayer(id); });
    detail.sources.forEach(function (id) { if (map.getSource(id)) map.removeSource(id); });
    detail.ids = []; detail.sources = []; DL = [];
    detail.ready = false; detail.swapped = false; originals = {}; cur = {};
    useFonts(LOCAL_FONT, LOCAL_BOLD, LOCAL_GLYPHS);
    syncLocal();
  }

  // ---------- rotation d'accueil : 8 s au plus, jamais cachée, stoppée au premier toucher ----------

  function startSpin(ms) {
    if (!ms || !opts.spin || touched || paused || spinning) return;
    spinUntil = performance.now() + ms;
    spinning = true;
    step();
  }
  function step() {
    if (!spinning || !map) return;
    if (paused || touched || performance.now() > spinUntil || map.getZoom() > 3.5) { spinning = false; return; }
    var c = map.getCenter();
    // un petit pas animé : MapLibre ne dessine que pendant le mouvement
    map.easeTo({ center: [c.lng + 3, c.lat], duration: 1000, easing: function (t) { return t; }, essential: false });
    map.once('moveend', function () { setTimeout(step, 0); });
  }
  function stopSpin(user) {
    spinning = false;
    if (user && !touched) { touched = true; send({ type: 'userInteracted' }); }
  }

  // ---------- moteur adaptatif : paliers de coût et réglage continu ----------

  /*
   * Quatre paliers, du plus riche (0) au plus économe (3). AUCUN ne touche à la netteté : densité de pixels native (≤ 2),
   * mêmes tuiles, mêmes polices. Ils règlent seulement ce qui coûte du CPU, du GPU ou de la mémoire :
   *   atmo        halo atmosphérique du globe (passe plein écran) : complet / réduit / mince / absent
   *   aa          antialiasing MSAA (contexte WebGL : fixé à la création de la carte, d'après le palier de DÉPART)
   *   cluster     rayon de regroupement des épingles en px (plus large = moins de symboles dessinés)
   *   photos      épingles photo gardées en mémoire (les plus proches du centre d'abord)
   *   cache       tuiles gardées hors écran, par source
   *   fade        fondu des étiquettes PENDANT un mouvement (ms) : MapLibre ne replace alors les étiquettes que toutes les ~fade ms au lieu
   *               de chaque image (mesuré : –20 % de JS par image en pan, –50 % en zoom) ; à l'arrêt il retombe à 0 : une épingle choisie apparaît tout de suite
   *   cancelZoom  annule les requêtes de tuiles en attente pendant un zoom (moins de travail, des trous possibles en dézoomant)
   *   poi…minorSym  zoom d'apparition des lieux, des routes secondaires et principales, des bâtiments, des petits noms ;
   *   textPad     marge entre étiquettes (plus grande = moins d'étiquettes à placer à chaque image)
   *   places/casings/bridges/extras  noms de villes embarqués, liserés de routes, ponts, écussons / sens uniques / aéroports
   *   chunk       couches du style détaillé ajoutées par tranche ; anim : échelle des durées d'animation ; spin / fly : rotation
   *               d'accueil (ms) et durée maximale d'un vol (ms, 0 = libre)
   *   0 riche       tout, noms et routes dès les petits zooms
   *   1 équilibré   halo réduit, routes secondaires un zoom plus tard, 100 photos
   *   2 sobre       halo mince, sans antialiasing, peu de noms, sans liserés ni ponts ni écussons, regroupement large, 60 photos, animations plus courtes
   *   3 minimal     sans halo, routes principales seules, très peu de noms, 36 photos, cache de 24 tuiles, pas de rotation d'accueil
   */
  var ATMO = [
    ['interpolate', ['linear'], ['zoom'], 0, 1, 5, 1, 7, 0],
    ['interpolate', ['linear'], ['zoom'], 0, 0.7, 3.5, 0.7, 5, 0],
    ['interpolate', ['linear'], ['zoom'], 0, 0.5, 2.8, 0.5, 4, 0],
    0
  ];
  var TIERS = [
    { name: 'riche', atmo: ATMO[0], aa: true, cluster: 50, photos: 150, cache: 180, cancelZoom: true, fade: 100, poi: 13, minorRoad: 11, majorRoad: 5, building: 14, textPad: 4, minorSym: 0, places: true, casings: true, bridges: true, extras: true, chunk: 24, anim: 1, spin: 8000, fly: 0 },
    { name: 'équilibré', atmo: ATMO[1], aa: true, cluster: 60, photos: 100, cache: 110, cancelZoom: true, fade: 120, poi: 14, minorRoad: 12, majorRoad: 6, building: 15, textPad: 6, minorSym: 0, places: true, casings: true, bridges: true, extras: true, chunk: 16, anim: 1, spin: 8000, fly: 0 },
    { name: 'sobre', atmo: ATMO[2], aa: false, cluster: 72, photos: 60, cache: 40, cancelZoom: true, fade: 150, poi: 15, minorRoad: 13, majorRoad: 7, building: 15, textPad: 8, minorSym: 6, places: false, casings: false, bridges: false, extras: false, chunk: 10, anim: 0.8, spin: 4000, fly: 4500 },
    { name: 'minimal', atmo: ATMO[3], aa: false, cluster: 90, photos: 36, cache: 24, cancelZoom: true, fade: 200, poi: 16, minorRoad: 14, majorRoad: 8, building: 16, textPad: 10, minorSym: 8, places: false, casings: false, bridges: false, extras: false, chunk: 6, anim: 0.65, spin: 0, fly: 3200 }
  ];
  var tier = 1;                         // palier courant
  function TD() { return TIERS[tier]; }
  /** Durée d'animation à l'échelle du palier (plus courte = moins d'images à dessiner sur un téléphone lent). */
  function dur(ms) { return Math.round(ms * TD().anim); }

  var JANK = 25;                        // une image de plus de 25 ms = saccade (moins de 40 images/s), sur 60, 90 ou 120 Hz
  var HEAVY = 120;                      // un à-coup franc (compilation de shader, ramasse-miettes, grosse tuile)
  var eng = {
    min: 0,                             // palier le plus riche permis (indication « lite » du natif)
    hz: 60,                             // rafraîchissement de l'écran, estimé d'après les images des gestes
    ring: [],                           // [t0, dt0, t1, dt1…] : intervalles entre images pendant les gestes (800 dernières)
    seg: 0, total: 0, lastRender: 0, lastEval: 0, started: 0, idleAt: 0, changedAt: 0, lastDown: -1e9, lostAt: -1e9,
    pending: -1, pendingWhy: '', pendingAt: 0, probation: null, burn: {}, fails: {}, saved: false,
    log: [], longs: [], sim: null, device: null
  };
  function nowMs() { return eng.sim ? eng.sim.now : performance.now(); }

  // --- départ : ce que le téléphone laisse deviner, puis ce que ce téléphone a prouvé la dernière fois ---

  function memGb() { var hw = opts.hw || {}; return hw.ramMb ? hw.ramMb / 1024 : (navigator.deviceMemory || 0); }
  /**
   * Palier de départ d'après le matériel. navigator.deviceMemory arrondit à la puissance de 2 inférieure (2 = 2 à 3 Go,
   * 4 = 4 à 7 Go, 8 = 8 Go et plus) ; le natif peut envoyer la RAM exacte (hw.ramMb). Peu de cœurs, vieil Android ou vieille
   * WebView : un palier de plus. Les cœurs ne disent presque rien (8 cœurs même en entrée de gamme) : ils ne servent qu'à
   * repérer les 4 cœurs ou moins.
   */
  function deviceTier() {
    var nav = navigator, ua = nav.userAgent || '', hw = opts.hw || {};
    var mem = memGb(), cores = hw.cores || nav.hardwareConcurrency || 4;
    var t = 1;
    if (mem) t = mem <= 2.5 ? 3 : mem <= 3.5 ? 2 : mem >= 7 ? 0 : 1;
    var and = /Android (\d+)/.exec(ua);
    if (and && +and[1] <= 8) t = Math.max(t, 2);
    if (cores <= 4) t++;
    var ch = /Chrome\/(\d+)/.exec(ua);
    if (ch && +ch[1] < 90) t++;
    if (hw.lowRam) t = Math.max(t, 3);
    return Math.max(0, Math.min(3, t));
  }
  var STORE = 'nk-map-tier';
  /** Le dernier palier tenu sur CE téléphone (mesure réelle > estimation). Le stockage peut être vide ou refusé : on s'en passe. */
  function storedTier() {
    try {
      var o = JSON.parse(localStorage.getItem(STORE) || 'null');
      if (o && o.v === 1 && o.t >= 0 && o.t <= 3 && Date.now() - o.at < 45 * 864e5) return o;
    } catch (e) { }
    return null;
  }
  function saveTier(why) {
    try { localStorage.setItem(STORE, JSON.stringify({ v: 1, t: tier, hz: eng.hz, at: Date.now(), why: why })); } catch (e) { }
  }
  /** « lite » du natif = téléphone modeste (peu de RAM, Android ancien) : jamais le palier 0 ; le 1 seulement s'il a assez de mémoire. */
  function liteMin() { return memGb() > 3.5 ? 1 : 2; }
  function chooseStart() {
    var h = deviceTier(), st = storedTier();
    var t = st ? st.t : h;
    eng.min = 0;
    if (opts.quality === 'lite') { eng.min = liteMin(); if (!st) t = Math.max(t, 2); }
    if (st && st.hz) eng.hz = st.hz;
    var hz = (opts.hw || {}).hz;
    if (hz > 0 && !st) eng.hz = hz > 100 ? 120 : hz > 75 ? 90 : 60;
    eng.device = { heuristic: h, stored: st ? st.t : null, mem: memGb(), cores: (opts.hw || {}).cores || navigator.hardwareConcurrency || null, dpr: window.devicePixelRatio || 1 };
    return Math.max(eng.min, Math.min(3, t));
  }

  // --- travail différé : jamais pendant un geste ---

  /** Doigts posés (tactile ou souris) : le travail différé et les changements de palier attendent qu'ils se lèvent. */
  function trackTouches() {
    var opt = { passive: true, capture: true };
    function t(e) { fingers = e.touches ? e.touches.length : 0; lastUser = fingersAt = performance.now(); }
    ['touchstart', 'touchend', 'touchcancel'].forEach(function (n) { document.addEventListener(n, t, opt); });
    document.addEventListener('mousedown', function () { fingers = 1; lastUser = fingersAt = performance.now(); }, opt);
    document.addEventListener('mouseup', function () { fingers = 0; lastUser = performance.now(); }, opt);
    // un doigt qui bouge garde le compteur « frais » (voir isCalm) ; un touchend perdu ne le bloque plus au-delà de 5 s
    ['touchmove', 'mousemove'].forEach(function (n) { document.addEventListener(n, function () { if (fingers > 0) fingersAt = performance.now(); }, opt); });
    document.addEventListener('wheel', function () { lastUser = performance.now(); }, opt);
  }

  var idleQ = [], idleWait = false, fingers = 0, fingersAt = 0, lastUser = 0;
  /** Le doigt est levé, la carte ne bouge plus (la rotation d'accueil automatique ne compte pas) depuis [ms] (220 par défaut). */
  function isCalm(ms) {
    if (eng.sim) return true;
    if (fingers > 0) {
      if (performance.now() - fingersAt < 5000) return false;
      fingers = 0;                       // aucun événement de doigt depuis 5 s : un touchend s'est perdu, ne pas bloquer le travail différé
    }
    if (map && map.isMoving() && !spinning) return false;
    return performance.now() - lastUser > (ms == null ? 220 : ms);
  }
  /**
   * File des petits travaux qui ne doivent pas gêner un geste (photos, mise à jour des épingles, changement de palier…).
   * Exécutés dans les temps morts du navigateur (requestIdleCallback), une tranche de quelques ms à la fois, et seulement
   * quand la carte est au calme ; sinon on attend la fin du geste.
   */
  function later(fn) { idleQ.push(fn); pumpSoon(); }
  function pumpSoon() {
    if (idleWait || !idleQ.length || paused || !map) return;
    idleWait = true;
    function run(dl) {
      idleWait = false;
      if (paused || !map) return;
      if (!isCalm()) { idleWait = true; setTimeout(function () { idleWait = false; pumpSoon(); }, 180); return; }
      var t0 = performance.now(), budget = dl && dl.timeRemaining ? Math.max(3, Math.min(dl.timeRemaining(), 8)) : 6;
      while (idleQ.length && performance.now() - t0 < budget) {
        var f = idleQ.shift();
        try { f(); } catch (e) { }
      }
      if (idleQ.length) pumpSoon();
    }
    if (window.requestIdleCallback) window.requestIdleCallback(run, { timeout: 400 });
    else setTimeout(run, 40);
  }

  // --- mesure : la durée réelle des images PENDANT les gestes (pas une sonde de 2 s au départ) ---

  /** Une image dessinée. Seules comptent celles d'un mouvement continu (geste, inertie, vol) ; les 3 premières d'un mouvement sont ignorées. */
  function onRender() {
    var now = performance.now(), prev = eng.lastRender;
    eng.lastRender = now;
    if (eng.sim || !prev || paused || !shown || !map) return;
    var dt = now - prev;
    if (dt > 1000 || !map.isMoving()) { eng.seg = 0; return; }
    if (++eng.seg <= 3) return;
    sample(now, dt);
  }
  function sample(now, dt) {
    var r = eng.ring;
    r.push(now, dt);
    eng.total++;
    if (r.length > 1600) r.splice(0, r.length - 1600);
    if (now - eng.lastEval >= 500) evaluate(now);
  }
  /**
   * Images mesurées sur les dernières `span` ms ; avec `minN`, la fenêtre s'allonge jusqu'à ce nombre d'images (au plus `maxAge` ms
   * en arrière) : sur un appareil où une image dure plus de 170 ms, 2 s ne contiennent jamais 12 images et le moteur serait aveugle.
   */
  function windowStats(now, span, minN, maxAge) {
    var r = eng.ring, from = now - span, old = now - (maxAge || span), d = [], late = 0, heavy = 0;
    for (var i = r.length - 2; i >= 0 && (r[i] >= from || (d.length < (minN || 0) && r[i] >= old)); i -= 2) {
      var x = r[i + 1];
      d.push(x);
      if (x > JANK) late++;
      if (x > HEAVY) heavy++;
    }
    d.sort(function (a, b) { return a - b; });
    var n = d.length;
    return { n: n, med: n ? d[n >> 1] : 0, p90: n ? d[Math.floor(n * 0.9)] : 0, late: late, heavy: heavy, share: n ? late / n : 0 };
  }
  /** 60, 90 ou 120 Hz (72 et 144 aussi) : le plus petit intervalle courant entre deux images en plein geste donne la période de l'écran. */
  function detectHz() {
    var r = eng.ring, d = [];
    for (var i = 1; i < r.length; i += 2) if (r[i] < 40) d.push(r[i]);
    if (d.length < 40) return;
    d.sort(function (a, b) { return a - b; });
    var v = d[Math.floor(d.length * 0.1)], best = 0, bd = 1e9;
    [144, 120, 90, 72, 60].forEach(function (h) { var e = Math.abs(v - 1000 / h) / (1000 / h); if (e < bd) { bd = e; best = h; } });
    if (bd < 0.18) eng.hz = best;
  }

  // --- décision : descente vite, remontée prudente ---

  /**
   * Toutes les 500 ms de mouvement, sur les 2 dernières secondes (ou les 12 dernières images si l'appareil en fait moins de 12 en 2 s) :
   *   descente d'un palier (de deux si c'est franchement mauvais) si ≥ 25 % des images dépassent 25 ms, ou médiane > 30 ms,
   *   ou 2 à-coups de plus de 120 ms (hors échauffement : les premières secondes compilent les shaders).
   * Elle n'est appliquée qu'au prochain moment calme : jamais de changement visible sous le doigt.
   */
  function evaluate(now) {
    eng.lastEval = now;
    detectHz();
    if (eng.frozen) return;
    if (!eng.saved && eng.total > 0 && now - eng.changedAt > 30000 && eng.ring.length >= 400) { eng.saved = true; saveTier('stable'); }
    var w = windowStats(now, 2000, 12, 8000);     // 2 s, ou les 12 dernières images si l'appareil est trop lent pour en faire 12 en 2 s
    if (w.n >= 12) {
      var warm = now - eng.idleAt < 3000 || eng.total < 40;
      var hurt = warm ? (w.share >= 0.5 || w.med > 40) : (w.share >= 0.25 || w.med > 30 || w.heavy >= 2);
      if (hurt) {
        var severe = w.med > 50 || w.share >= 0.6;
        if (eng.pending < 0) requestTier(tier + (severe ? 2 : 1), 'saccades ' + Math.round(w.share * 100) + '% méd ' + Math.round(w.med) + ' ms');
        else if (eng.pending > tier && eng.pending < 3 && now - eng.pendingAt > 2000 && w.share >= 0.4) requestTier(eng.pending + 1, 'saccades');
        return;
      }
    }
    promoCheck(now);
  }
  function recentLong(now, span, min) {
    for (var i = eng.longs.length - 1; i >= 0; i--) if (eng.longs[i].t > now - span && eng.longs[i].dur >= min) return true;
    return false;
  }
  /**
   * Remontée d'un palier, seulement si TOUT est au vert : 20 s d'usage, 45 s depuis le dernier changement (90 s depuis une
   * descente), ≥ 120 images de geste sur les 40 dernières secondes, 90e centile ≤ 1,25 période d'écran (au moins 13,5 ms),
   * moins de 2 % de saccades, aucun à-coup franc ni tâche longue de 100 ms, pas de perte de contexte WebGL récente.
   * Un palier retrouvé puis quitté dans les 25 s est « brûlé » : 5 min, puis 10, 20…, jamais plus après 3 échecs (pas de yo-yo).
   */
  function promoCheck(now) {
    if (eng.pending >= 0 || tier <= eng.min || !map || paused) return;
    var up = tier - 1;
    if ((eng.burn[up] || 0) > now) return;
    if (now - eng.started < 20000 || now - eng.changedAt < 45000 || now - eng.lastDown < 90000) return;
    var w = windowStats(now, 40000);
    if (w.n < 120) return;
    if (w.p90 > Math.max(1.25 * 1000 / eng.hz, 13.5) || w.share > 0.02 || w.heavy > 0) return;
    if (recentLong(now, 20000, 100) || now - eng.lostAt < 300000) return;
    eng.probation = { tier: up, until: now + 25000 };
    requestTier(up, 'marge ' + Math.round(w.p90) + ' ms au 90e centile');
  }
  function requestTier(t, why) {
    var now = nowMs();
    t = Math.max(eng.min, Math.min(3, t));
    if (t > tier) {
      if (eng.probation && eng.probation.tier === tier && now < eng.probation.until) {
        var f = eng.fails[tier] = (eng.fails[tier] || 0) + 1;
        eng.burn[tier] = f >= 3 ? Infinity : now + Math.min(3600e3, 300e3 * Math.pow(2, f - 1));
      }
      eng.probation = null;
      eng.lastDown = now;
      if (eng.pending >= t) return;
    } else if (t < tier) {
      if (eng.pending >= 0) return;
    } else if (eng.pending < 0) return;
    eng.pending = t; eng.pendingWhy = why; eng.pendingAt = now;
    later(applyPending);
  }
  function applyPending() {
    if (eng.pending < 0 || !map) return;
    var t = Math.max(eng.min, Math.min(3, eng.pending));
    eng.pending = -1;
    if (t !== tier) setTier(t, eng.pendingWhy);
  }

  // --- application d'un palier ---

  /** Taille du cache de tuiles de chaque source (réglage interne de MapLibre, protégé : sans lui le cache garde sa taille de départ). */
  function setTileCache(n) {
    try {
      var st = map.style, tm = st && (st.tileManagers || st.sourceCaches);
      if (tm) Object.keys(tm).forEach(function (k) { if (tm[k] && '_maxTileCacheSize' in tm[k]) { tm[k]._maxTileCacheSize = n; } });
      map._maxTileCacheSize = n;
    } catch (e) { }
  }
  var clusterNow = 0;
  /** Règle la carte sur le palier courant. Les réglages sans effet visible d'abord ; le reste d'un seul bloc (une seule recharge des tuiles). */
  function applyTierKnobs() {
    if (!map) return;
    var T = TD();
    try { map.cancelPendingTileRequestsWhileZooming = T.cancelZoom; } catch (e) { }
    setTileCache(T.cache);
    bodyClass();
    if (!styleLoaded) return;
    applySky(); syncLocal(); restyle();
    var src = map.getSource('nk-places');
    if (src && src.setClusterOptions && clusterNow !== T.cluster) {
      clusterNow = T.cluster;
      try { src.setClusterOptions({ cluster: true, clusterRadius: T.cluster, clusterMaxZoom: 11 }); } catch (e) { }
    }
    kickPhotos();
  }
  function setTier(t, why) {
    var prev = tier;
    if (t === prev) return;
    var now = nowMs();
    tier = t; quality = t >= 2 ? 'lite' : 'full';
    eng.changedAt = now; eng.ring.length = 0; eng.seg = 0; eng.saved = false;
    eng.log.push({ at: Math.round(now), from: prev, to: t, why: why });
    if (eng.log.length > 24) eng.log.shift();
    // pas de sauvegarde ici : une descente peut venir d'un pic passager (chargement du style détaillé, tuiles). Seul un palier TENU
    // (30 s, voir evaluate) est retenu pour le prochain démarrage.
    applyTierKnobs();
    if ((prev >= 2) !== (t >= 2)) send({ type: 'lite', on: t >= 2, auto: true, tier: t });
    send({ type: 'tier', tier: t, name: TD().name, why: why, hz: eng.hz });
  }
  /** Indication du natif après l'init (setQuality) : « lite » = téléphone modeste, on borne le palier le plus riche. Rien d'autre ne force un palier. */
  function hintQuality(q) {
    if (q !== 'lite') return;
    eng.min = Math.max(eng.min, liteMin());
    if (tier < eng.min) requestTier(eng.min, 'natif');
  }

  function perf() {
    var w = windowStats(nowMs(), 4000);
    var r1 = function (x) { return Math.round(x * 10) / 10; };
    return {
      tier: tier, name: TD().name, min: eng.min, hz: eng.hz, pending: eng.pending, window: { n: w.n, med: r1(w.med), p90: r1(w.p90), share: r1(w.share) },
      samples: eng.total, burn: eng.burn, fails: eng.fails, log: eng.log, device: eng.device, dpr: dpr(), aa: TIERS[engStart].aa
    };
  }
  var engStart = 1;                     // palier au démarrage (l'antialiasing en dépend, il ne se règle pas après coup)

  // ---------- création ----------

  // satellite : les routes et noms du style clair (OpenFreeMap « Liberty »), posés sur l'imagerie
  function styleUrl() { return sat() ? opts.styles.light : (opts.dark ? opts.styles.dark : opts.styles.light); }
  function bodyClass() { document.body.className = (sat() ? 'dark sat' : darkLook() ? 'dark' : 'light') + (quality === 'lite' ? ' lite' : '') + ' t' + tier; }

  var spinFallback = null;
  function markReady() { document.getElementById('map').className = 'ready'; }

  function create() {
    if (!webglOk()) { send({ type: 'fatal', reason: 'webgl' }); return; }
    bodyClass();
    var T0 = TD();
    // l'antialiasing est un attribut du contexte WebGL : décidé ici, d'après le palier de départ, et jamais changé ensuite
    map = new maplibregl.Map({
      container: 'map', style: baseStyle(), center: opts.center, zoom: opts.zoom, pitch: opts.pitch, bearing: opts.bearing,
      minZoom: 0.6, maxZoom: 17, maxPitch: 50, attributionControl: false, dragRotate: true,
      touchPitch: true, pitchWithRotate: true, fadeDuration: 0, antialias: T0.aa, pixelRatio: dpr(),
      maxTileCacheSize: T0.cache, refreshExpiredTiles: false, renderWorldCopies: false, trackResize: true,
      cancelPendingTileRequestsWhileZooming: T0.cancelZoom
    });
    window.__map = map;
    window.__detail = detail;
    map.touchZoomRotate.enableRotation();
    map.doubleClickZoom.enable();
    eng.started = performance.now(); eng.changedAt = eng.started;
    clusterNow = T0.cluster;
    map.on('render', onRender);
    map.on('move', function () { if (!spinning) lastUser = performance.now(); });
    // placement des étiquettes : en mouvement, fondu court (placement espacé) ; à l'arrêt, 0 (placement immédiat : la sélection est vue à l'image suivante)
    map.on('movestart', function () { map._fadeDuration = TD().fade; });
    map.on('moveend', function () { map._fadeDuration = 0; });
    trackTouches();
    // tâches longues (> 50 ms) : elles ne font pas descendre de palier (les images le disent mieux) mais bloquent toute remontée
    try {
      new PerformanceObserver(function (l) {
        l.getEntries().forEach(function (e) { eng.longs.push({ t: e.startTime + e.duration, dur: e.duration }); });
        if (eng.longs.length > 30) eng.longs.splice(0, eng.longs.length - 30);
      }).observe({ entryTypes: ['longtask'] });
    } catch (e) { }

    map.on('style.load', function () {
      if (styleLoaded) return;
      styleLoaded = true;
      originals = {};
      addLayers();
      if (themeDirty) { themeDirty = false; applyTheme(); }
      syncLocal();
      refresh();
      send({ type: 'ready', dark: opts.dark, mode: opts.mode, quality: quality });
      if (pendingCamera) { var pc = pendingCamera; pendingCamera = null; pc(); }
      // le fond ne s'affiche pas avant sa première image complète (au plus 2,5 s après le style) ; la rotation attend cette image
      spinFallback = setTimeout(function () {
        if (idleSent) return;
        map.off('render', firstFrameCheck);
        firstFrame();
      }, 2500);
    });
    // première image complète (style, tuiles du globe et étiquettes dessinés, épingles comprises si elles sont à l'écran).
    // On n'attend pas l'événement `idle` de MapLibre : le globe mesure son erreur de projection ~1 s de plus, inutile ici.
    var loadedAt = 0;
    function firstFrameCheck() {
      if (idleSent || !styleLoaded) return;
      // les sources du globe embarqué sont là (map.loaded() attend en plus tout ce que le style détaillé ajoute : trop tard)
      var first = firstSources();
      for (var i = 0; i < first.length; i++) if (!map.getSource(first[i]) || !map.isSourceLoaded(first[i])) return;
      var now = performance.now();
      if (!loadedAt) loadedAt = now;
      if (pins.length && now - loadedAt < 400) {
        var n = 0;
        try { n = map.queryRenderedFeatures({ layers: ['nk-pins', 'nk-cluster-photo', 'nk-clusters'] }).length; } catch (e) { }
        if (!n) return;
      }
      map.off('render', firstFrameCheck);
      firstFrame();
    }
    map.on('render', firstFrameCheck);
    function firstFrame() {
      idleSent = true;
      clearTimeout(spinFallback);
      markReady();
      var drawnPins = 0;
      try { drawnPins = map.queryRenderedFeatures({ layers: ['nk-pins', 'nk-cluster-photo', 'nk-clusters'] }).length; } catch (e) { }
      send({ type: 'idle', ms: Math.round(performance.now()), pins: drawnPins });
      eng.idleAt = performance.now();
      if (!touched && shown && !spun) { spun = true; startSpin(TD().spin); }
      // les détails viennent après, seulement en ligne : satellite, style détaillé, photos (le moteur adaptatif mesure dès les premiers gestes)
      setTimeout(addExtras, 0);
      setTimeout(kickPhotos, 250);
      addSatellite();
      scheduleDetail(700);
    }
    window.addEventListener('online', function () {
      if (!idleSent) return;
      satRetry(); scheduleDetail(500);
    });
    map.on('styleimagemissing', function (e) {
      if (e.id.indexOf('nk-e-') !== 0) return;       // pictogrammes du style détaillé : pas les nôtres
      if (iconAllowed && !iconAllowed[e.id]) return;  // au-delà du plafond MAX_IMAGES : l'épingle utilise l'image de repli
      var p = pins.filter(function (x) { return iconId(x.emoji) === e.id; })[0];
      if (!p && e.id === iconId(FALLBACK_EMOJI)) p = { emoji: FALLBACK_EMOJI };
      if (p && !map.hasImage(e.id)) { var img = drawPin(p.emoji); map.addImage(e.id, img.data, { pixelRatio: img.ratio }); }
    });
    map.on('error', function (e) {
      var msg = String((e && e.error && e.error.message) || 'erreur');
      if (!styleLoaded) send({ type: 'styleError', message: msg.slice(0, 200) });
      else if (++errors <= 3) send({ type: 'tilesError', message: msg.slice(0, 200) });
    });
    var canvas = map.getCanvas();
    // « fatal » seulement si le contexte ne revient pas (pas restauré en ~3 s) ou s'il part en boucle (plus de 3 pertes en 60 s) :
    // une perte restaurée, même répétée de loin en loin, est normale (Android reprend la mémoire GPU d'une WebView en arrière-plan)
    var lostAts = [], lostTimer = null;
    canvas.addEventListener('webglcontextlost', function (ev) {
      ev.preventDefault();
      lost++;
      var t = nowMs();
      eng.lostAt = t;
      requestTier(tier + 1, 'contexte WebGL perdu');   // la mémoire manque : un palier de moins
      send({ type: 'contextLost', count: lost });
      lostAts.push(t);
      lostAts = lostAts.filter(function (x) { return t - x <= 60000; });
      if (lostAts.length > 3) { clearTimeout(lostTimer); lostTimer = null; send({ type: 'fatal', reason: 'context' }); return; }
      clearTimeout(lostTimer);
      lostTimer = setTimeout(function () { lostTimer = null; send({ type: 'fatal', reason: 'context' }); }, 3000);
    });
    canvas.addEventListener('webglcontextrestored', function () {
      clearTimeout(lostTimer); lostTimer = null;
      // MapLibre recrée ses ressources ; les images d'épingles reviennent par styleimagemissing. Le style peut ne pas être
      // encore rechargé (« Style is not done loading ») : on réessaie alors à la prochaine image complète.
      try { refresh(); } catch (e) {
        if (map) map.once('idle', function () { try { refresh(); } catch (e2) { } });
      }
    });
    ['mousedown', 'touchstart', 'wheel', 'dragstart'].forEach(function (n) { map.on(n, function () { stopSpin(true); }); });

    // caméra : un seul message à la fin du mouvement (anti-rebond), cap au plus 10 fois par seconde
    var camTimer = null, lastBearing = 0, lastBearingAt = 0;
    map.on('moveend', function () {
      kickPhotos();                   // les épingles photo du nouveau cadre, hors geste (later attend le calme)
      clearTimeout(camTimer);
      camTimer = setTimeout(function () {
        var c = map.getCenter();
        send({ type: 'camera', lat: c.lat, lon: c.lng, zoom: map.getZoom(), bearing: map.getBearing(), pitch: map.getPitch() });
      }, 250);
    });
    map.on('rotate', function () {
      var now = performance.now(), b = map.getBearing();
      if (now - lastBearingAt < 100 || Math.abs(b - lastBearing) < 1) return;
      lastBearingAt = now; lastBearing = b;
      send({ type: 'bearing', bearing: b, pitch: map.getPitch() });
    });
    map.on('click', function (e) {
      var r = 24;
      var box = [[e.point.x - r, e.point.y - r], [e.point.x + r, e.point.y + r]];
      var hits = [];
      try { hits = map.queryRenderedFeatures(box, { layers: ['nk-pin-selected', 'nk-pins', 'nk-cluster-photo', 'nk-clusters'] }); } catch (err) { }
      if (!hits.length) { if (selected != null) { selected = null; applySelection(); send({ type: 'deselect' }); } return; }
      var f = hits[0];
      if (f.properties && f.properties.cluster) {
        var src = map.getSource('nk-places');
        var center = f.geometry.coordinates;
        var go = function (z) { map.easeTo({ center: center, zoom: Math.min(num(z, map.getZoom() + 2) + 0.5, 16), duration: dur(600) }); };
        try {
          var res = src.getClusterExpansionZoom(f.properties.cluster_id);
          if (res && typeof res.then === 'function') res.then(go, function () { go(map.getZoom() + 2); });
          else go(map.getZoom() + 2);
        } catch (err) { go(map.getZoom() + 2); }
        return;
      }
      if (selected === f.properties.id) return;
      selected = f.properties.id;
      applySelection();
      send({ type: 'select', id: selected });
    });
  }

  function setLook(dark, mode) {
    var prevUrl = map ? styleUrl() : '', prevMode = opts.mode, prevPal = pal();
    opts.dark = !!dark;
    opts.mode = mode === 'satellite' ? 'satellite' : 'plan';
    bodyClass();
    if (!map) return;
    if (!styleLoaded) { themeDirty = true; return; }
    // satellite → satellite : même imagerie, même style détaillé et, en satellite, la palette est toujours la sombre (darkLook) :
    // rien de visible ne dépend du thème. On ne touche donc ni à l'imagerie (sinon ≈ 10 tuiles redemandées à chaque bascule) ni aux
    // couches ; applyTheme() n'est rejouée que si la palette a vraiment changé.
    if (prevMode === 'satellite' && opts.mode === 'satellite' && styleUrl() === prevUrl) {
      if (pal() !== prevPal) applyTheme();
      send({ type: 'ready', dark: opts.dark, mode: opts.mode, quality: quality });
      return;
    }
    applyTheme();
    if (styleUrl() !== prevUrl) {
      // clair ↔ sombre : autre style détaillé. Le globe embarqué reste (épingles intactes), le détail est rechargé en arrière-plan.
      restoreAll(); removeSatellite();
      teardownDetail();
      addSatellite();
      scheduleDetail(300);
    } else {
      // même style (thème clair ↔ sombre en satellite) : on change les couches sans recharger
      restoreAll(); removeSatellite();
      restyle(); addSatellite(); applySky();
    }
    send({ type: 'ready', dark: opts.dark, mode: opts.mode, quality: quality });
  }

  function showMe() {
    var src = map && map.getSource('nk-me');
    if (!src || !me) return;
    src.setData({ type: 'Feature', geometry: { type: 'Point', coordinates: [me.lon, me.lat] }, properties: {} });
  }

  function camera(fn) { if (map && styleLoaded) fn(); else pendingCamera = fn; }
  /** Les paliers économes bornent la durée d'un vol (moins d'images à dessiner, moins de tuiles à charger en route). */
  function flyOpts(o) { var m = TD().fly; o.maxDuration = m ? Math.min(m, 2600) : 2600; if (!o.speed) o.speed = 1.9; return o; }   // jamais plus de 2,6 s de vol

  document.addEventListener('visibilitychange', function () { if (document.hidden) NutkinMap.pause(); });

  // ---------- API appelée par Kotlin ----------

  window.NutkinMap = {
    init: function (o) {
      o = o || {};
      if (o.styles) opts.styles = { dark: String(o.styles.dark || ''), light: String(o.styles.light || '') };
      opts.satellite = String(o.satellite || '');
      opts.dark = !!o.dark;
      opts.mode = o.mode === 'plan' ? 'plan' : 'satellite';
      opts.spin = o.spin !== false;
      opts.warm = !!o.warm;
      opts.lang = o.lang === 'en' ? 'en' : 'fr';
      shown = !opts.warm;
      opts.quality = o.quality === 'lite' || o.quality === 'full' ? o.quality : 'auto';
      // matériel que seul le natif connaît (facultatif) : { ramMb, cores, hz, lowRam } ; sinon navigator.deviceMemory / hardwareConcurrency
      opts.hw = o.hw && typeof o.hw === 'object' ? o.hw : {};
      // champs envoyés par le natif (MapDevice.kt) : refreshHz, cores, memMb, saver
      if (o.memMb > 0 && !opts.hw.ramMb) opts.hw.ramMb = +o.memMb;
      if (o.cores > 0 && !opts.hw.cores) opts.hw.cores = +o.cores;
      if (o.refreshHz > 0 && !opts.hw.hz) opts.hw.hz = +o.refreshHz;
      if (o.saver) opts.quality = 'lite';   // économie de batterie : jamais le palier le plus riche
      tier = engStart = chooseStart();
      quality = tier >= 2 ? 'lite' : 'full';
      if (o.center) opts.center = [nlon(o.center[1], 10), nlat(o.center[0], 30)];
      if (o.zoom != null) opts.zoom = num(o.zoom, 1.75);
      if (o.pitch != null) opts.pitch = Math.min(50, num(o.pitch, 20));
      if (o.bearing != null) opts.bearing = num(o.bearing, 0);
      if (map) return;
      create();
    },
    setLook: setLook,
    /** Indication du natif ('lite' = téléphone modeste) : borne le palier le plus riche. Ce n'est pas un réglage de l'utilisateur. */
    /** Économie de batterie activée / coupée sur le téléphone : palier sobre tant qu'elle dure. */
    setSaver: function (on) {
      if (on) { opts.quality = 'lite'; hintQuality('lite'); }
      else if (opts.quality === 'lite') { opts.quality = 'auto'; eng.min = 0; }
    },
    /** Mémoire critique côté Android (niveau ComponentCallbacks2) : palier minimal tout de suite et caches de tuiles vidés. */
    trimMemory: function (level) {
      if (!map || !(level >= 15)) return;
      eng.min = Math.max(eng.min, 2);
      if (tier < 3) requestTier(3, 'mémoire');
    },
    setQuality: function (q) { if (q === 'lite') opts.quality = 'lite'; hintQuality(q); },
    /** Langue des étiquettes (pays, villes, continents, style détaillé), à chaud. */
    setLang: function (l) {
      var next = l === 'en' ? 'en' : 'fr';
      if (next === opts.lang) return;
      opts.lang = next;
      if (!map || !styleLoaded) return;
      try {
        LABEL_IDS.forEach(function (id) { if (map.getLayer(id)) map.setLayoutProperty(id, 'text-field', labelField()); });
        var src = map.getSource('nk-continents');
        if (src) src.setData(continentsData());
        restyle();
      } catch (e) { }
    },
    setPins: function (list) {
      var next = (Array.isArray(list) ? list : []).filter(function (p) {
        return p && okLL(p.lat, p.lon);
      }).map(function (p) {
        return { id: String(p.id), lat: +p.lat, lon: +p.lon, emoji: String(p.emoji || '📍'), title: String(p.title || ''), subtitle: String(p.subtitle || ''), photo: String(p.photo || '') };
      });
      var key = JSON.stringify(next);
      if (key === pinsKey) return;   // rien n'a changé : pas de nouveau calcul de la source
      pinsKey = key; pins = next;
      pinById = {};
      pins.forEach(function (p) { p.pid = p.photo ? photoId(p.photo, p.emoji) : ''; pinById[p.id] = p; });
      if (pinNumNext > 100000) { pinNums = {}; pinNumNext = 1; selNum = null; }
      refresh();
    },
    setSelected: function (id) {
      var v = id == null ? null : String(id);
      if (v === selected) return;
      selected = v; applySelection();
    },
    /** Carrousel : glissement court si le lieu est déjà à l'écran, vol s'il est loin (même échelle). */
    panTo: function (lat, lon) {
      if (!okLL(lat, lon)) return;
      stopSpin(false);
      camera(function () {
        var c = [num(lon, 0), num(lat, 0)];
        var pt = map.project(c), cv = map.getCanvas();
        var w = cv.clientWidth, h = cv.clientHeight;
        var near = pt.x > -w * 0.25 && pt.x < w * 1.25 && pt.y > -h * 0.25 && pt.y < h * 1.25;
        if (near) map.easeTo({ center: c, duration: dur(450), essential: true });
        else map.flyTo(flyOpts({ center: c, zoom: Math.max(map.getZoom(), 10), speed: 2.2, curve: 1.3, essential: true }));
      });
    },
    setRoute: function (points) {
      route = Array.isArray(points) ? points : [];
      if (!map || !styleLoaded) return;
      var r = map.getSource('nk-route');
      if (r) r.setData(routeData());
    },
    flyTo: function (lat, lon, zoom) {
      if (!okLL(lat, lon)) return;
      stopSpin(false);
      camera(function () {
        var z = zoom == null ? map.getZoom() : num(zoom, map.getZoom());
        map.flyTo(flyOpts({ center: [num(lon, 0), num(lat, 0)], zoom: Math.min(z, 17), pitch: z > 12 ? 40 : map.getPitch(), speed: 1.9, curve: 1.35, essential: true }));
      });
    },
    fitBounds: function (points, animate) {
      if (!Array.isArray(points)) return;
      var good = points.filter(function (p) { return Array.isArray(p) && okLL(p[0], p[1]); });
      if (!good.length) return;
      stopSpin(false);
      camera(function () {
        if (good.length === 1) { map.flyTo(flyOpts({ center: [+good[0][1], +good[0][0]], zoom: 11, essential: true })); return; }
        var b = new maplibregl.LngLatBounds();
        good.forEach(function (p) { b.extend([+p[1], +p[0]]); });
        try {
          // marges proportionnelles à la place réellement disponible (écran moins la fiche en bas) : sur un petit écran ou en
          // paysage, des marges fixes de 120 + 140 px ne laissaient plus de hauteur au cadre (« Invalid LngLat », carte immobile)
          var cv = map.getCanvas(), pd = map.getPadding() || {};
          var avail = Math.max(0, cv.clientHeight - (pd.bottom || 0)), wd = cv.clientWidth || 0;
          var side = Math.min(60, 0.1 * wd);
          map.fitBounds(b, { padding: { top: Math.min(120, 0.2 * avail), bottom: Math.min(140, 0.2 * avail), left: side, right: side }, maxZoom: 14, duration: animate === false ? 0 : dur(1200) });
        } catch (e) {
          try { map.flyTo(flyOpts({ center: b.getCenter(), zoom: Math.max(2, Math.min(map.getZoom(), 11)), essential: true })); } catch (e2) { }
        }
      });
    },
    lookAt: function (lat, lon) { if (!okLL(lat, lon)) return; camera(function () { map.jumpTo({ center: [num(lon, 0), num(lat, 0)] }); }); },
    resetNorth: function () { if (map) map.easeTo({ bearing: 0, pitch: 0, duration: dur(500) }); },
    setTilt: function (on) { if (map) map.easeTo({ pitch: on ? 50 : 0, duration: dur(600) }); },
    setUserLocation: function (lat, lon, acc) {
      if (!okLL(lat, lon)) return;
      me = { lat: num(lat, 0), lon: num(lon, 0), acc: num(acc, 0) };
      stopSpin(false);
      showMe();
      camera(function () { map.flyTo(flyOpts({ center: [me.lon, me.lat], zoom: Math.max(map.getZoom(), 12.5), essential: true })); });
    },
    setPadding: function (bottom) {
      var b = Math.max(0, Math.round(num(bottom, 0)));
      if (!map) return;
      var cur = map.getPadding();
      if (cur && cur.bottom === b) return;
      map.setPadding({ top: 0, left: 0, right: 0, bottom: b });
    },
    /** Onglet caché, appli en arrière-plan : plus aucune image demandée. */
    pause: function () { paused = true; spinning = false; clearTimeout(photoRelayout); eng.lastRender = 0; eng.seg = 0; if (map) map.stop(); },
    resume: function () {
      paused = false; shown = true;
      if (!map) return;
      eng.lastRender = 0; eng.seg = 0;
      map.resize(); map.triggerRepaint();
      if (styleLoaded && idleSent && !touched && !spun) { spun = true; startSpin(TD().spin); }
      if (idleSent) { addSatellite(); scheduleDetail(500); kickPhotos(); }
      if (photoDirty) schedulePhotoRelayout();
      pumpSoon();
    },
    state: function () {
      if (!map) return null;
      var c = map.getCenter();
      return { lat: c.lat, lon: c.lng, zoom: map.getZoom(), bearing: map.getBearing(), pitch: map.getPitch(), styleLoaded: styleLoaded, mode: opts.mode, quality: quality, tier: tier, pixelRatio: map.getPixelRatio ? map.getPixelRatio() : null, images: map.listImages ? map.listImages().filter(function (i) { return i.indexOf('nk-e-') === 0; }).length : null, projection: (map.getProjection && map.getProjection()) || null, detail: detail.ready, swapped: detail.swapped, idle: idleSent, layers: map.style && map.style._order ? map.style._order.length : null };
    },
    /** Diagnostic du moteur adaptatif : palier, rafraîchissement estimé, fenêtre de mesure, journal des changements. */
    perf: perf,
    // --- pour le banc d'essai seulement (tools/map-harness/bench.js, scénario « sim ») : images simulées, horloge simulée ---
    _sim: function (on) { eng.sim = on ? { now: eng.sim ? eng.sim.now : performance.now() } : null; },
    _feed: function (dt, count) { for (var i = 0; i < count && eng.sim; i++) { eng.sim.now += dt; sample(eng.sim.now, dt); } },
    _advance: function (ms) { if (eng.sim) { eng.sim.now += ms; promoCheck(eng.sim.now); } },
    /** Fige le moteur sur un palier (mesure du coût de chaque palier) ; sans effet sur l'antialiasing, fixé à la création. */
    _tier: function (t) { eng.frozen = true; eng.min = 0; setTier(Math.max(0, Math.min(3, t | 0)), 'banc d\'essai'); }
  };

  // les workers de MapLibre démarrent maintenant, pendant que Kotlin répond « loaded » par init (le démarrage d'un worker coûte cher sur téléphone)
  // (moins de threads de travail sur un téléphone modeste : chacun coûte de la mémoire et se dispute les cœurs avec le rendu)
  try {
    var st0 = storedTier();
    if ((st0 ? st0.t : deviceTier()) >= 2 && maplibregl.setWorkerCount) maplibregl.setWorkerCount(2);
  } catch (e) { }
  try { if (maplibregl.prewarm) maplibregl.prewarm(); } catch (e) { }
  send({ type: 'loaded' });
})();
