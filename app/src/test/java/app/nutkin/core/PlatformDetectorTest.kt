package app.nutkin.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlatformDetectorTest {

    @Test fun tiktok_hosts() {
        listOf(
            "https://www.tiktok.com/@scout2015/video/6718335390845095173",
            "https://vm.tiktok.com/ZMabc123/",
            "https://vt.tiktok.com/ZSabc123/",
            "https://m.tiktok.com/v/6718335390845095173.html",
            "tiktok.com/@user/video/1",
        ).forEach { assertEquals(it, Platform.TikTok, PlatformDetector.detect(it)) }
    }

    @Test fun instagram_hosts() {
        listOf(
            "https://www.instagram.com/reel/C-nQqrpIcSa/?igsh=abc",
            "https://instagram.com/p/CUbHfhpswxt/",
            "https://instagr.am/p/abc/",
        ).forEach { assertEquals(it, Platform.Instagram, PlatformDetector.detect(it)) }
    }

    @Test fun youtube_hosts() {
        listOf(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            "https://youtu.be/dQw4w9WgXcQ?si=xyz",
            "https://m.youtube.com/shorts/abc123",
            "https://music.youtube.com/watch?v=abc",
        ).forEach { assertEquals(it, Platform.YouTube, PlatformDetector.detect(it)) }
    }

    @Test fun everything_else_is_web() {
        listOf(
            "https://www.marmiton.org/recettes/recette_tarte.aspx",
            "https://example.com/tiktok.com",           // le domaine n'est que dans le chemin
            "https://nottiktok.com/video/1",             // faux ami
            "https://fakeyoutube.com/watch?v=1",
            "https://instagram.com.evil.example/p/1",    // sous-domaine piégé
            "pas un lien",
        ).forEach { assertEquals(it, Platform.Web, PlatformDetector.detect(it)) }
    }

    @Test fun host_is_lowercased_and_www_stripped() {
        assertEquals("tiktok.com", PlatformDetector.hostOf("HTTPS://WWW.TikTok.com/x"))
        assertNull(PlatformDetector.hostOf("http://"))
    }

    @Test fun open_labels() {
        assertEquals("Ouvrir dans TikTok", Platform.TikTok.openLabel)
        assertEquals("Ouvrir dans Instagram", Platform.Instagram.openLabel)
        assertEquals("Ouvrir le lien", Platform.Web.openLabel)
    }
}

class LinkExtractorTest {

    @Test fun tiktok_share_text_has_caption_before_url() {
        val text = "Poulet rôti au citron #recette #cuisine https://vm.tiktok.com/ZMabc123/"
        assertEquals("https://vm.tiktok.com/ZMabc123/", LinkExtractor.firstUrl(text))
        assertEquals("Poulet rôti au citron #recette #cuisine", LinkExtractor.textAround(text, LinkExtractor.firstUrl(text)))
    }

    @Test fun youtube_share_text() {
        assertEquals("https://youtu.be/dQw4w9WgXcQ?si=abc", LinkExtractor.firstUrl("https://youtu.be/dQw4w9WgXcQ?si=abc"))
    }

    @Test fun trailing_punctuation_is_dropped() {
        assertEquals("https://example.com/a", LinkExtractor.firstUrl("Regarde (https://example.com/a)."))
    }

    @Test fun no_url() {
        assertNull(LinkExtractor.firstUrl("juste du texte"))
        assertNull(LinkExtractor.firstUrl(null))
    }
}

class UrlNormalizerTest {

    @Test fun instagram_and_tiktok_drop_the_whole_query() {
        assertEquals(
            "https://www.instagram.com/reel/C-nQqrpIcSa",
            UrlNormalizer.normalize("https://www.instagram.com/reel/C-nQqrpIcSa/?igsh=abc123", Platform.Instagram),
        )
        assertEquals(
            "https://www.tiktok.com/@scout2015/video/6718335390845095173",
            UrlNormalizer.normalize("https://www.tiktok.com/@scout2015/video/6718335390845095173?_t=8abc&_r=1", Platform.TikTok),
        )
    }

    @Test fun youtube_keeps_the_video_id_but_drops_tracking() {
        assertEquals(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            UrlNormalizer.normalize("https://www.youtube.com/watch?v=dQw4w9WgXcQ&si=xyz&feature=share", Platform.YouTube),
        )
        assertEquals("https://youtu.be/dQw4w9WgXcQ", UrlNormalizer.normalize("https://youtu.be/dQw4w9WgXcQ?si=xyz", Platform.YouTube))
    }

    @Test fun web_drops_utm() {
        assertEquals(
            "https://example.com/a?id=3",
            UrlNormalizer.normalize("https://example.com/a?utm_source=x&id=3&fbclid=zz", Platform.Web),
        )
    }

    @Test fun other_social_networks_are_detected() {
        val cases = mapOf(
            "https://www.reddit.com/r/pics/comments/abc/x/" to Platform.Reddit, "https://redd.it/abc" to Platform.Reddit,
            "https://x.com/jack/status/20" to Platform.X, "https://twitter.com/jack/status/20" to Platform.X,
            "https://www.facebook.com/reel/123" to Platform.Facebook, "https://fb.watch/abc/" to Platform.Facebook,
            "https://fr.pinterest.com/pin/123/" to Platform.Pinterest, "https://pin.it/abc" to Platform.Pinterest,
            "https://www.threads.net/@zuck/post/abc" to Platform.Threads, "https://www.linkedin.com/posts/x" to Platform.LinkedIn,
            "https://www.twitch.tv/twitch" to Platform.Twitch, "https://vimeo.com/76979871" to Platform.Vimeo,
            "https://open.spotify.com/track/abc" to Platform.Spotify, "https://soundcloud.com/a/b" to Platform.SoundCloud,
            "https://www.dailymotion.com/video/x8" to Platform.Dailymotion, "https://bsky.app/profile/a" to Platform.Bluesky,
            "https://t.me/durov" to Platform.Telegram, "https://blog.tumblr.com/post/1" to Platform.Tumblr,
            "https://notreddit.com/x" to Platform.Web, "https://nike.com" to Platform.Web,
        )
        cases.forEach { (url, p) -> assertEquals(url, p, PlatformDetector.detect(url)) }
    }

    @Test fun embed_html_gives_the_post_text() {
        assertEquals("just setting up my twttr", MetadataParser.parseOEmbed("""{"author_name":"jack","html":"<blockquote><p lang=\"en\">just setting up my twttr</p>&mdash; jack</blockquote>"}""")?.title)
        assertEquals("Price has been adjusted", MetadataParser.parseOEmbed("""{"author_name":"u","html":"<blockquote><a href=\"x\">Price has been adjusted</a><br> by <a>u/u</a></blockquote>"}""")?.title)
    }
}
