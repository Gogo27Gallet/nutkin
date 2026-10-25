package app.nutkin.core

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Projection orthographique : ce qu'on voit d'un globe de centre (lat0, lon0). Pure, testée. */
object GlobeMath {
    /** x vers la droite, y vers le haut (−1..1 sur le disque), z > 0 si le point est du côté visible. */
    data class P(val x: Float, val y: Float, val z: Float)

    fun project(lat: Double, lon: Double, lat0: Double, lon0: Double): P {
        val dl = lon - lon0
        val cl = cos(lat)
        val x = cl * sin(dl)
        val y = cos(lat0) * sin(lat) - sin(lat0) * cl * cos(dl)
        val z = sin(lat0) * sin(lat) + cos(lat0) * cl * cos(dl)
        return P(x.toFloat(), y.toFloat(), z.toFloat())
    }

    /** Point du globe sous un point de l'écran (x, y dans −1..1), ou null hors du disque. */
    fun unproject(x: Float, y: Float, lat0: Double, lon0: Double): Pair<Double, Double>? {
        val r2 = x * x + y * y
        if (r2 > 1f) return null
        val z = sqrt(1f - r2).toDouble()
        val lat = asin(z * sin(lat0) + y * cos(lat0))
        val lon = lon0 + atan2(x.toDouble(), z * cos(lat0) - y * sin(lat0))
        return lat to lon
    }
}
