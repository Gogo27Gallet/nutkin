package app.nutkin.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class Metadata(
    val title: String? = null,
    val caption: String? = null,
    val author: String? = null,
    val thumbnailUrl: String? = null,
    val place: Place? = null,
    /** « Titre — Artiste » de la musique ; vide pour un son original. */
    val music: String = "",
    /** Paroles et textes à l'écran ([Transcript.encode]). */
    val transcript: String = "",
    /** Sous-titres à télécharger (TikTok). */
    val subtitleUrl: String? = null,
) {
    val isEmpty get() = title.isNullOrBlank() && caption.isNullOrBlank() && thumbnailUrl.isNullOrBlank()
}

sealed interface FetchResult {
    data class Success(val metadata: Metadata, val source: String) : FetchResult
    /** [offline] : pas de réseau (on réessaiera) ; sinon la page ne donne rien (Instagram, lien privé…). */
    data class Failure(val reason: String, val offline: Boolean) : FetchResult
}

/** Parsing pur, sans réseau : testable en JVM. */
object MetadataParser {

    fun parseOEmbed(json: String): Metadata? {
        val o = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val title = o.optString("title").takeIf { it.isNotBlank() } ?: titleFromEmbedHtml(o.optString("html"))
        val m = Metadata(
            title = title?.let { deriveTitle(it) },
            caption = title,
            author = o.optString("author_name").takeIf { it.isNotBlank() },
            thumbnailUrl = o.optString("thumbnail_url").takeIf { it.isNotBlank() },
        )
        return m.takeUnless { it.isEmpty }
    }

    private val paragraph = Regex("<p[^>]*>(.*?)</p>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val anchor = Regex("<a[^>]*>(.*?)</a>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val anyTag = Regex("<[^>]+>")

    /** X : le texte du post est dans le premier <p> ; Reddit : le titre est le premier lien. */
    internal fun titleFromEmbedHtml(html: String): String? {
        if (html.isBlank()) return null
        val raw = paragraph.find(html)?.groupValues?.get(1) ?: anchor.find(html)?.groupValues?.get(1) ?: return null
        return unescape(raw.replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n").replace(anyTag, "")).trim().takeIf { it.isNotBlank() }
    }

    private val tiktokJson = Regex("<script id=\"__UNIVERSAL_DATA_FOR_REHYDRATION__\"[^>]*>(.*?)</script>", RegexOption.DOT_MATCHES_ALL)

    /**
     * Page web TikTok (servie à un navigateur mobile) : légende, auteur, couverture et, quand le créateur
     * l'a ajouté, le lieu (`poi`). Plus fiable que l'oEmbed, qui ne renvoie parfois qu'un lecteur.
     */
    fun parseTikTokPage(html: String): Metadata? {
        val json = tiktokJson.find(html)?.groupValues?.get(1) ?: return null
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val scope = root.optJSONObject("__DEFAULT_SCOPE__") ?: return null
        val detail = scope.optJSONObject("webapp.video-detail") ?: scope.optJSONObject("webapp.reflow.video.detail") ?: return null
        val item = detail.optJSONObject("itemInfo")?.optJSONObject("itemStruct") ?: return null
        val desc = item.optString("desc").takeIf { it.isNotBlank() }
        val poi = item.optJSONObject("poi")
        val place = poi?.optString("name")?.takeIf { it.isNotBlank() }?.let {
            Place(
                name = it,
                address = poi.optString("address"),
                lat = poi.optString("latitude").toDoubleOrNull(),
                lon = poi.optString("longitude").toDoubleOrNull(),
            )
        }
        // publications en photos : leur titre est à part de la légende
        val photoTitle = item.optJSONObject("imagePost")?.optString("title")?.takeIf { it.isNotBlank() && it != desc }
        val caption = listOfNotNull(photoTitle, desc).joinToString("\n").ifBlank { null }
        val music = item.optJSONObject("music")?.let { musicName(it.optString("title"), it.optString("authorName"), it.optBoolean("original")) }.orEmpty()
        val screen = item.optJSONArray("stickersOnItem")?.let { stickers ->
            (0 until stickers.length()).mapNotNull { i ->
                val texts = stickers.optJSONObject(i)?.optJSONArray("stickerText") ?: return@mapNotNull null
                val text = (0 until texts.length()).joinToString(" ") { texts.optString(it).replace('\u00a0', ' ').trim() }.trim()
                if (text.isBlank()) null else TimedLine(-1, text)
            }
        }.orEmpty()

        val m = Metadata(
            title = caption?.let { deriveTitle(it) },
            caption = caption,
            music = music,
            transcript = Transcript.encode(screen),
            subtitleUrl = subtitleUrl(item),
            author = item.optJSONObject("author")?.optString("nickname")?.takeIf { it.isNotBlank() },
            thumbnailUrl = item.optJSONObject("video")?.optString("cover")?.takeIf { it.isNotBlank() },
            place = place,
        )
        return m.takeUnless { it.isEmpty }
    }

    /** Les sous-titres écrits par le créateur, sinon ceux reconnus dans la langue de la vidéo, sinon une traduction. */
    private fun subtitleUrl(item: JSONObject): String? {
        val list = item.optJSONObject("video")?.optJSONArray("subtitleInfos") ?: return null
        return (0 until list.length()).mapNotNull { list.optJSONObject(it) }
            .filter { it.optString("Url").startsWith("https://") }
            .minByOrNull { when (it.optString("Source")) { "LC" -> 0; "ASR" -> 1; "MT" -> 3; else -> 2 } }
            ?.optString("Url")
    }

    private val originalSounds = listOf("original sound", "original audio", "son original", "sonido original", "suono originale", "som original", "originalton", "оригинальный", "オリジナル", "الصوت الأصلي")

    fun musicName(title: String, artist: String, original: Boolean): String {
        val t = title.trim()
        if (original || t.isEmpty() || originalSounds.any { t.lowercase().startsWith(it) }) return ""
        return (if (artist.isBlank()) t else "$t — ${artist.trim()}").take(160)
    }

    private val igContext = Regex(""""contextJSON":("[^"\\]*+(?:\\.[^"\\]*+)*+")""")

    /** Page intégrable d'une publication Instagram publique : légende, auteur, image, lieu et musique, sans connexion. */
    fun parseInstagramEmbed(html: String): Metadata? {
        val quoted = igContext.find(html)?.groupValues?.get(1) ?: return null
        val media = runCatching {
            val text = org.json.JSONTokener(quoted).nextValue() as String
            JSONObject(text).optJSONObject("gql_data")?.optJSONObject("shortcode_media")
        }.getOrNull() ?: return null
        val caption = media.optJSONObject("edge_media_to_caption")?.optJSONArray("edges")?.optJSONObject(0)
            ?.optJSONObject("node")?.optString("text")?.takeIf { it.isNotBlank() }
        val song = media.optJSONObject("clips_music_attribution_info")
        val m = Metadata(
            title = caption?.let { deriveTitle(it) },
            caption = caption,
            author = media.optJSONObject("owner")?.optString("username")?.takeIf { it.isNotBlank() },
            thumbnailUrl = media.optString("display_url").takeIf { it.startsWith("https://") },
            place = media.optJSONObject("location")?.optString("name")?.takeIf { it.isNotBlank() }?.let { Place(it) },
            music = song?.let { musicName(it.optString("song_name"), it.optString("artist_name"), it.optBoolean("uses_original_audio")) }.orEmpty(),
        )
        return m.takeUnless { it.isEmpty }
    }

    private val ytDescription = Regex(""""attributedDescription":\{"content":("[^"\\]*+(?:\\.[^"\\]*+)*+")|"shortDescription":("[^"\\]*+(?:\\.[^"\\]*+)*+")""")

    /** La description d'une vidéo YouTube (les adresses et recettes y sont souvent). */
    fun parseYouTubeDescription(html: String): String? {
        val m = ytDescription.find(html) ?: return null
        val quoted = m.groupValues[1].ifEmpty { m.groupValues[2] }
        return runCatching { org.json.JSONTokener(quoted).nextValue() as String }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.take(5000)
    }

    /** Coordonnées ou lieu publiés dans les balises de la page (Open Graph « place », JSON-LD). */
    private fun placeFromHtml(html: String, props: Map<String, String>): Place? {
        val lat = (props["place:location:latitude"] ?: props["og:latitude"])?.toDoubleOrNull()
        val lon = (props["place:location:longitude"] ?: props["og:longitude"])?.toDoubleOrNull()
        val name = props["og:locality"] ?: props["place:name"]
            ?: Regex("\"contentLocation\"\\s*:\\s*\\{[^}]*\"name\"\\s*:\\s*\"([^\"]{2,80})\"").find(html)?.groupValues?.get(1)
            ?: Regex("\"location\"\\s*:\\s*\\{[^}]*\"name\"\\s*:\\s*\"([^\"]{2,80})\"").find(html)?.groupValues?.get(1)
        return if (name != null) Place(unescape(name), lat = lat, lon = lon) else null
    }

    private val metaTag = Regex("<meta\\s[^>]*>", setOf(RegexOption.IGNORE_CASE))
    private val attr = Regex("""([a-zA-Z:_-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')""")
    private val titleTag = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val genericTitles = setOf(
        "instagram", "tiktok", "youtube", "connexion", "log in", "login", "se connecter", "reddit", "x", "facebook", "pinterest",
        "snapchat", "threads", "linkedin", "twitch", "bluesky", "telegram", "tumblr", "vimeo", "spotify", "soundcloud", "dailymotion",
    )

    private val linkTag = Regex("<link\\s[^>]*>", setOf(RegexOption.IGNORE_CASE))
    private val ldJson = Regex("<script[^>]*application/ld\\+json[^>]*>(.*?)</script>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

    /** Premier objet JSON-LD utile (Article, Product, Recipe, Place…) : titre, image, auteur. */
    private fun jsonLd(html: String): JSONObject? {
        for (block in ldJson.findAll(html)) {
            val txt = block.groupValues[1].trim()
            val root: Any = runCatching { org.json.JSONTokener(txt).nextValue() }.getOrNull() ?: continue
            val queue = ArrayDeque<Any>().apply { add(root) }
            var steps = 0
            while (queue.isNotEmpty() && steps++ < 40) {
                when (val n = queue.removeFirst()) {
                    is org.json.JSONArray -> for (i in 0 until n.length()) n.opt(i)?.let(queue::add)
                    is JSONObject -> {
                        if (n.has("headline") || n.has("image") || n.has("name")) return n
                        n.optJSONArray("@graph")?.let(queue::add)
                    }
                }
            }
        }
        return null
    }

    private fun jsonString(v: Any?): String? = when (v) {
        is String -> v.takeIf { it.isNotBlank() }
        is JSONObject -> jsonString(v.opt("url") ?: v.opt("contentUrl") ?: v.opt("name"))
        is org.json.JSONArray -> if (v.length() > 0) jsonString(v.opt(0)) else null
        else -> null
    }

    /** « /img/a.jpg » ou « //cdn/x.png » deviennent des adresses complètes d'après la page. */
    private fun absolute(src: String?, base: String?): String? {
        if (src.isNullOrBlank()) return null
        if (src.startsWith("data:")) return null
        val b = base?.toHttpUrlOrNull()
        return if (b == null) src.takeIf { it.startsWith("http") } else b.resolve(src)?.toString()
    }

    fun parseOpenGraph(html: String, baseUrl: String? = null, allowSiteIcon: Boolean = true): Metadata? {
        val props = HashMap<String, String>()
        for (tag in metaTag.findAll(html)) {
            val attrs = attr.findAll(tag.value).associate {
                it.groupValues[1].lowercase() to (it.groupValues[2].ifEmpty { it.groupValues[3] })
            }
            val key = (attrs["property"] ?: attrs["name"])?.lowercase() ?: continue
            val content = attrs["content"] ?: continue
            if (content.isNotBlank()) props.putIfAbsent(key, unescape(content).trim())
        }
        val links = HashMap<String, String>()
        for (tag in linkTag.findAll(html)) {
            val attrs = attr.findAll(tag.value).associate { it.groupValues[1].lowercase() to (it.groupValues[2].ifEmpty { it.groupValues[3] }) }
            val rel = attrs["rel"]?.lowercase() ?: continue
            val href = attrs["href"] ?: continue
            rel.split(' ').forEach { links.putIfAbsent(it, href) }
        }
        val ld = jsonLd(html)
        val rawTitle = props["og:title"] ?: props["twitter:title"] ?: jsonString(ld?.opt("headline")) ?: jsonString(ld?.opt("name"))
            ?: titleTag.find(html)?.groupValues?.get(1)?.let { unescape(it).trim() }
        val title = rawTitle?.takeUnless { isGeneric(it) }
        val description = (props["og:description"] ?: props["twitter:description"] ?: props["description"] ?: jsonString(ld?.opt("description")))
            ?.takeUnless { isGeneric(it) }
        val image = absolute(
            props["og:image"] ?: props["og:image:secure_url"] ?: props["og:image:url"] ?: props["twitter:image"]
                ?: props["twitter:image:src"] ?: links["image_src"] ?: jsonString(ld?.opt("image")) ?: jsonString(ld?.opt("thumbnailUrl"))
                // dernier recours : l'icône du site, mieux que rien pour reconnaître la page
                ?: if (allowSiteIcon) links["apple-touch-icon"] ?: links["apple-touch-icon-precomposed"] else null,
            baseUrl,
        )
        val site = props["og:site_name"] ?: props["application-name"] ?: props["apple-mobile-web-app-title"]
        val m = Metadata(
            title = title?.let { deriveTitle(it) },
            caption = description,
            author = (site ?: props["author"] ?: jsonString(ld?.opt("author")))?.takeUnless { isGeneric(it) },
            thumbnailUrl = image,
            place = placeFromHtml(html, props),
        )
        return m.takeUnless { it.isEmpty }
    }

    private fun normalize(t: String): String =
        java.text.Normalizer.normalize(t.lowercase(java.util.Locale.ROOT), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    private fun isGeneric(t: String): Boolean {
        val n = normalize(t).trim().trimEnd('.', '•', ' ')
        return n.isEmpty() || n in genericTitles ||
            n.startsWith("log in") || n.startsWith("connexion") || n.startsWith("login") ||
            n.startsWith("tiktok - make your day") || n.startsWith("tiktok make your day") ||
            n.startsWith("reddit - dive") || n.startsWith("log in or sign up") || n.startsWith("x. it's what") ||
            n.startsWith("x (formerly") || n.startsWith("facebook - log") || n.startsWith("snapchat") && n.length < 12 ||
            n.startsWith("sign in") || n.startsWith("just a moment") || n.startsWith("access denied") || n.startsWith("attention required")
    }

    /** Titre court d'après une légende : sans hashtags de fin, coupé proprement. */
    fun deriveTitle(raw: String, max: Int = 90): String {
        val noTags = raw.replace(Regex("#[\\p{L}\\p{N}_]+"), " ").replace(Regex("\\s+"), " ").trim()
        val base = noTags.ifEmpty { raw.trim() }
        if (base.length <= max) return base
        val cut = base.take(max)
        val at = cut.lastIndexOf(' ').takeIf { it > max / 2 } ?: max
        return cut.take(at).trimEnd(',', ';', ':', '-', ' ') + "…"
    }

    private val entities = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ")
    fun unescape(s: String): String =
        Regex("&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);").replace(s) { m ->
            val v = m.groupValues[1]
            when {
                v.startsWith("#x") -> v.drop(2).toIntOrNull(16)?.let { String(Character.toChars(it)) }
                v.startsWith("#") -> v.drop(1).toIntOrNull()?.let { String(Character.toChars(it)) }
                else -> entities[v]
            } ?: m.value
        }
}

class MetadataFetcher(private val client: OkHttpClient = defaultClient()) {

    suspend fun fetch(url: String, platform: Platform): FetchResult = withContext(Dispatchers.IO) {
        var offline = false
        val attempts = buildList<Pair<String, suspend () -> Metadata?>> {
            when (platform) {
                Platform.TikTok -> {
                    add("page TikTok" to { tiktokPage(url) })
                    add("oEmbed" to { oembed("https://www.tiktok.com/oembed", url) })
                }
                Platform.YouTube -> add("oEmbed" to { oembed("https://www.youtube.com/oembed", url, "json") })
                Platform.Reddit -> add("oEmbed Reddit" to { oembed("https://www.reddit.com/oembed", url) })
                Platform.X -> add("oEmbed X" to { oembed("https://publish.twitter.com/oembed", url) })
                Platform.Pinterest -> add("oEmbed Pinterest" to { oembed("https://www.pinterest.com/oembed.json", url) })
                Platform.Vimeo -> add("oEmbed Vimeo" to { oembed("https://vimeo.com/api/oembed.json", url) })
                Platform.Spotify -> add("oEmbed Spotify" to { oembed("https://open.spotify.com/oembed", url) })
                Platform.SoundCloud -> add("oEmbed SoundCloud" to { oembed("https://soundcloud.com/oembed", url, "json") })
                Platform.Dailymotion -> add("oEmbed Dailymotion" to { oembed("https://www.dailymotion.com/services/oembed", url, "json") })
                // Point d'accès oEmbed public d'Instagram : légende, auteur et vignette d'une publication ou d'un reel
                // public, sans connexion. Les comptes privés renvoient 404 : le lien est alors gardé tel quel.
                Platform.Instagram -> {
                    add("Instagram" to { instagramEmbed(url) })
                    add("oEmbed Instagram" to { oembed("https://www.instagram.com/api/v1/oembed/", url) })
                    add("oEmbed Instagram (i)" to { oembed("https://i.instagram.com/api/v1/oembed/", url) })
                }
                else -> Unit
            }
            add("Open Graph" to { openGraph(url, USER_AGENT, platform == Platform.Web) })
            // Beaucoup de sites (e-commerce, médias) bloquent les navigateurs automatisés mais servent leurs balises
            // aux robots d'aperçu de liens : on réessaie avec leur identité.
            add("Aperçu de lien" to { openGraph(url, LINK_PREVIEW_UA, platform == Platform.Web) })
        }
        var last = "aucune métadonnée"
        for ((source, run) in attempts) {
            try {
                run()?.let { found ->
                    // L'oEmbed donne le texte mais pas toujours l'image (Reddit, X) : on la demande à la page.
                    val md = if (found.thumbnailUrl == null && source.startsWith("oEmbed") && platform != Platform.Web) {
                        val og = runCatching { openGraph(url, LINK_PREVIEW_UA, false) }.getOrNull()
                        if (og?.thumbnailUrl != null) found.copy(thumbnailUrl = og.thumbnailUrl, place = found.place ?: og.place) else found
                    } else found
                    return@withContext FetchResult.Success(complete(md, platform, url), source)
                }
                last = "$source : page sans titre ni image"
            } catch (e: IOException) {
                last = "$source : ${e.javaClass.simpleName}"
                offline = true
            } catch (e: Exception) {
                last = "$source : ${e.javaClass.simpleName}"
            }
        }
        FetchResult.Failure(last, offline)
    }

    /** Ce qui demande un second téléchargement : les sous-titres (TikTok), la description (YouTube). */
    private fun complete(md: Metadata, platform: Platform, url: String): Metadata = runCatching {
        when {
            md.subtitleUrl != null -> {
                val spoken = get(md.subtitleUrl, "*/*", maxBytes = 300_000)?.let { Transcript.fromSubtitles(it) }.orEmpty()
                md.copy(transcript = Transcript.encode(Transcript.parse(md.transcript) + spoken))
            }
            platform == Platform.YouTube -> {
                val description = get(url, "text/html", maxBytes = 2_000_000, ua = DESKTOP_UA)?.let { MetadataParser.parseYouTubeDescription(it) }
                if (description == null) md else md.copy(caption = listOfNotNull(md.title, description).joinToString("\n"))
            }
            else -> md
        }
    }.getOrDefault(md)

    private fun instagramEmbed(url: String): Metadata? {
        val code = Regex("instagram\\.com/(?:[^/?#]+/)?(?:p|reel|reels|tv)/([A-Za-z0-9_-]+)").find(url)?.groupValues?.get(1) ?: return null
        // avec un nom de navigateur complet, Instagram sert une page vide de ces données
        val html = get("https://www.instagram.com/p/$code/embed/captioned/", "text/html", maxBytes = 900_000, ua = "Mozilla/5.0") ?: return null
        return MetadataParser.parseInstagramEmbed(html)
    }

    private fun oembed(endpoint: String, url: String, format: String? = null): Metadata? {
        val u = endpoint.toHttpUrl().newBuilder().apply {
            if (format != null) addQueryParameter("format", format)
            addQueryParameter("url", url)
        }.build()
        val body = get(u.toString(), "application/json") ?: return null
        return MetadataParser.parseOEmbed(body)
    }

    private fun tiktokPage(url: String): Metadata? {
        val html = get(url, "text/html,application/xhtml+xml", maxBytes = 1_500_000) ?: return null
        return MetadataParser.parseTikTokPage(html)
    }

    private fun openGraph(url: String, ua: String = USER_AGENT, siteIcon: Boolean = true): Metadata? {
        val html = get(url, "text/html,application/xhtml+xml", maxBytes = 600_000, ua = ua) ?: return null
        return MetadataParser.parseOpenGraph(html, url, siteIcon)
    }

    /** Renvoie le corps, ou null si la réponse n'est pas un succès (404, 403, login…). */
    private fun get(url: String, accept: String, maxBytes: Long = 200_000, ua: String = USER_AGENT): String? {
        val req = Request.Builder().url(url)
            .header("User-Agent", ua)
            .header("Accept", accept)
            .header("Accept-Language", if (Lang.fr) "fr-FR,fr;q=0.9,en;q=0.6" else "en-US,en;q=0.9,fr;q=0.5")
            .build()
        client.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return null
            val source = res.body?.source() ?: return null
            source.request(maxBytes)
            val size = minOf(source.buffer.size, maxBytes)
            val bytes = source.buffer.readByteArray(size)
            return decode(bytes, res.body?.contentType()?.charset())
        }
    }

    /** Charset de l'en-tête, sinon de la balise <meta charset> (pages en ISO-8859-1, Windows-1252…), sinon UTF-8. */
    private fun decode(bytes: ByteArray, header: java.nio.charset.Charset?): String {
        header?.let { return String(bytes, it) }
        val head = String(bytes, 0, minOf(bytes.size, 3000), Charsets.ISO_8859_1)
        val name = Regex("charset\\s*=\\s*[\"']?([A-Za-z0-9_\\-]+)", RegexOption.IGNORE_CASE).find(head)?.groupValues?.get(1)
        val cs = name?.let { runCatching { java.nio.charset.Charset.forName(it) }.getOrNull() } ?: Charsets.UTF_8
        return String(bytes, cs)
    }

    companion object {
        private const val DESKTOP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130 Safari/537.36"
        const val LINK_PREVIEW_UA = "facebookexternalhit/1.1 (+http://www.facebook.com/externalhit_uatext.php)"

        // Un UA de navigateur mobile : plusieurs sites ne servent les balises OG qu'à ceux-là.
        const val USER_AGENT = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(7, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }
}
