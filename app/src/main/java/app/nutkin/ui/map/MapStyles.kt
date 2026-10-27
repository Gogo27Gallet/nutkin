package app.nutkin.ui.map

import app.nutkin.core.Lang

/**
 * Fonds de carte : un seul endroit pour changer de fournisseur. La carte est toujours en satellite :
 *
 * - Globe (dézoomé) : Blue Marble de la NASA, embarqué dans l'app (`assets/map/basemap/`, voir tools/map-assets/) :
 *   instantané et hors ligne.
 * - Imagerie (à partir du zoom 3) : Esri World Imagery, tuiles raster sans clé.
 * - Routes, frontières et noms par-dessus : OpenFreeMap « Liberty » (sans clé, sans limite annoncée, dons bienvenus),
 *   dont seules ces couches sont gardées.
 *
 * Le moteur (MapLibre GL JS 5, `assets/map/`) démarre sur le globe embarqué en projection globe, puis ajoute l'imagerie et
 * les routes après la première image. La carte plate n'apparaît que de très près (transition automatique de MapLibre).
 */
object MapStyles {
    /** Routes, frontières et noms posés sur l'imagerie. */
    const val ROADS = "https://tiles.openfreemap.org/styles/liberty"
    const val MAPLIBRE = "https://maplibre.org"

    /**
     * Imagerie Esri World Imagery (tuiles raster). Conditions Esri : usage soumis aux « Esri Master License Agreement » /
     * conditions ArcGIS ; mention « Tiles © Esri » obligatoire.
     */
    const val SATELLITE_TILES = "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}"
    const val ESRI_TERMS = "https://www.esri.com/en-us/legal/terms/full-master-agreement"
    const val OSM_COPYRIGHT = "https://www.openstreetmap.org/copyright"
    const val OPENFREEMAP = "https://openfreemap.org"
    const val NASA = "https://visibleearth.nasa.gov/images/74393"

    const val ATTRIBUTION = "Tiles © Esri — Source : Esri, Maxar, Earthstar Geographics · routes et noms © les contributeurs d'OpenStreetMap, " +
        "OpenFreeMap © OpenMapTiles · globe : NASA Blue Marble, Natural Earth · MapLibre"

    fun attribution(): String = if (Lang.fr) ATTRIBUTION else ATTRIBUTION
        .replace("Source :", "Source:").replace("routes et noms", "roads and labels")
        .replace("les contributeurs d'OpenStreetMap", "OpenStreetMap contributors").replace("globe :", "globe:")
}
