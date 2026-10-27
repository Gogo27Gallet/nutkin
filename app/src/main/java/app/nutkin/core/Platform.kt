package app.nutkin.core

import java.net.URI

enum class Platform(val label: String) {
    TikTok("TikTok"),
    Instagram("Instagram"),
    YouTube("YouTube"),
    Reddit("Reddit"),
    X("X"),
    Facebook("Facebook"),
    Pinterest("Pinterest"),
    Snapchat("Snapchat"),
    Threads("Threads"),
    LinkedIn("LinkedIn"),
    Twitch("Twitch"),
    Vimeo("Vimeo"),
    Spotify("Spotify"),
    SoundCloud("SoundCloud"),
    Dailymotion("Dailymotion"),
    Bluesky("Bluesky"),
    Telegram("Telegram"),
    Tumblr("Tumblr"),
    Web("Web");

    /** Vidéo, publication, épingle… : le mot juste pour « Vidéo YouTube » / « Publication Reddit ». */
    val noun: String get() = when (this) {
        TikTok, YouTube, Vimeo, Dailymotion, Twitch, Snapchat -> tr("Vidéo", "video")
        Spotify, SoundCloud -> tr("Titre", "track")
        Pinterest -> tr("Épingle", "pin")
        Web -> tr("Lien", "link")
        else -> tr("Publication", "post")
    }

    /** « Vidéo YouTube » en français, « YouTube video » en anglais. */
    val kindLabel: String get() = if (this == Web) tr("Lien web", "Web link") else tr("$noun $label", "$label $noun")

    /** Libellé du bouton « Ouvrir dans … » du détail. */
    val openLabel: String get() = if (this == Web) tr("Ouvrir le lien", "Open the link") else tr("Ouvrir dans $label", "Open in $label")

    companion object {
        fun fromName(name: String?): Platform = entries.firstOrNull { it.name == name } ?: Web
    }
}

object PlatformDetector {
    private val tiktok = listOf("tiktok.com")
    private val instagram = listOf("instagram.com", "instagr.am")
    private val youtube = listOf("youtube.com", "youtu.be", "youtube-nocookie.com")
    private val byDomain: List<Pair<Platform, List<String>>> = listOf(
        Platform.Reddit to listOf("reddit.com", "redd.it"),
        Platform.X to listOf("x.com", "twitter.com", "t.co", "fxtwitter.com", "vxtwitter.com"),
        Platform.Facebook to listOf("facebook.com", "fb.watch", "fb.com", "fb.me"),
        Platform.Pinterest to listOf("pinterest.com", "pinterest.fr", "pinterest.co.uk", "pinterest.de", "pinterest.es", "pinterest.it", "pin.it"),
        Platform.Snapchat to listOf("snapchat.com"),
        Platform.Threads to listOf("threads.net", "threads.com"),
        Platform.LinkedIn to listOf("linkedin.com", "lnkd.in"),
        Platform.Twitch to listOf("twitch.tv"),
        Platform.Vimeo to listOf("vimeo.com"),
        Platform.Spotify to listOf("spotify.com", "spotify.link"),
        Platform.SoundCloud to listOf("soundcloud.com", "on.soundcloud.com"),
        Platform.Dailymotion to listOf("dailymotion.com", "dai.ly"),
        Platform.Bluesky to listOf("bsky.app"),
        Platform.Telegram to listOf("t.me", "telegram.me"),
        Platform.Tumblr to listOf("tumblr.com"),
    )

    fun hostOf(url: String): String? {
        val withScheme = if ("://" in url) url else "https://$url"
        return runCatching { URI(withScheme.trim()).host }.getOrNull()
            ?.lowercase()
            ?.removePrefix("www.")
    }

    fun detect(url: String): Platform {
        val host = hostOf(url) ?: return Platform.Web
        fun matches(domains: List<String>) = domains.any { host == it || host.endsWith(".$it") }
        return when {
            matches(tiktok) -> Platform.TikTok
            matches(instagram) -> Platform.Instagram
            matches(youtube) -> Platform.YouTube
            else -> byDomain.firstOrNull { (_, d) -> matches(d) }?.first ?: Platform.Web
        }
    }
}

object LinkExtractor {
    private val urlRegex = Regex("""https?://[^\s<>"]+""", RegexOption.IGNORE_CASE)
    private const val trailing = ".,;:!?)]}'\"»…"

    // Un domaine sans « https » : nike.com, www.nike.com/fr, vm.tiktok.com/ZM123
    private val bareRegex = Regex("""(?<![\p{L}\p{N}@./-])(?:[a-z0-9][a-z0-9-]*\.)+[a-z]{2,24}(?::\d+)?(?:[/?#][^\s<>"]*)?""", RegexOption.IGNORE_CASE)
    private val tldLike = Regex("""^[a-z]{2,24}$""")

    /**
     * Premier lien d'un texte partagé (TikTok envoie « légende https://vm.tiktok.com/… »).
     * Avec [lenient], un domaine nu comme « nike.com » est accepté et reçoit son « https:// ».
     */
    fun firstUrl(text: String?, lenient: Boolean = false): String? {
        val src = text ?: return null
        urlRegex.find(src)?.let { m -> m.value.trimEnd { it in trailing }.ifBlank { null }?.let { return it } }
        if (!lenient) return null
        for (m in bareRegex.findAll(src)) {
            val v = m.value.trimEnd { it in trailing }
            val host = v.substringBefore('/').substringBefore('?').substringBefore('#').substringBefore(':')
            val tld = host.substringAfterLast('.')
            if (!tldLike.matches(tld) || host.length < 4) continue
            return "https://$v"
        }
        return null
    }

    /** Le texte partagé autour du lien : souvent la légende. */
    fun textAround(text: String?, url: String?): String {
        if (text == null) return ""
        val rest = if (url == null) text else text.replace(url, " ")
        return rest.replace(Regex("\\s+"), " ").trim()
    }
}

object UrlNormalizer {
    private val noisy = setOf(
        "si", "feature", "pp", "fbclid", "igsh", "igshid", "_t", "_r", "is_from_webapp",
        "sender_device", "is_copy_url", "share_app_id", "share_link_id", "gclid",
        "share_id", "rdt", "ref_source", "ref_url", "mibextid", "ref_src", "ref_url", "s_id", "xmt", "slof",
    )
    // Paramètres de partage propres à un réseau (« s » et « t » sont de vrais paramètres ailleurs).
    private val perPlatformNoise = mapOf(Platform.X to setOf("s", "t"), Platform.Facebook to setOf("rdid", "share_url"), Platform.Spotify to setOf("si", "context"))

    /** Retire les paramètres de suivi pour repérer les doublons et garder un lien propre. */
    fun normalize(url: String, platform: Platform): String {
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return url.trim()
        val base = buildString {
            append(uri.scheme ?: "https").append("://").append(uri.rawAuthority ?: return url.trim())
            append(uri.rawPath ?: "")
        }.trimEnd('/')
        val query = uri.rawQuery
        if (query.isNullOrBlank()) return base
        if (platform == Platform.TikTok || platform == Platform.Instagram) return base
        val kept = query.split('&').filter { part ->
            val key = part.substringBefore('=').lowercase()
            key.isNotEmpty() && key !in noisy && key !in (perPlatformNoise[platform] ?: emptySet()) && !key.startsWith("utm_")
        }
        return if (kept.isEmpty()) base else "$base?${kept.joinToString("&")}"
    }
}
