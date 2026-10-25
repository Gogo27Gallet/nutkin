# Lieux : API pour l'UI

Plusieurs lieux par vidéo (« 4 restos à Rome »). Tout est local d'abord : la sauvegarde ne dépend jamais du réseau ; le géocodage (Nominatim, 1 requête/s) se fait pendant que la feuille est ouverte, puis en arrière-plan (`EnrichWorker`).
Aucune note ni prix : OSM ne les fournit pas. Photo : Wikipédia pour monuments/villes/plages… sinon `null` → utiliser la vignette de la vidéo.

## core (`app.nutkin.core`)
- `PlaceCategory` (enum) : `label` (FR), `emoji`, `family` (FOOD, TRAVEL, OUTING, SHOPPING, SPORT, OTHER), `isArea`. `PlaceCategory.fromName(String?)` (tolérant, défaut `OTHER` « 📍 Lieu »).
  Valeurs : RESTAURANT 🍽️, CAFE ☕, BAR 🍸, BAKERY 🥐, ICE_CREAM 🍦, FAST_FOOD 🍔, NIGHTCLUB 🪩, HOTEL 🏨, MUSEUM 🏛️, MONUMENT 🗼, WORSHIP ⛪, VIEWPOINT 🌄, ATTRACTION 🎡, BEACH 🏖️, PARK 🌳, NATURE 🥾, SHOP 🛍️, MARKET 🧺, SUPERMARKET 🛒, GYM 🏋️, SPA 💆, CINEMA 🎬, THEATRE 🎭, STATION 🚉, AIRPORT ✈️, CITY 🏙️, REGION 🗺️, COUNTRY 🌍, OTHER 📍.
- `PlaceKind { VENUE, AREA }` · `PlaceSource { TIKTOK_POI, PAGE, MARKER, LIST, MENTION, GAZETTEER, HASHTAG, USER }`.
- `PlaceCandidate(name, address, lat?, lon?, kind, confidence 0..1, source, context: Place?, contextIsCountry, category, position, details: PlaceDetails?)` ; `displayCategory`, `located`, `key`, `toPlace()`.
- `PlaceDetails(name, address, lat?, lon?, category, osmId?, website, phone, openingHours, cuisine, photoUrl?, wikipedia?)`.
- `PlaceExtractor.extractAll(text, gazetteer = Gazetteer.default, poi: Place? = null): List<PlaceCandidate>` ; `PlaceExtractor.defaultSelection(list): List<Boolean>`. (`fromCaption` inchangé.)
- `Geocoder.search(query): List<GeoResult>` (inchangé, maintenant limité à 1 req/s) ; `Geocoder.enrich(candidate, near = candidate.context): EnrichResult` (`Found(details)` / `NotFound` / `Offline`).
- `PlaceChoice(candidate, selected, status: PlaceStatus {LOADING, DONE, FAILED}, userSet)` : `name`, `category`, `emoji`, `photoUrl`, `located`, `subtitle` (« Restaurant · Via della Paglia 1, Roma »).

## Feuille de partage (`share/ShareViewModel.kt`)
`ShareState` garde tous ses champs ; ajouts :
- `places: List<PlaceChoice>` : tous les lieux repérés, dans l'ordre ; seuls les `selected` sont rangés. `status` passe de LOADING à DONE/FAILED au fil des réponses (affiche un shimmer pendant LOADING ; FAILED = on garde le nom, sans carte).
- `placeSummary: String?` : « On a trouvé 4 lieux » / « On a trouvé 1 lieu » / null.
- `selectedPlaces`, `placesLoading`.
- `place: Place?` : toujours le premier lieu coché (compatibilité avec l'ancienne puce unique).

Fonctions : `onTogglePlace(index)`, `onRemovePlace(index)` (ne revient pas), `onAddPlace(place: Place)` (résultat de `repo.geocoder.search`, ajouté coché puis enrichi), `removePlace()` (ancienne API : décoche tout), `onRanger()` (jamais bloqué ; enregistre les lieux cochés avec l'enrichissement déjà obtenu, le reste finit en arrière-plan).
Le tri auto tient compte des genres : restos/cafés/bars → « Bonnes tables », villes/plages/musées → « Escapades ».

Par défaut : les lieux précis (confiance ≥ 0,5) sont cochés ; les villes/pays ne le sont que s'il n'y a aucun lieu précis (« Lisbonne, Porto et Faro »).

## Données (`app.nutkin.data`)
- `SaveEntity` : + `favorite: Boolean`, `done: Boolean`. `placeName/placeAddress/lat/lon` = lieu principal (premier), tenus à jour automatiquement.
- `SavePlaceEntity` (table `save_places`) : `id, saveId, uid, name, address, lat?, lon?, category (nom d'enum), emoji, kind, context, osmId?, website, phone, openingHours, cuisine, photoUrl?, note, position, confidence, source, enrichStatus (PENDING/DONE/FAILED), createdAt, updatedAt` ; `located`, `categoryEnum`, `label`, `toPlace()`.
- `PlaceWithSave(place: SavePlaceEntity, save: SaveEntity)` : pour la carte.
- `NearPlace(item: PlaceWithSave, distanceKm)`.

`SaveRepository` (tout est `suspend` ou `Flow`) :
| Fonction | Rôle |
|---|---|
| `observePlaces(): Flow<List<PlaceWithSave>>` | tous les lieux (vidéos récentes d'abord) |
| `observeLocatedPlaces()` | seulement ceux avec lat/lon (épingles) |
| `observePlacesInCollection(collectionId)` | lieux d'une playlist |
| `observePlacesOf(saveId): Flow<List<SavePlaceEntity>>` / `placesOf(saveId)` / `getPlace(id)` | lieux d'une fiche, dans l'ordre |
| `observePlaceCountsBySave(): Flow<Map<Long, Int>>` | « 4 lieux » sous une carte |
| `observePlaceCountsByCollection(): Flow<Map<Long?, Int>>`, `observePlaceCount()` | sous-titres de playlists, onglet Lieux |
| `addPlaces(saveId, List<PlaceCandidate>)`, `addPlace(saveId, Place)` | ajout (doublons ignorés), géocodage différé |
| `updatePlace(SavePlaceEntity)`, `setPlaceNote(placeId, note)` | modification |
| `removePlace(placeId)` | retrait (le suivant devient principal) |
| `setPrimaryPlace(placeId)` | le met en position 0 |
| `setFavorite(id, Boolean)`, `setDone(id, Boolean)`, `observeFavorites()`, `observeDone()` | onglets Favoris / Fait |
| `placesNear(lat, lon, radiusKm = 5.0, limit = 50): List<NearPlace>` | « à proximité » |
| `locateAll(saveId)` | géocode les lieux en attente (utilisé par `EnrichWorker`) |
| `setPlace(id, Place?)` | ancienne API : remplace/retire le lieu principal |

Partage/export : `PlaylistShare.text/markdown/csv(…, places: Map<Long, List<SavePlaceEntity>> = emptyMap())` ; `repo.placesBySave()` fournit la map. `exportJson()` inclut `places`, `favorite`, `done`.
