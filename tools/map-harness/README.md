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

## Fluidité : moteur adaptatif et banc d'essai (`bench.js`)

La carte n'a plus de réglage de qualité : `map.js` règle seule son coût (voir « moteur adaptatif » dans le fichier).
**Quatre paliers**, du plus riche (0) au plus économe (3). Aucun ne touche à la netteté (densité de pixels native, plafonnée à 2,
mêmes tuiles, mêmes polices) : ils coupent des détails, jamais des pixels.

| palier | atmosphère | antialiasing | noms / routes | épingles | mémoire |
|---|---|---|---|---|---|
| 0 riche | complète | oui | tous, dès les petits zooms | regroupement 50 px, 150 photos | cache 80 tuiles |
| 1 équilibré | réduite | oui | routes secondaires un zoom plus tard | 60 px, 100 photos | 60 tuiles |
| 2 sobre | mince | non | peu de noms, sans liserés, ponts ni écussons | 72 px, 60 photos, animations –20 % | 40 tuiles |
| 3 minimal | aucune | non | routes principales seules, très peu de noms | 90 px, 36 photos, animations –35 %, pas de rotation d'accueil | 24 tuiles |

- **Départ** : déduit du matériel (`navigator.deviceMemory`, `hardwareConcurrency`, version d'Android et de la WebView, et ce que le
  natif envoie : `quality: 'lite'` = téléphone modeste, jamais le palier 0 ; `hw: { ramMb, cores, hz, lowRam }` facultatif), puis du dernier
  palier TENU 30 s sur ce téléphone (`localStorage`). L'antialiasing est un attribut du contexte WebGL : il suit le palier de départ.
- **Réglage continu** : la durée des images est mesurée pendant les gestes, l'inertie et les vols (pas une sonde de 2 s au départ).
  Descente d'un palier (ou deux) dès que ≥ 25 % des images de la dernière seconde dépassent 25 ms ; remontée d'un palier seulement après
  45 s sans saccade (90e centile ≤ 1,25 période d'écran, 60/90/120 Hz détectés), et un palier quitté juste après une remontée est « brûlé »
  5 min, puis 10, 20… (pas de yo-yo). Un changement de palier n'est appliqué que doigt levé (travail différé : `later()`).
- **Hors geste** : photos des épingles chargées et décodées par petits lots (`requestIdleCallback`), les plus proches du centre d'abord ;
  mise à jour des épingles groupée ; sélection d'une épingle par `feature-state` (aucun rechargement de tuiles).

```
node tools/map-harness/bench.js --throttle 1,4,6 --dpr 1          # scénario complet, 3 ralentissements CPU (CDP) : ≈ 4 min chacun
node tools/map-harness/bench.js --scenario quick --throttle 4      # globe, ville, pan, sélection, playlist
node tools/map-harness/bench.js --scenario sim                     # le moteur seul, images SIMULÉES : descente, remontée, hystérésis, 60/90/120 Hz, « lite »
node tools/map-harness/bench.js --assets <ancien dossier map> --label AVANT   # compare avec une ancienne version (même API NutkinMap)
node tools/map-harness/bench.js --tier 3 --hw '{"memory":2,"cores":8}'        # fige un palier (départ d'un 2 Go)
```
Options : `--net cache|live|none` (le réseau est mis en cache disque dans `tools/map-harness/.bench-cache` à la première exécution, puis
rejoué : les exécutions suivantes sont reproductibles et sans internet), `--viewport 393x852`, `--dpr 1|2`, `--settle <s>` (usage préalable),
`--json <fichier>`. Phases : `globe`, `zoom`, `pan` (doigt + inertie), `rotate`, `tilt`, `pinch`, `select` (API puis toucher), `playlist`
(nouvelles épingles + itinéraire + cadrage). Rapport : médiane / p95 des durées entre deux images, images > 33 et > 50 ms, coût JS d'une
image, tâches longues, latence de sélection, palier atteint.

**Les chiffres sont RELATIFS.** Le rendu est logiciel (SwiftShader) et le ralentissement CPU ne touche que le fil principal de la page :
ils servent à comparer deux versions du code sur la même machine, pas à prédire les ms d'un vrai GPU de téléphone. Sur une machine
chargée par d'autres tâches (ce qui arrive en CI) les durées d'image gonflent et le moteur adaptatif descend au palier minimal : relancer
en alternant les versions et comparer les médianes. Les photos sont les 7 vignettes du dépôt, servies sous `/thumbs/<n>`.
