package app.nutkin.ui

import android.content.Context
import android.content.Intent
import android.net.Uri

/** Ouvrir un lieu dans l'appli de cartes de l'utilisateur (Google Maps de préférence, sinon le navigateur). */
object MapsIntents {
    private const val GMAPS = "com.google.android.apps.maps"

    fun webUrl(lat: Double, lon: Double, name: String? = null): String =
        "https://www.google.com/maps/search/?api=1&query=$lat,$lon"

    fun routeUrl(lat: Double, lon: Double): String = "https://www.google.com/maps/dir/?api=1&destination=$lat,$lon&travelmode=walking"

    /**
     * Itinéraire passant par plusieurs lieux (dans l'ordre), depuis ta position. Google Maps accepte 9 étapes
     * intermédiaires au plus : au-delà, on garde les 10 premiers lieux.
     */
    fun routeUrl(points: List<Pair<Double, Double>>): String? {
        if (points.isEmpty()) return null
        val list = points.take(10)
        val dest = list.last()
        val way = list.dropLast(1).joinToString("|") { "${it.first},${it.second}" }
        return "https://www.google.com/maps/dir/?api=1&destination=${dest.first},${dest.second}" +
            (if (way.isNotEmpty()) "&waypoints=" + Uri.encode(way) else "") + "&travelmode=walking"
    }

    fun open(context: Context, lat: Double, lon: Double, label: String) {
        val geo = Uri.parse("geo:$lat,$lon?q=$lat,$lon(${Uri.encode(label)})")
        start(context, Intent(Intent.ACTION_VIEW, geo), fallback = Uri.parse(webUrl(lat, lon, label)))
    }

    /** Itinéraire : Google Maps s'il est installé, sinon le lien web (n'importe quel navigateur ou appli de cartes). */
    fun route(context: Context, lat: Double, lon: Double, @Suppress("UNUSED_PARAMETER") label: String) {
        app.nutkin.data.Analytics.feature("directions")
        val url = Uri.parse(routeUrl(lat, lon))
        start(context, Intent(Intent.ACTION_VIEW, url).setPackage(GMAPS), fallback = url)
    }

    fun routeMany(context: Context, points: List<Pair<Double, Double>>) {
        val url = Uri.parse(routeUrl(points) ?: return)
        start(context, Intent(Intent.ACTION_VIEW, url).setPackage(GMAPS), fallback = url)
    }

    fun share(context: Context, lat: Double, lon: Double, label: String) {
        app.nutkin.data.Analytics.feature("share_place")
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, "$label\n${webUrl(lat, lon, label)}")
        runCatching { context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /** Recherche Google Maps officielle d'un lieu (« nom ville ») : avis, notes, photos et horaires y sont. */
    fun reviewsUrl(name: String, where: String): String =
        "https://www.google.com/maps/search/?api=1&query=" + Uri.encode(listOf(name, where).filter { it.isNotBlank() }.joinToString(" "))

    /** « Avis et notes » : l'appli Google Maps si elle est là, sinon le lien web. Aucune récupération de données Google. */
    fun reviews(context: Context, name: String, where: String) {
        app.nutkin.data.Analytics.feature("reviews")
        val url = Uri.parse(reviewsUrl(name, where))
        start(context, Intent(Intent.ACTION_VIEW, url).setPackage(GMAPS), fallback = url)
    }

    fun dial(context: Context, phone: String) {
        app.nutkin.data.Analytics.feature("call")
        runCatching { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + phone.filter { it.isDigit() || it == '+' })).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    private fun start(context: Context, intent: Intent, fallback: Uri) {
        val ok = runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        if (!ok) runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, fallback).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}
