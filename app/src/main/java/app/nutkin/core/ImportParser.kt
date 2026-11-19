package app.nutkin.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * Lit les fichiers d'export officiels (« Télécharger mes données ») de TikTok, Instagram, YouTube (Takeout) et
 * Pinterest, et en sort les vidéos et publications ENREGISTRÉES (pas l'historique, pas les j'aime).
 *
 * Tout passe : le .zip tel quel, ou un fichier sorti du zip (JSON, CSV, HTML, TXT). Les formats changent souvent :
 * on cherche donc les liens au bon endroit quand on reconnaît le fichier, sinon les liens de publication partout,
 * sauf dans les fichiers d'historique.
 */
object ImportParser {

    data class Item(val url: String, val platform: Platform, val savedAt: Long? = null)

    private const val MAX_ENTRY_BYTES = 40L * 1024 * 1024

    private val tiktokVideo = Regex("""https?://(?:[a-z]+\.)?(?:tiktok\.com|tiktokv\.com)/(?:@[^/\s"'<>]*/video/|share/video/|v/|video/)(\d{8,25})""", RegexOption.IGNORE_CASE)
    private val tiktokShort = Regex("""https?://(?:vm|vt)\.tiktok\.com/[A-Za-z0-9]+""", RegexOption.IGNORE_CASE)
    private val instaPost = Regex("""https?://(?:www\.)?instagram\.com/(?:[A-Za-z0-9._]+/)?(p|reel|reels|tv)/([A-Za-z0-9_-]{5,})""", RegexOption.IGNORE_CASE)
    private val youtubeVideo = Regex("""https?://(?:www\.|m\.)?(?:youtube\.com/(?:watch\?(?:[^\s"'<>]*&)?v=|shorts/)|youtu\.be/)([A-Za-z0-9_-]{11})""", RegexOption.IGNORE_CASE)
    private val pinterestPin = Regex("""https?://(?:[a-z]{2,3}\.)?(?:www\.)?pinterest\.[a-z.]{2,6}/pin/([0-9A-Za-z_-]{6,})""", RegexOption.IGNORE_CASE)
    private val pinShort = Regex("""https?://pin\.it/[A-Za-z0-9]+""", RegexOption.IGNORE_CASE)
    private val youtubeId = Regex("""^[A-Za-z0-9_-]{11}$""")

    /** Fichiers à ne jamais lire : historique de visionnage, recherches, messages, j'aime… */
    private val skipPath = Regex(
        """history|historique|watch[-_ ]?history|search|recherche|browsing|messages?/|inbox|direct|comments?|likes?\b|liked|like[-_ ]?list|j'aime|login|\bads\b|ads_|advertis|following|followers|subscriptions|abonnements|chat|viewed|watched|(^|/)videos/|(^|/)channels?/""",
        RegexOption.IGNORE_CASE,
    )

    /** Lit un fichier choisi ou partagé : un zip (exploré en entier, y compris des zips imbriqués) ou un fichier seul. */
    fun parse(name: String, input: InputStream): List<Item> {
        val buffered = input.buffered()
        buffered.mark(4)
        val head = ByteArray(4)
        val n = buffered.read(head)
        buffered.reset()
        val isZip = n >= 4 && head[0] == 0x50.toByte() && head[1] == 0x4B.toByte() && head[2] == 3.toByte() && head[3] == 4.toByte()
        if (isZip || name.endsWith(".zip", true)) return parseZip(buffered, depth = 0)
        return if (skipped(name)) emptyList() else parseText(name, readCapped(buffered))
    }

    private fun parseZip(input: InputStream, depth: Int): List<Item> {
        val out = mutableListOf<Item>()
        val zip = ZipInputStream(input)
        while (true) {
            val e = runCatching { zip.nextEntry }.getOrNull() ?: break
            if (e.isDirectory) continue
            val path = e.name
            if (path.endsWith(".zip", true) && depth < 2) { out += parseZip(NonClosing(zip), depth + 1); continue }
            if (!readable(path)) continue
            if (skipped(path)) continue
            out += parseText(path, readCapped(zip))
        }
        return dedup(out)
    }

    /** Historique, j'aime, messages… : jamais lus, sauf un fichier dont le nom dit « favoris » ou « enregistré ». */
    fun skipped(path: String): Boolean {
        val p = "/" + path.replace('\\', '/')
        return skipPath.containsMatchIn(p) && !looksSaved(p)
    }

    private fun readable(path: String): Boolean {
        val ext = path.substringAfterLast('.', "").lowercase()
        return ext in setOf("json", "csv", "html", "htm", "txt", "js", "")
    }

    private fun looksSaved(path: String) = Regex("""favou?rite|saved|enregistr|watch[ _-]?later|playlist|pins?\b|boards?""", RegexOption.IGNORE_CASE)
        .containsMatchIn(path.substringAfterLast('/'))

    private fun readCapped(input: InputStream): String {
        val buf = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val r = input.read(chunk)
            if (r < 0) break
            total += r
            if (total > MAX_ENTRY_BYTES) break
            buf.write(chunk, 0, r)
        }
        return buf.toString(Charsets.UTF_8.name())
    }

    /** Un fichier (sorti d'un zip ou choisi seul). */
    fun parseText(path: String, text: String): List<Item> {
        val name = path.substringAfterLast('/')
        val trimmed = text.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        val out = mutableListOf<Item>()
        // TikTok (JSON) : la liste des favoris seulement (le même fichier contient l'historique et les j'aime)
        if (trimmed.startsWith("{") && Regex("favou?rite ?video", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
            runCatching { JSONObject(trimmed) }.getOrNull()?.let { root ->
                walk(root, inFavorites = false) { link, date -> item(link, date)?.let { out += it } }
                if (out.isNotEmpty()) return dedup(out)
            }
        }
        // TikTok (TXT) : « Date: … / Link: … »
        if (name.endsWith(".txt", true) && text.contains("Link:", true)) {
            var date: Long? = null
            text.lineSequence().forEach { line ->
                val l = line.trim()
                if (l.startsWith("Date:", true)) date = parseDate(l.substringAfter(':').trim())
                if (l.startsWith("Link:", true) || l.startsWith("Video Link:", true)) item(l.substringAfter(':').trim(), date)?.let { out += it }
            }
            if (out.isNotEmpty()) return dedup(out)
        }
        // YouTube Takeout : une playlist par CSV (« À regarder plus tard », tes playlists) ; une colonne d'identifiants
        if (name.endsWith(".csv", true)) {
            val rows = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
            val header = rows.indexOfFirst { it.contains("video id", true) || it.contains("id de la vid", true) || it.contains("id vid", true) }
            if (header >= 0) {
                for (row in rows.drop(header + 1)) {
                    val id = row.split(',').firstOrNull()?.trim()?.trim('"') ?: continue
                    if (youtubeId.matches(id)) out += Item("https://www.youtube.com/watch?v=$id", Platform.YouTube, parseDate(row.split(',').getOrNull(1)?.trim()?.trim('"')))
                }
                if (out.isNotEmpty()) return dedup(out)
            }
        }
        // Instagram (JSON) : saved_posts.json → saved_saved_media[].string_map_data["Saved on"].href
        // et partout ailleurs : les liens de publication, de vidéo et d'épingle
        val unescaped = text.replace("\\/", "/").replace("&amp;", "&")
        for (m in tiktokVideo.findAll(unescaped)) item(m.value, null)?.let { out += it }
        for (m in tiktokShort.findAll(unescaped)) out += Item(m.value, Platform.TikTok)
        for (m in instaPost.findAll(unescaped)) item(m.value, null)?.let { out += it }
        for (m in youtubeVideo.findAll(unescaped)) item(m.value, null)?.let { out += it }
        for (m in pinterestPin.findAll(unescaped)) item(m.value, null)?.let { out += it }
        for (m in pinShort.findAll(unescaped)) out += Item(m.value, Platform.Pinterest)
        return dedup(out)
    }

    private val hardSkip = Regex("history|browsing|sound|hashtag|effect|comment|search|share|message|collection", RegexOption.IGNORE_CASE)
    private val favWord = Regex("favou?rite", RegexOption.IGNORE_CASE)

    /** Parcourt le JSON TikTok ; [onLink] reçoit les liens rangés sous une clé « Favorite… » (vidéos, pas sons ni hashtags). */
    private fun walk(node: Any?, inFavorites: Boolean, onLink: (String, Long?) -> Unit) {
        when (node) {
            is JSONObject -> {
                if (inFavorites) {
                    val link = node.optString("Link").ifBlank { node.optString("link") }.ifBlank { node.optString("VideoLink") }
                    if (link.isNotBlank()) { onLink(link, parseDate(node.optString("Date").ifBlank { node.optString("date") })); return }
                }
                for (k in node.keys()) {
                    // « Like List » contient… « ItemFavoriteList » : ces branches-là sont ignorées entièrement ;
                    // le groupe « Likes and Favourites » (archive complète) est parcouru, sans être pris pour la liste
                    val fav = favWord.containsMatchIn(k)
                    if (hardSkip.containsMatchIn(k) || (k.contains("like", true) && !fav)) continue
                    walk(node.opt(k), inFavorites || (fav && k.contains("video", true)), onLink)
                }
            }
            is JSONArray -> for (i in 0 until node.length()) walk(node.opt(i), inFavorites, onLink)
            is String -> if (inFavorites && node.startsWith("http")) onLink(node, null)
        }
    }

    /** Lien canonique (même vidéo = même lien, pour les doublons) ; null si ce n'est pas une publication. */
    fun item(raw: String, date: Long?): Item? {
        val s = raw.trim().trimEnd('.', ',', ';', ')', ']', '"', '\'')
        tiktokVideo.find(s)?.let { return Item("https://www.tiktok.com/@/video/${it.groupValues[1]}", Platform.TikTok, date) }
        if (tiktokShort.matches(s)) return Item(s, Platform.TikTok, date)
        instaPost.find(s)?.let { val kind = if (it.groupValues[1].startsWith("reel")) "reel" else it.groupValues[1].lowercase(); return Item("https://www.instagram.com/$kind/${it.groupValues[2]}", Platform.Instagram, date) }
        youtubeVideo.find(s)?.let { return Item("https://www.youtube.com/watch?v=${it.groupValues[1]}", Platform.YouTube, date) }
        pinterestPin.find(s)?.let { return Item("https://www.pinterest.com/pin/${it.groupValues[1]}", Platform.Pinterest, date) }
        if (pinShort.matches(s)) return Item(s, Platform.Pinterest, date)
        return null
    }

    fun dedup(items: List<Item>): List<Item> {
        val seen = LinkedHashMap<String, Item>()
        for (i in items) {
            val prev = seen[i.url]
            if (prev == null || (prev.savedAt == null && i.savedAt != null)) seen[i.url] = i
        }
        return seen.values.toList()
    }

    private val dateFormats = listOf("yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd")

    private fun parseDate(s: String?): Long? {
        if (s.isNullOrBlank()) return null
        s.toLongOrNull()?.let { return if (it < 100_000_000_000L) it * 1000 else it }
        for (f in dateFormats) {
            runCatching {
                val fmt = java.text.SimpleDateFormat(f, java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
                return fmt.parse(s.take(19).replace('T', if (f.contains("'T'")) 'T' else ' '))?.time
            }
        }
        return null
    }

    private class NonClosing(private val inner: InputStream) : InputStream() {
        override fun read() = inner.read()
        override fun read(b: ByteArray, off: Int, len: Int) = inner.read(b, off, len)
        override fun close() {}
    }
}
