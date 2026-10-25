# Banc d'essai de la carte (globe)

La carte de l'app est `app/src/main/assets/map/` (MapLibre GL JS 5.24.0 + `map.js`), chargée dans une WebView.
Robolectric ne sait pas la faire tourner : ce banc l'ouvre dans Chromium sans écran (WebGL logiciel SwiftShader),
avec un faux `window.NutkinBridge`, et appelle les mêmes fonctions `NutkinMap.*` que le code Kotlin.

```
pip install playwright   # Chromium : /opt/pw-browsers/chromium (ou --chromium <chemin>)
python3 tools/map-harness/harness.py            # captures dans docs/captures/map/
```

Captures (393 × 852, ×2) pour « sombre », « clair » et « satellite » : `globe_*` (globe dézoomé, épingles, ma position),
`europe_*` (pays et villes), `rome_*` (rue, épingle choisie, marge basse de 300 px comme sous une fiche).
Le rapport JSON indique si le style a chargé, la projection (`globe`) et les erreurs de tuiles.
Il faut le réseau (styles CARTO / OpenFreeMap, imagerie Esri, relief AWS).

## Globe instantané (fond embarqué)
- `harness.py` prend aussi les captures **hors ligne** (`offline_globe_*`, `offline_europe_*` : requêtes externes refusées,
  `navigator.onLine` faux) : elles prouvent que le globe 3D, ses frontières, ses pays et ses villes s'affichent sans réseau.
- `load.py --relief [--throttle 4] [--latency 150] [--offline] [--light] [--shot x.png] [--assets <ancien dossier map>]` mesure le temps
  jusqu'à la première image (globe + épingles), les requêtes et Ko réseau avant celle-ci (0 attendu), et le moment où le style
  détaillé est ajouté. Résultats commentés : `docs/captures/map/MESURES.md`. Le fond embarqué se régénère avec `tools/map-assets/build.py`.
