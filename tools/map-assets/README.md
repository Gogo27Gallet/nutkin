# Fond de carte embarqué (globe instantané)

`python3 tools/map-assets/build.py` régénère, dans `app/src/main/assets/map/`, tout ce qui permet d'afficher le globe 3D
**sans réseau et en moins d'une seconde** (≈ 1,8 Mo au total, < 3 Mo exigés par `MapAssetsTest`) :

| Fichier | Contenu | Source | Licence |
|---|---|---|---|
| `basemap/{z}/{x}/{y}.webp` (341 tuiles, zoom 0-4, 256 px, 0,95 Mo) | la Terre vue de l'espace : mers recolorées aux tons d'Esri (plateaux continentaux plus clairs), reprojetée en Web Mercator — `satellite.py` | Blue Marble Next Generation, juillet 2004, version 21600 × 10800 (NASA Earth Observatory, https://visibleearth.nasa.gov/images/74393) ; tracés `ne_50m_land`, `ne_50m_lakes` | domaine public |
| `basemap/borders.geojson` | frontières terrestres, simplifiées (0,04°) | Natural Earth `ne_50m_admin_0_boundary_lines_land` | domaine public |
| `basemap/labels.geojson` | pays (noms français, `NAME_FR`) et 90 grandes villes, avec le zoom d'apparition (`z`) | Natural Earth `ne_50m_admin_0_countries`, `ne_50m_populated_places` | domaine public |
| `fonts/NotoSans-{Regular,Bold}/0-255.pbf` | glyphes latins (0-255) pour les étiquettes et les épingles hors ligne | Noto Sans (Google), PBF d'OpenMapTiles/OpenFreeMap (https://github.com/openmaptiles/fonts) | SIL Open Font License 1.1 |

Aucune donnée Esri, Google ou CARTO n'est embarquée. Pas de donnée OpenStreetMap non plus dans l'APK : l'attribution
« © les contributeurs d'OpenStreetMap » concerne les routes et noms chargés en ligne (OpenFreeMap), l'imagerie satellite
en ligne est celle d'Esri ; tout est affiché par le bouton ⓘ de la carte, avec Natural Earth et la NASA.

Les sources sont téléchargées une fois dans `tools/map-assets/.cache/` (≈ 90 Mo, ignoré par git) ; `--cache <dossier>` pour
les mettre ailleurs, `--quality` (WebP, 80 par défaut) pour ajuster le poids. Dépendances : `numpy`, `Pillow` (avec WebP),
`shapely`. La sortie est déterministe.

Globe : `python3 tools/map-assets/satellite.py` (appelé aussi par `build.py`) refait seulement les tuiles. Le zoom 4
(`--zmax 4`, par défaut) demande la version 21600 × 10800 de Blue Marble (22 Mo, téléchargée une fois dans le cache) ; `--zmax 3`
refait l'ancien globe (85 tuiles, version 5400 × 2700). Pourquoi le zoom 4 : sans réseau, le globe doit rester net jusqu'au zoom
~3,5 sur un écran dense ; avec le zoom 3 seul, il était flou (une tuile de 256 px pour 1 000 px d'écran) dès le zoom 2. Les
zoom 5 n'a pas de place dans les 3 Mo (4 fois plus de tuiles que le zoom 4, soit plus de 2 Mo estimés) : au-delà, hors ligne, la Terre s'étire. Teintes des mers
(`DEEP`, `MID`, `SHALLOW`) et des terres en tête du fichier, relevées sur l'imagerie Esri des petites échelles pour que le
passage au satellite en ligne (zoom 3 et plus) ne se voie pas ; `--preview monde.png` pour regarder le résultat à plat.

Les tuiles sont servies par `WebViewAssetLoader` (`https://appassets.androidplatform.net/assets/map/basemap/{z}/{x}/{y}.webp`) :
elles ne passent ni par le réseau ni par le cache disque `MapHttpCache` (qui ne gère que les hôtes de fonds distants).
