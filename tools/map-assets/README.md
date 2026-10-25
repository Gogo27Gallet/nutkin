# Fond de carte embarqué (globe instantané)

`python3 tools/map-assets/build.py` régénère, dans `app/src/main/assets/map/`, tout ce qui permet d'afficher le globe 3D
**sans réseau et en moins d'une seconde** (≈ 0,8 Mo au total, < 3 Mo exigés par `MapAssetsTest`) :

| Fichier | Contenu | Source | Licence |
|---|---|---|---|
| `basemap/{z}/{x}/{y}.webp` (85 tuiles, zoom 0-3, 256 px) | relief ombré + bathymétrie, recoloré en bleu, reprojeté en Web Mercator | Natural Earth II avec relief ombré et eaux, 1:50m (`NE2_50M_SR_W`, https://www.naturalearthdata.com/downloads/50m-raster-data/50m-natural-earth-2/) ; masque terre/mer : `ne_50m_land` | domaine public |
| `basemap/borders.geojson` | frontières terrestres, simplifiées (0,04°) | Natural Earth `ne_50m_admin_0_boundary_lines_land` | domaine public |
| `basemap/labels.geojson` | pays (noms français, `NAME_FR`) et 90 grandes villes, avec le zoom d'apparition (`z`) | Natural Earth `ne_50m_admin_0_countries`, `ne_50m_populated_places` | domaine public |
| `fonts/NotoSans-{Regular,Bold}/0-255.pbf` | glyphes latins (0-255) pour les étiquettes et les épingles hors ligne | Noto Sans (Google), PBF d'OpenMapTiles/OpenFreeMap (https://github.com/openmaptiles/fonts) | SIL Open Font License 1.1 |

Aucune donnée Esri, Google ou CARTO n'est embarquée. Pas de donnée OpenStreetMap non plus dans l'APK : l'attribution
« © les contributeurs d'OpenStreetMap » concerne le style détaillé chargé en ligne (CARTO / OpenFreeMap), elle reste affichée
(bouton ⓘ de la carte). Natural Earth est cité dans cette même fenêtre.

Les sources sont téléchargées une fois dans `tools/map-assets/.cache/` (≈ 90 Mo, ignoré par git) ; `--cache <dossier>` pour
les mettre ailleurs, `--quality` (WebP, 80 par défaut) pour ajuster le poids. Dépendances : `numpy`, `Pillow` (avec WebP),
`shapely`. La sortie est déterministe.

Palette : `OCEAN` et `LAND` en tête de `build.py` (demi-teintes bleues : `map.js` les assombrit en thème sombre et les éclaircit
en thème clair avec les propriétés `raster-brightness-*` de la couche `nk-base`). Après un changement, relancer
`python3 tools/map-harness/harness.py` pour regarder `docs/captures/map/offline_*`.

Les tuiles sont servies par `WebViewAssetLoader` (`https://appassets.androidplatform.net/assets/map/basemap/{z}/{x}/{y}.webp`) :
elles ne passent ni par le réseau ni par le cache disque `MapHttpCache` (qui ne gère que les hôtes de fonds distants).
