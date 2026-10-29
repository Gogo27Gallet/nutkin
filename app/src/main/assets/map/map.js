/*
 * Carte Nutkin : MapLibre GL JS 5 dans une WebView. Globe 3D vu de l'espace quand on dézoome, carte détaillée de près.
 * Rendu à la demande : aucune boucle d'images permanente (rotation d'accueil limitée à quelques secondes), rendu
 * suspendu quand l'onglet est caché, densité de pixels plafonnée, couches inutiles au loin coupées.
 * Qualité : « full » (atmosphère, densité 2, imagerie nette), « lite » (densité 1, atmosphère réduite, peu d'étiquettes),
 * « auto » (full, puis lite si les premières images sont trop lentes). Dans tous les cas la carte est le globe 3D :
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
 *               setUserLocation / setPadding / pause / resume / setQuality / state (arguments JSON uniquement).
 * JS → Kotlin : NutkinBridge.onEvent(json) : loaded, ready, select, deselect, camera, bearing, styleError, tilesError,
 *               userInteracted, lite, contextLost, fatal.
 */
(function () {
  'use strict';

  var map = null;
  var opts = {
    styles: { dark: '', light: '' }, satellite: '', dark: true, mode: 'satellite',
    center: [10, 30], zoom: 1.75, pitch: 20, bearing: 0, spin: true, quality: 'auto', warm: false, lang: 'fr'
  };
  function en() { return opts.lang === 'en'; }
  var quality = 'full';          // qualité effective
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
  var probing = false;
  var probed = false;

  function send(ev) {
    try {
      var s = JSON.stringify(ev);
      if (window.NutkinBridge && window.NutkinBridge.onEvent) window.NutkinBridge.onEvent(s);
    } catch (e) { /* pont absent (navigateur de test) */ }
  }

  function num(x, d) { x = Number(x); return isFinite(x) ? x : d; }
  // net sur les écrans denses (jusqu'à 3× : au-delà, 3,5× d'un grand téléphone, le gain ne se voit plus ; en dessous la WebView
  // étire l'image, étiquettes et routes floues) ; « lite » reste à 1×
  function dpr() { return Math.max(1, Math.min(window.devicePixelRatio || 1, quality === 'lite' ? 1 : 3)); }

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
      return !!(c.getContext('webgl2') || c.getContext('webgl'));
    } catch (e) { return false; }
  }

  // ---------- épingles : autocollant emoji + fanion, une image par emoji, en cache ----------

  function iconId(emoji) {
    var out = [];
    for (var i = 0; i < emoji.length; i++) out.push(emoji.charCodeAt(i).toString(16));
    return 'nk-e-' + out.join('-');
  }

  /** Finesse des images d'épingles : celle de l'écran (net sur un écran dense), entre 1,5 et 2,5 (au-delà, de la mémoire pour rien). */
  function pinRatio() { return quality === 'lite' ? 1 : Math.max(1.5, Math.min(dpr(), 2.5)); }
  var canvases = null;
  var PIN_ORANGE = '#E8590C';
  /** Épingle Nutkin : une goutte orange, pointe en bas, l'emoji dans un disque blanc. Image ancrée par sa pointe. */
  function drawPin(emoji) {
    // image finale <= 110 px de haut (lite : 44 px) : peu de mémoire GPU même avec 60 émojis
    var ratio = pinRatio();
    var w = Math.round(34 * ratio), h = Math.round(44 * ratio), pad = Math.round(4 * ratio);
    var fw = w + pad * 2, fh = h + pad * 2;
    if (!canvases || canvases.w !== fw) {
      canvases = { w: fw, out: document.createElement('canvas') };
      canvases.out.width = fw; canvases.out.height = fh;
    }
    var g = canvases.out.getContext('2d');
    g.clearRect(0, 0, fw, fh);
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
    g.textAlign = 'center'; g.textBaseline = 'middle';
    g.font = Math.round(r * 1.02) + 'px "Noto Color Emoji","Apple Color Emoji","Segoe UI Emoji",sans-serif';
    g.fillText(emoji, cx, cy + r * 0.06);
    return { data: g.getImageData(0, 0, fw, fh), ratio: ratio };
  }

  // ---------- épingles photo (carnet de voyage) : la vignette de la trouvaille dans un rond blanc, l'emoji en badge ----------
  // Les vignettes viennent de l'appli (même origine, /thumbs/<id>) : chargées après la première image, une par une ;
  // tant qu'une photo n'est pas là (ou s'il n'y en a pas), l'épingle emoji reste.
  var photos = {};          // id d'image → { url, emoji, state: '' | 'loading' | 'ok' | 'fail' }
  var photoRelayout = null;
  function maxPhotos() { return quality === 'lite' ? 50 : 150; }
  function photoId(url, emoji) {
    var k = url + '|' + emoji, h = 0;
    for (var i = 0; i < k.length; i++) h = ((h << 5) - h + k.charCodeAt(i)) | 0;
    return 'nk-ph-' + (h >>> 0).toString(36);
  }
  function drawPhotoPin(img, emoji) {
    var ratio = pinRatio();
    var d = Math.round(44 * ratio), pad = Math.round(5 * ratio), tail = Math.round(8 * ratio);
    var w = d + pad * 2, h = d + pad * 2 + tail;
    var c = document.createElement('canvas'); c.width = w; c.height = h;
    var g = c.getContext('2d');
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
    ph.state = 'loading';
    var img = new Image();
    img.onload = function () {
      if (!map || photos[id] !== ph) return;
      try {
        var out = drawPhotoPin(img, ph.emoji);
        if (!map.hasImage(id)) map.addImage(id, out.data, { pixelRatio: out.ratio });
        ph.state = 'ok';
      } catch (e) { ph.state = 'fail'; return; }
      // plusieurs photos arrivent d'affilée : une seule mise à jour des épingles
      clearTimeout(photoRelayout); photoRelayout = setTimeout(refresh, 150);
    };
    img.onerror = function () { ph.state = 'fail'; };
    img.src = ph.url;
  }
  function kickPhotos() { if (idleSent) Object.keys(photos).forEach(loadPhoto); }

  /** Ajoute les images manquantes, retire celles qui ne servent plus (plafond [MAX_IMAGES]). */
  function syncImages() {
    var want = {}, wantPh = {};
    pins.forEach(function (p) { want[iconId(p.emoji)] = p.emoji; if (p.photo) wantPh[photoId(p.photo, p.emoji)] = true; });
    var ids = Object.keys(want).slice(0, MAX_IMAGES);
    ids.forEach(function (id) {
      if (!map.hasImage(id)) { var img = drawPin(want[id]); map.addImage(id, img.data, { pixelRatio: img.ratio }); }
    });
    (map.listImages ? map.listImages() : []).forEach(function (id) {
      if ((id.indexOf('nk-e-') === 0 && !want[id]) || (id.indexOf('nk-ph-') === 0 && !wantPh[id])) { try { map.removeImage(id); } catch (e) { } }
    });
    Object.keys(photos).forEach(function (id) { if (!wantPh[id]) delete photos[id]; });
  }

  function pinFeature(p) {
    var ph = '';
    if (p.photo) {
      var id = photoId(p.photo, p.emoji);
      if (!photos[id] && Object.keys(photos).length < maxPhotos()) photos[id] = { url: p.photo, emoji: p.emoji, state: '' };
      if (photos[id] && photos[id].state === 'ok') ph = id;
    }
    return {
      type: 'Feature',
      geometry: { type: 'Point', coordinates: [p.lon, p.lat] },
      properties: { id: p.id, name: p.title, cat: p.subtitle, icon: iconId(p.emoji), ph: ph }
    };
  }
  function features() {
    var out = { type: 'FeatureCollection', features: pins.map(pinFeature) };
    kickPhotos();
    return out;
  }
  /** L'épingle choisie, à part : la changer ne recalcule pas les regroupements (glisser d'un lieu à l'autre reste fluide). */
  function selFeatures() {
    var p = selected == null ? null : pins.filter(function (x) { return x.id === selected; })[0];
    return { type: 'FeatureCollection', features: p ? [pinFeature(p)] : [] };
  }
  function pinsFilter() { return ['all', ['!', ['has', 'point_count']], ['!=', ['get', 'id'], selected == null ? '' : selected]]; }
  function applySelection() {
    if (!styleLoaded || !map) return;
    var s2 = map.getSource('nk-sel');
    if (s2) s2.setData(selFeatures());
    if (map.getLayer('nk-pins')) map.setFilter('nk-pins', pinsFilter());
  }

  // ---------- itinéraire d'une playlist (pointillés, dans l'ordre où les lieux ont été gardés) ----------
  var route = [];
  function routeData() {
    var coords = route.filter(function (p) { return Array.isArray(p) && isFinite(p[0]) && isFinite(p[1]); }).map(function (p) { return [+p[1], +p[0]]; });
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

  function setProp(id, kind, prop, value) {
    var key = id + '|' + kind + '|' + prop;
    try {
      if (!(key in originals)) originals[key] = kind === 'p' ? map.getPaintProperty(id, prop) : map.getLayoutProperty(id, prop);
      if (kind === 'p') map.setPaintProperty(id, prop, value); else map.setLayoutProperty(id, prop, value);
    } catch (e) { /* propriété absente pour ce type */ }
  }
  function setZoom(id, minz, maxz) {
    var key = id + '|z';
    var l = map.getLayer(id);
    if (!l) return;
    if (!(key in originals)) originals[key] = [l.minzoom, l.maxzoom];
    try { map.setLayerZoomRange(id, minz, maxz); } catch (e) { }
  }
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
    originals = {};
  }

  function isWater(l) { return /water|ocean|sea|lake|river/i.test(l.id) && !/label|name/i.test(l.id); }
  function isBoundary(l) { return /boundar|admin|border/i.test(l.id); }
  /** Routes du style détaillé (pas les tunnels ni les voies ferrées) : gardées par-dessus l'imagerie satellite. */
  function isRoad(l) { return l.type === 'line' && /^(road|bridge|highway)[_-]/i.test(l.id) && !/rail|tunnel|area/i.test(l.id); }
  function isPlaceLabel(l) { return l.type === 'symbol' && /place|country|state|city|town|continent|capital/i.test(l.id); }
  function isCountryLabel(l) { return l.type === 'symbol' && /country/i.test(l.id); }
  function isMajorPlace(l) { return l.type === 'symbol' && /country|continent|capital|city/i.test(l.id) && !/town|village|hamlet|suburb|neighbou?rhood/i.test(l.id); }

  function restyle() {
    var p = pal();
    var sat = opts.mode === 'satellite';
    var lite = quality === 'lite';
    (map.getStyle().layers || []).forEach(function (l) {
      var id = l.id;
      if (id.indexOf('nk-') === 0) return;
      // budget : bâtiments, petites routes et lieux d'intérêt seulement de près
      if (/building/i.test(id)) setZoom(id, lite ? 15 : 14, 24);
      else if (l.type === 'line' && /road|street|highway|path|rail|minor|service|track|bridge|tunnel/i.test(id)) setZoom(id, Math.max(l.minzoom || 0, /motorway|trunk|major|primary/i.test(id) ? (lite ? 7 : 5) : (lite ? 13 : 11)), 24);
      else if (l.type === 'symbol' && /poi|housenum|road|street|transit|airport|water_?name|park/i.test(id)) setZoom(id, Math.max(l.minzoom || 0, lite ? 15 : 13), 24);
      else if (l.type === 'symbol' && lite && !isMajorPlace(l)) setZoom(id, Math.max(l.minzoom || 0, 6), 24);
      else if (l.type !== 'symbol' && !(l.type === 'line' && isBoundary(l))) setZoom(id, Math.max(l.minzoom || 0, 2.8), 24);   // sous le fond embarqué avant : inutile
      if (l.type === 'symbol') setProp(id, 'l', 'text-padding', lite ? 8 : 4);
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
    });
    (map.getStyle().layers || []).forEach(function (l) {
      if (!isCountryLabel(l)) return;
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

  function satUrl(z, x, y) { return satTpl.replace('{z}', z).replace('{x}', x).replace('{y}', y); }
  function satKey(z, x, y) { return z + '/' + x + '/' + y; }

  /** La tuile grise d'Esri : une tuile qui n'existe sûrement pas (zoom 23, coin du monde), demandée une seule fois. */
  function satRef() {
    if (!satRefP) {
      satRefP = fetch(satUrl(23, 0, 0), { credentials: 'omit' }).then(function (r) { return r.ok ? r.arrayBuffer() : null; })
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
    return Promise.all([fetch(satUrl(z, x, y), { credentials: 'omit', signal: signal }), satRef()]).then(function (r) {
      var res = r[0];
      if (res.status === 404 || res.status === 400) return null;
      if (!res.ok) throw new Error('http ' + res.status);
      return res.arrayBuffer().then(function (b) { return satIsGray(b, r[1]) ? null : b; });
    });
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
  function satTileSize() { return quality === 'lite' ? 256 : Math.round(256 / Math.max(1, dpr() * 1.15)); }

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
          paint: { 'raster-fade-duration': 200, 'raster-opacity': ['interpolate', ['linear'], ['zoom'], 2.5, 0, 3.2, 1] }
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
    // « lite » garde le halo (c'est le globe), mais plus discret et sur moins de zooms
    var blend = quality === 'lite' ? ['interpolate', ['linear'], ['zoom'], 0, 0.7, 3.5, 0.7, 5, 0] : ['interpolate', ['linear'], ['zoom'], 0, 1, 5, 1, 7, 0];
    // satellite : l'atmosphère bleue de la Terre vue de l'espace
    if (sat()) return { 'sky-color': '#071428', 'horizon-color': '#5E9BEA', 'fog-color': '#0B1E3A', 'atmosphere-blend': blend };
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
    pset('nk-clusters', 'circle-color', p.cluster); pset('nk-clusters', 'circle-stroke-color', p.ring);
    pset('nk-cluster-count', 'text-color', p.clusterText);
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
    var lite = quality === 'lite';
    lset('nk-borders', 'visibility', gone ? 'none' : 'visible');
    LABEL_IDS.forEach(function (id) { lset(id, 'visibility', gone || (lite && id.indexOf('nk-lbl-p-') === 0) ? 'none' : 'visible'); });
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

  function addLayers() {
    var p = pal();
    map.addSource('nk-me', { type: 'geojson', data: { type: 'FeatureCollection', features: [] } });
    map.addLayer({ id: 'nk-me-halo', type: 'circle', source: 'nk-me', paint: { 'circle-color': p.blue, 'circle-opacity': 0.2, 'circle-radius': 20 } });
    map.addLayer({ id: 'nk-me', type: 'circle', source: 'nk-me', paint: { 'circle-color': '#4A86FF', 'circle-radius': 9, 'circle-stroke-color': '#FFFFFF', 'circle-stroke-width': 4 } });
    map.addSource('nk-route', { type: 'geojson', data: routeData() });
    map.addLayer({ id: 'nk-route-casing', type: 'line', source: 'nk-route', layout: { 'line-join': 'round', 'line-cap': 'round' }, paint: { 'line-color': p.halo, 'line-width': 6.5, 'line-opacity': 0.9 } });
    map.addLayer({ id: 'nk-route', type: 'line', source: 'nk-route', layout: { 'line-join': 'round', 'line-cap': 'round' }, paint: { 'line-color': '#E8590C', 'line-width': 3, 'line-dasharray': [1.4, 1.8] } });
    map.addSource('nk-places', { type: 'geojson', data: features(), cluster: true, clusterMaxZoom: 11, clusterRadius: 50, buffer: 32, tolerance: 1 });
    map.addSource('nk-sel', { type: 'geojson', data: selFeatures() });
    map.addLayer({
      id: 'nk-clusters', type: 'circle', source: 'nk-places', filter: ['has', 'point_count'],
      paint: { 'circle-color': p.cluster, 'circle-radius': ['step', ['get', 'point_count'], 17, 5, 21, 15, 26, 50, 32], 'circle-stroke-color': p.ring, 'circle-stroke-width': 6 }
    });
    map.addLayer({
      id: 'nk-cluster-count', type: 'symbol', source: 'nk-places', filter: ['has', 'point_count'],
      layout: { 'text-field': ['to-string', ['get', 'point_count']], 'text-font': boldFont, 'text-size': 15, 'text-allow-overlap': true, 'text-ignore-placement': true },
      paint: { 'text-color': p.clusterText }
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
          'text-opacity': sel ? 1 : ['interpolate', ['linear'], ['zoom'], 8, 0, 9.5, 1]
        }
      };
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
    return fetch(url, { credentials: 'omit' }).then(function (r) { if (!r.ok) throw new Error('http ' + r.status); return r.json(); });
  }

  /** Charge d'avance les glyphes latins du style détaillé : les épingles gardent leur texte quand on change de serveur de glyphes. */
  function preloadGlyphs(glyphs, fonts) {
    if (!glyphs) return Promise.resolve();
    var names = [fonts.regular.join(',')];
    if (fonts.bold.join(',') !== names[0]) names.push(fonts.bold.join(','));
    return Promise.all(names.map(function (n) {
      return fetch(glyphs.replace('{fontstack}', encodeURIComponent(n)).replace('{range}', '0-255'), { credentials: 'omit' }).then(function (r) { return r.arrayBuffer(); }).catch(function () { return null; });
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
      try { map.addLayer(spec, before); detail.ids.push(l.id); } catch (e) { }
    }
    // fonds, routes… sous le fond embarqué (il s'efface en fondu) ; frontières au-dessus du satellite ; étiquettes sous les épingles
    function chunk() {
      if (gen !== detail.gen) return;
      for (var n = 0; i < flat.length && n < 24; n++, i++) {
        var l = flat[i];
        // routes et frontières au-dessus de l'imagerie ; le reste (plan) sous le fond embarqué
        addOne(l, (l.type === 'line' && isBoundary(l)) || (isRoad(l) && sat()) ? 'nk-borders' : (map.getLayer('nk-land') ? 'nk-land' : 'nk-base'));
      }
      if (i < flat.length) { setTimeout(chunk, 16); return; }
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
      function swapCheck() {
        if (done || gen !== detail.gen) { map.off('render', swapCheck); return; }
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
    detail.ids = []; detail.sources = [];
    detail.ready = false; detail.swapped = false; originals = {};
    useFonts(LOCAL_FONT, LOCAL_BOLD, LOCAL_GLYPHS);
    syncLocal();
  }

  // ---------- rotation d'accueil : 8 s au plus, jamais cachée, stoppée au premier toucher ----------

  function startSpin(ms) {
    if (!opts.spin || touched || paused || spinning) return;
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

  // ---------- sonde : si les premières images sont lentes, mode léger ----------

  /**
   * Si les images du globe sont lentes (médiane > 40 ms sur 2 s), mode léger. Ne démarre qu'une fois la carte à l'écran
   * et dessinée ; ignore les 4 premières images (compilation des shaders) et celles d'une page suspendue (> 250 ms).
   */
  function probe() {
    if (opts.quality !== 'auto' || quality === 'lite' || probing || probed || !shown || paused) return;
    probing = true;
    var frames = [], last = 0, end = 0, skip = 4;
    function f(t) {
      if (paused || !shown) { probing = false; return; }
      if (last) { var d = t - last; if (d < 250) { if (skip > 0) skip--; else frames.push(d); } }
      last = t;
      if (!end) end = t + 2000;
      if (t < end) { requestAnimationFrame(f); return; }
      probing = false; probed = true;
      if (frames.length < 20) return;
      frames.sort(function (a, b) { return a - b; });
      if (frames[frames.length >> 1] > 40) setQuality('lite', true);
    }
    requestAnimationFrame(f);
  }

  function setQuality(q, auto) {
    q = q === 'lite' ? 'lite' : 'full';
    if (q === quality) return;
    quality = q;
    if (!map) return;
    try { map.setPixelRatio(dpr()); } catch (e) { }
    if (styleLoaded) {
      restoreAll(); restyle(); applySky(); syncLocal();
      // tuiles satellite à 128 ou 256 px selon la qualité
      if (map.getSource('nk-sat')) { removeSatellite(); addSatellite(); }
    }
    send({ type: 'lite', on: q === 'lite', auto: !!auto });
  }

  // ---------- création ----------

  // satellite : les routes et noms du style clair (OpenFreeMap « Liberty »), posés sur l'imagerie
  function styleUrl() { return sat() ? opts.styles.light : (opts.dark ? opts.styles.dark : opts.styles.light); }
  function bodyClass() { document.body.className = (sat() ? 'dark sat' : darkLook() ? 'dark' : 'light') + (quality === 'lite' ? ' lite' : ''); }

  var spinFallback = null;
  function markReady() { document.getElementById('map').className = 'ready'; }

  function create() {
    if (!webglOk()) { send({ type: 'fatal', reason: 'webgl' }); return; }
    bodyClass();
    map = new maplibregl.Map({
      container: 'map', style: baseStyle(), center: opts.center, zoom: opts.zoom, pitch: opts.pitch, bearing: opts.bearing,
      minZoom: 0.6, maxZoom: 17, maxPitch: 50, attributionControl: false, dragRotate: true,
      touchPitch: true, pitchWithRotate: true, fadeDuration: 0, antialias: quality !== 'lite', pixelRatio: dpr(),
      maxTileCacheSize: quality === 'lite' ? 40 : 80, refreshExpiredTiles: false, renderWorldCopies: false, trackResize: true,
      cancelPendingTileRequestsWhileZooming: true
    });
    window.__map = map;
    window.__detail = detail;
    map.touchZoomRotate.enableRotation();
    map.doubleClickZoom.enable();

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
        try { n = map.queryRenderedFeatures({ layers: ['nk-pins', 'nk-clusters'] }).length; } catch (e) { }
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
      try { drawnPins = map.queryRenderedFeatures({ layers: ['nk-pins', 'nk-clusters'] }).length; } catch (e) { }
      send({ type: 'idle', ms: Math.round(performance.now()), pins: drawnPins });
      if (!touched && shown && !spun) { spun = true; startSpin(8000); }
      // les détails viennent après, seulement en ligne : satellite, style détaillé, puis la sonde de fluidité
      setTimeout(addExtras, 0);
      setTimeout(kickPhotos, 250);
      addSatellite();
      scheduleDetail(700);
      probe();
    }
    window.addEventListener('online', function () {
      if (!idleSent) return;
      satRetry(); scheduleDetail(500);
    });
    map.on('styleimagemissing', function (e) {
      var p = pins.filter(function (x) { return iconId(x.emoji) === e.id; })[0];
      if (p && !map.hasImage(e.id)) { var img = drawPin(p.emoji); map.addImage(e.id, img.data, { pixelRatio: img.ratio }); }
    });
    map.on('error', function (e) {
      var msg = String((e && e.error && e.error.message) || 'erreur');
      if (!styleLoaded) send({ type: 'styleError', message: msg.slice(0, 200) });
      else if (++errors <= 3) send({ type: 'tilesError', message: msg.slice(0, 200) });
    });
    var canvas = map.getCanvas();
    canvas.addEventListener('webglcontextlost', function (ev) {
      ev.preventDefault();
      lost++;
      send({ type: 'contextLost', count: lost });
      if (lost >= 3) send({ type: 'fatal', reason: 'context' });
    });
    canvas.addEventListener('webglcontextrestored', function () {
      // MapLibre recrée ses ressources ; les images d'épingles reviennent par styleimagemissing
      refresh();
    });
    ['mousedown', 'touchstart', 'wheel', 'dragstart'].forEach(function (n) { map.on(n, function () { stopSpin(true); }); });

    // caméra : un seul message à la fin du mouvement (anti-rebond), cap au plus 10 fois par seconde
    var camTimer = null, lastBearing = 0, lastBearingAt = 0;
    map.on('moveend', function () {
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
      try { hits = map.queryRenderedFeatures(box, { layers: ['nk-pin-selected', 'nk-pins', 'nk-clusters'] }); } catch (err) { }
      if (!hits.length) { if (selected != null) { selected = null; applySelection(); send({ type: 'deselect' }); } return; }
      var f = hits[0];
      if (f.properties && f.properties.cluster) {
        var src = map.getSource('nk-places');
        var center = f.geometry.coordinates;
        var go = function (z) { map.easeTo({ center: center, zoom: Math.min(num(z, map.getZoom() + 2) + 0.5, 16), duration: 600 }); };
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
    var prevUrl = map ? styleUrl() : '';
    opts.dark = !!dark;
    opts.mode = mode === 'satellite' ? 'satellite' : 'plan';
    bodyClass();
    if (!map) return;
    if (!styleLoaded) { themeDirty = true; return; }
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
      quality = opts.quality === 'lite' ? 'lite' : 'full';
      if (o.center) opts.center = [num(o.center[1], 10), num(o.center[0], 30)];
      if (o.zoom != null) opts.zoom = num(o.zoom, 1.75);
      if (o.pitch != null) opts.pitch = Math.min(50, num(o.pitch, 20));
      if (o.bearing != null) opts.bearing = num(o.bearing, 0);
      if (map) return;
      create();
    },
    setLook: setLook,
    setQuality: function (q) { opts.quality = q; setQuality(q === 'lite' ? 'lite' : 'full', false); },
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
        return p && isFinite(p.lat) && isFinite(p.lon);
      }).map(function (p) {
        return { id: String(p.id), lat: +p.lat, lon: +p.lon, emoji: String(p.emoji || '📍'), title: String(p.title || ''), subtitle: String(p.subtitle || ''), photo: String(p.photo || '') };
      });
      var key = JSON.stringify(next);
      if (key === pinsKey) return;   // rien n'a changé : pas de nouveau calcul de la source
      pinsKey = key; pins = next;
      refresh();
    },
    setSelected: function (id) {
      var v = id == null ? null : String(id);
      if (v === selected) return;
      selected = v; applySelection();
    },
    /** Carrousel : glissement court si le lieu est déjà à l'écran, vol s'il est loin (même échelle). */
    panTo: function (lat, lon) {
      stopSpin(false);
      camera(function () {
        var c = [num(lon, 0), num(lat, 0)];
        var pt = map.project(c), cv = map.getCanvas();
        var w = cv.clientWidth, h = cv.clientHeight;
        var near = pt.x > -w * 0.25 && pt.x < w * 1.25 && pt.y > -h * 0.25 && pt.y < h * 1.25;
        if (near) map.easeTo({ center: c, duration: 450, essential: true });
        else map.flyTo({ center: c, zoom: Math.max(map.getZoom(), 10), speed: 1.6, curve: 1.3, essential: true });
      });
    },
    setRoute: function (points) {
      route = Array.isArray(points) ? points : [];
      if (!map || !styleLoaded) return;
      var r = map.getSource('nk-route');
      if (r) r.setData(routeData());
    },
    flyTo: function (lat, lon, zoom) {
      stopSpin(false);
      camera(function () {
        var z = zoom == null ? map.getZoom() : num(zoom, map.getZoom());
        map.flyTo({ center: [num(lon, 0), num(lat, 0)], zoom: Math.min(z, 17), pitch: z > 12 ? 40 : map.getPitch(), speed: 1.2, curve: 1.4, essential: true });
      });
    },
    fitBounds: function (points, animate) {
      if (!Array.isArray(points) || !points.length) return; stopSpin(false);
      camera(function () {
        if (points.length === 1) { map.flyTo({ center: [num(points[0][1], 0), num(points[0][0], 0)], zoom: 11, essential: true }); return; }
        var b = new maplibregl.LngLatBounds();
        points.forEach(function (p) { b.extend([num(p[1], 0), num(p[0], 0)]); });
        map.fitBounds(b, { padding: { top: 120, bottom: 140, left: 60, right: 60 }, maxZoom: 14, duration: animate === false ? 0 : 1200 });
      });
    },
    lookAt: function (lat, lon) { camera(function () { map.jumpTo({ center: [num(lon, 0), num(lat, 0)] }); }); },
    resetNorth: function () { if (map) map.easeTo({ bearing: 0, pitch: 0, duration: 500 }); },
    setTilt: function (on) { if (map) map.easeTo({ pitch: on ? 50 : 0, duration: 600 }); },
    setUserLocation: function (lat, lon, acc) {
      me = { lat: num(lat, 0), lon: num(lon, 0), acc: num(acc, 0) };
      stopSpin(false);
      showMe();
      camera(function () { map.flyTo({ center: [me.lon, me.lat], zoom: Math.max(map.getZoom(), 12.5), essential: true }); });
    },
    setPadding: function (bottom) {
      var b = Math.max(0, Math.round(num(bottom, 0)));
      if (!map) return;
      var cur = map.getPadding();
      if (cur && cur.bottom === b) return;
      map.setPadding({ top: 0, left: 0, right: 0, bottom: b });
    },
    /** Onglet caché, appli en arrière-plan : plus aucune image demandée. */
    pause: function () { paused = true; spinning = false; if (map) map.stop(); },
    resume: function () {
      paused = false; shown = true;
      if (!map) return;
      map.resize(); map.triggerRepaint();
      if (styleLoaded && idleSent && !touched && !spun) { spun = true; startSpin(8000); }
      if (idleSent) { probe(); addSatellite(); scheduleDetail(500); }
    },
    state: function () {
      if (!map) return null;
      var c = map.getCenter();
      return { lat: c.lat, lon: c.lng, zoom: map.getZoom(), bearing: map.getBearing(), pitch: map.getPitch(), styleLoaded: styleLoaded, mode: opts.mode, quality: quality, pixelRatio: map.getPixelRatio ? map.getPixelRatio() : null, images: map.listImages ? map.listImages().filter(function (i) { return i.indexOf('nk-e-') === 0; }).length : null, projection: (map.getProjection && map.getProjection()) || null, detail: detail.ready, swapped: detail.swapped, idle: idleSent, layers: (map.getStyle().layers || []).length };
    }
  };

  // les workers de MapLibre démarrent maintenant, pendant que Kotlin répond « loaded » par init (le démarrage d'un worker coûte cher sur téléphone)
  try { if (maplibregl.prewarm) maplibregl.prewarm(); } catch (e) { }
  send({ type: 'loaded' });
})();
