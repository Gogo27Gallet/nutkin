package app.nutkin.ui.map

/**
 * Fonds de carte : un seul endroit pour changer de fournisseur.
 *
 * - Sombre : CARTO Dark Matter (sans clé). L'offre gratuite de CARTO est prévue pour un usage léger :
 *   au-delà, prendre une offre CARTO ou héberger ses tuiles (OpenMapTiles, Protomaps…) et changer [DARK].
 * - Clair : OpenFreeMap Positron (sans clé, sans limite annoncée, dons bienvenus).
 *
 * Le moteur (MapLibre GL JS 5, `assets/map/`) démarre sur un style embarqué (fond Natural Earth z0-3, frontières, étiquettes,
 * glyphes : `assets/map/basemap/`, `fonts/`, voir tools/map-assets/) en projection globe, sans réseau. [DARK] / [LIGHT] sont
 * ajoutés couche par couche après la première image. Toujours le globe 3D ; la carte plate n'apparaît que de très près
 * (transition automatique de MapLibre), jamais selon la qualité.
 */
object MapStyles {
    const val DARK = "https://basemaps.cartocdn.com/gl/dark-matter-gl-style/style.json"
    /** Clair : « Liberty » (OpenFreeMap) : parcs, eau, routes en couleur, lieux d'intérêt et bâtiments en 3D, à la Google Maps. */
    const val LIGHT = "https://tiles.openfreemap.org/styles/liberty"

    const val ATTRIBUTION_DARK = "© les contributeurs d'OpenStreetMap · © CARTO · Natural Earth · MapLibre"
    const val ATTRIBUTION_LIGHT = "© les contributeurs d'OpenStreetMap · OpenFreeMap © OpenMapTiles · Natural Earth · MapLibre"
    const val MAPLIBRE = "https://maplibre.org"

    /**
     * « Satellite » : imagerie Esri World Imagery (tuiles raster), avec les étiquettes et frontières de [DARK] par-dessus.
     * Conditions Esri : usage soumis aux « Esri Master License Agreement » / conditions ArcGIS ; mention « Tiles © Esri » obligatoire.
     */
    const val SATELLITE_TILES = "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}"
    const val ATTRIBUTION_SATELLITE = "Tiles © Esri — Source : Esri, Maxar, Earthstar Geographics · étiquettes © CARTO, © OpenStreetMap · MapLibre"
    const val ESRI_TERMS = "https://www.esri.com/en-us/legal/terms/full-master-agreement"

    /** Relief (ombrage) : tuiles d'altitude Terrarium, AWS Open Data (Mapzen/Tilezen, licences des sources dans leur README). */
    const val DEM_TILES = "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/{z}/{x}/{y}.png"
    const val OSM_COPYRIGHT = "https://www.openstreetmap.org/copyright"
    const val CARTO_ATTRIBUTION = "https://carto.com/attributions"
    const val OPENFREEMAP = "https://openfreemap.org"

    fun url(dark: Boolean) = if (dark) DARK else LIGHT
    const val ATTRIBUTION_RELIEF = " · relief : Mapzen, AWS Terrain Tiles"
    fun attribution(dark: Boolean, satellite: Boolean = false, relief: Boolean = false): String {
        val fr = (if (satellite) ATTRIBUTION_SATELLITE else if (dark) ATTRIBUTION_DARK else ATTRIBUTION_LIGHT) + if (relief && !satellite) ATTRIBUTION_RELIEF else ""
        return if (app.nutkin.core.Lang.fr) fr else fr
            .replace("les contributeurs d'OpenStreetMap", "OpenStreetMap contributors")
            .replace("Source :", "Source:").replace("étiquettes", "labels").replace("relief :", "terrain:")
    }
}
