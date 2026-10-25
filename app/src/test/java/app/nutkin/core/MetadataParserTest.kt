package app.nutkin.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class MetadataParserTest {

    @Test fun tiktok_oembed() {
        val json = """{"version":"1.0","type":"video","title":"Poulet rôti au citron #recette #cuisine","author_name":"Chef Léa","thumbnail_url":"https://p16.tiktokcdn.com/a.jpeg"}"""
        val m = MetadataParser.parseOEmbed(json)!!
        assertEquals("Poulet rôti au citron", m.title)
        assertEquals("Poulet rôti au citron #recette #cuisine", m.caption)
        assertEquals("Chef Léa", m.author)
        assertEquals("https://p16.tiktokcdn.com/a.jpeg", m.thumbnailUrl)
    }

    @Test fun oembed_garbage_is_null() {
        assertNull(MetadataParser.parseOEmbed("<html>Not json</html>"))
        assertNull(MetadataParser.parseOEmbed("{}"))
    }

    @Test fun open_graph_with_entities_and_both_quote_styles() {
        val html = """
            <html><head><title>Ignored</title>
            <meta property="og:title" content="Tarte &amp; crème &#233;paisse">
            <meta property='og:description' content='Pour 6 personnes'>
            <meta content="https://img.example.com/t.jpg" property="og:image">
            </head></html>
        """.trimIndent()
        val m = MetadataParser.parseOpenGraph(html)!!
        assertEquals("Tarte & crème épaisse", m.title)
        assertEquals("Pour 6 personnes", m.caption)
        assertEquals("https://img.example.com/t.jpg", m.thumbnailUrl)
    }

    @Test fun open_graph_falls_back_to_title_tag() {
        val m = MetadataParser.parseOpenGraph("<html><head><title>Itinéraire au Portugal</title></head></html>")!!
        assertEquals("Itinéraire au Portugal", m.title)
    }

    @Test fun instagram_login_wall_is_not_metadata() {
        assertNull(MetadataParser.parseOpenGraph("<html><head><title>Instagram</title></head></html>"))
        assertNull(MetadataParser.parseOpenGraph("<html><head><title>Connexion • Instagram</title><meta property=\"og:title\" content=\"Instagram\"></head></html>"))
        assertNull(MetadataParser.parseOpenGraph("<html><body>rien</body></html>"))
    }

    @Test fun tiktok_generic_page_title_is_not_metadata() {
        assertNull(MetadataParser.parseOpenGraph("<html><head><title>TikTok - Make Your Day</title></head></html>"))
    }

    @Test fun derive_title_cuts_cleanly() {
        val long = "Un très long titre qui continue encore et encore sans jamais vraiment s'arrêter pour personne ici"
        val t = MetadataParser.deriveTitle(long, 40)
        assert(t.length <= 41) { t }
        assert(t.endsWith("…"))
        assertNotNull(MetadataParser.deriveTitle("#seulement #hashtags"))
    }

    @Test fun unescape() {
        assertEquals("a & b < c \" d ' é", MetadataParser.unescape("a &amp; b &lt; c &quot; d &#39; &#xE9;"))
    }

    @Test fun instagram_public_oembed_gives_caption_author_and_thumbnail() {
        val json = """{"version":"1.0","title":"Brunch à Lisbonne #brunch","author_name":"foodie","thumbnail_url":"https://scontent.cdninstagram.com/x.jpg","type":"rich"}"""
        val m = MetadataParser.parseOEmbed(json)!!
        assertEquals("foodie", m.author)
        assertEquals("Brunch à Lisbonne #brunch", m.caption)
        assertNotNull(m.thumbnailUrl)
    }

    @Test fun website_preview_uses_json_ld_relative_images_and_site_icon_fallback() {
        val html = """<html><head><title>Shop</title>
            <meta property="og:site_name" content="Maison Test">
            <link rel="apple-touch-icon" href="/icon-180.png">
            <script type="application/ld+json">{"@context":"https://schema.org","@graph":[{"@type":"Product","name":"Veste en lin","image":["/img/veste.jpg"],"description":"Une veste légère"}]}</script>
            </head></html>"""
        val m = MetadataParser.parseOpenGraph(html, "https://maison.test/p/veste")!!
        assertEquals("Maison Test", m.author)
        assertEquals("https://maison.test/img/veste.jpg", m.thumbnailUrl)
        assertEquals("Une veste légère", m.caption)
        val icon = MetadataParser.parseOpenGraph("<html><head><title>Shop</title><link rel=\"apple-touch-icon\" href=\"//cdn.test/i.png\"></head></html>", "https://maison.test/")!!
        assertEquals("https://cdn.test/i.png", icon.thumbnailUrl)
        val noIcon = MetadataParser.parseOpenGraph("<html><head><title>Shop</title><link rel=\"apple-touch-icon\" href=\"/i.png\"></head></html>", "https://maison.test/", allowSiteIcon = false)!!
        assertNull(noIcon.thumbnailUrl)
    }
}
