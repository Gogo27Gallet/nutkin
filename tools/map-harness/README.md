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

## Banc QA (stress et invariants) : `bench-qa.js`
Revue indépendante de la robustesse et de la fluidité, en Node + Playwright (`NODE_PATH=$(npm root -g) node tools/map-harness/bench-qa.js`).
Même principe que le reste du banc (Chromium sans écran, WebGL logiciel SwiftShader, faux `window.NutkinBridge`, vraies fonctions
`NutkinMap.*`), mais il joue des scénarios de stress et **vérifie des invariants** au lieu de prendre des captures. Il sert un serveur
HTTP local sur `app/src/main/assets/map` et `/thumbs/<nom>` (vignettes de `res/drawable-nodpi`), comme `WebViewAssetLoader`.
Réseau : `HTTPS_PROXY` si présent (styles OpenFreeMap, imagerie Esri). Hors ligne, il sert les fichiers de la carte par interception
(CDP coupe aussi localhost), ce qui reproduit l'APK : fichiers locaux, tout le reste coupé.

```
node tools/map-harness/bench-qa.js                      # tous les scénarios (plusieurs minutes)
node tools/map-harness/bench-qa.js --quick              # versions courtes
node tools/map-harness/bench-qa.js --only s02,s07       # certains scénarios
node tools/map-harness/bench-qa.js --map-dir <dossier>  # comparer une autre version de assets/map
node tools/map-harness/bench-qa.js --json rapport.json --no-fail
```
Sortie : un tableau Scénario / Contrôle / Statut / Mesure / Attendu. **FAIL** = invariant violé (défaut), **WARN** = suspect ou borne
dépassée sur matériel émulé, **INFO** = mesure seule ; code de sortie 1 s'il y a un FAIL (sauf `--no-fail`).

| Id  | Ce qui est joué | Invariants vérifiés |
|-----|-----------------|---------------------|
| s01 | démarrage en ligne, 6 épingles photo | première image < 12 s, aucune requête réseau avant elle, épingles dessinées, détail + imagerie ajoutés, capture non vide |
| s02 | 500 épingles (200 photos), CPU ×4 | temps de `setPins`, plafond de vignettes (150) et d'images emoji (60), vignettes demandées en parallèle, regroupements, coût d'un pan avec / sans épingles, coût du texte invisible |
| s03 | 100 émojis distincts à l'écran | plafond `MAX_IMAGES` |
| s04 | rafales `setPins` ×200, `setSelected` ×300, vols / glissements / cadrages mélangés | pas d'exception, état final cohérent (dernière liste, dernière sélection), caméra valide, tas JS stable |
| s05 | 12 bascules clair/sombre + langue (satellite) | imagerie non recréée, couches / sources stables, pas d'écouteurs en plus, la qualité « lite » survit au changement de thème |
| s06 | bascules plan clair/sombre (mode du banc) | démontage du détail sans fuite (couches, sources, écouteurs, tas) |
| s07 | hors ligne dès le départ ; réseau qui revient ; coupure en cours d'usage (`context.setOffline`) | globe dessiné sans réseau, pas de détail demandé, imagerie ajoutée au retour, ≤ 3 `tilesError` |
| s08 | tout en 500 ; imagerie en 404 ; réseau lent (+3 s) ; style qui ne répond jamais | première image indépendante du réseau, pas de tempête de relances, globe non vide, délai maximal du chargement du style |
| s09 | CPU bridé ×1 / ×4 / ×6 (CDP) | première image bornée, images pendant un pan, tâches longues, bascule « lite » |
| s10 | 320×480 ×1, 360×640 ×2, 412×915 ×3, tablette, paysage, rotation | densité plafonnée à 2×, canevas redimensionné, épingles dessinées, `fitBounds` sous une fiche de 220 px |
| s11 | perte et retour du contexte WebGL (`WEBGL_lose_context`) ×3 | `contextLost` signalé, épingles redessinées, pas de `fatal` si tout est restauré |
| s12 | préchauffage, pause / reprise ×30, rotation d'accueil, toucher | rien ne tourne avant l'affichage, aucune image en pause, tas stable |
| s13 | caméra restaurée (rue inclinée) et valeurs extrêmes (zoom 25, pitch 80, NaN, latitude 95°) | restaurée à l'identique, bornes respectées, la carte démarre |
| s14 | 120 playlists qui se succèdent (épingles photo, itinéraire, cadrage, sélection) | images ≤ celles de la dernière playlist, couches / sources stables, tas JS stable |
| s15 | données invalides (coordonnées hors limites, textes de 20 000 caractères, emoji ZWJ, 2 000 épingles, NaN…) | aucune exception, une épingle valide se dessine encore |
| s16 | endurance : 8 × (15 × 150 épingles, vols, thèmes, pauses) | pente du tas JS, couches / sources / images bornées (les écouteurs JS sont seulement mesurés) |
| s17 | zoom maximal hors des villes (Bali, Atlas, Islande) | niveau d'imagerie demandé ≤ 18, aucune tuile grise « Map data not yet available » (Esri répond 200 hors couverture) |
| s18 | vignette en 404 puis disponible | l'épingle photo finit par remplacer l'emoji (la page doit redemander) |
| s19 | appareil très lent (CPU ×6, 390×760 ×2), avec et sans rotation d'accueil | la sonde de fluidité fait passer la carte en « lite » |

**Les chiffres de temps sont relatifs** : WebGL logiciel sur un processeur de serveur, partagé entre Chromium, son processus GPU logiciel,
les workers de MapLibre et, parfois, d'autres bancs lancés en même temps. Ils servent à comparer deux versions de la carte sur la même
machine et à repérer une régression grossière, pas à promettre 60 images/s sur un téléphone. Les invariants (booléens, comptages) sont fiables.
Non vérifiable ici : vraie WebView Android (Chromium embarqué, GPU Mali / Adreno / PowerVR), `shouldInterceptRequest` et le cache OkHttp,
mémoire native et GPU, thermique, `onTrimMemory`, rotation d'une vraie activité, cycle de vie Compose.
Les tests Kotlin de la logique du pont (file de commandes, lecture des événements, échappement JS, cohérence avec `map.js`) sont dans
`app/src/test/java/app/nutkin/ui/map/MapRobustnessTest.kt`.
