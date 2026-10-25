package app.nutkin.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlacesTest {

    @Test fun pin_marker() {
        assertEquals("Pastéis de Belém", PlaceExtractor.fromCaption("Le meilleur flan de Lisbonne \uD83D\uDCCD Pastéis de Belém #lisbon #foodtok")?.name)
        assertEquals("Santa Luzia", PlaceExtractor.fromCaption("\uD83D\uDCCDSanta Luzia\nAller là-bas au coucher du soleil")?.name)
    }

    @Test fun labelled_address() {
        assertEquals("14 rue Saint-Sauveur, 75002 Paris", PlaceExtractor.fromCaption("Un bar à tapas. Adresse : 14 rue Saint-Sauveur, 75002 Paris #paris")?.name)
        assertEquals("Café Lomi", PlaceExtractor.fromCaption("Lieu : Café Lomi.")?.name)
    }

    @Test fun nothing_to_find() {
        assertNull(PlaceExtractor.fromCaption("Tacos au poulet #recette #foodtok"))
        assertNull(PlaceExtractor.fromCaption("\uD83D\uDCCD"))
        assertNull(PlaceExtractor.fromCaption(null))
        assertNull(PlaceExtractor.fromCaption("Où ? partout !!!"))
    }

    @Test fun nominatim_response() {
        val json = """[{"place_id":1,"lat":"36.4622122","lon":"25.3757257","name":"Ía","display_name":"Ía, Δήμος Θήρας, Ελλάδα"}]"""
        val r = Geocoder.parse(json).single()
        assertEquals("Ía", r.name)
        assertEquals(36.4622122, r.lat, 1e-6)
        assertEquals(25.3757257, r.lon, 1e-6)
        assertTrue(Geocoder.parse("not json").isEmpty())
        assertTrue(Geocoder.parse("[]").isEmpty())
    }

    @Test fun tiktok_page_with_location_tag() {
        val html = """<html><script id="__UNIVERSAL_DATA_FOR_REHYDRATION__" type="application/json">{"__DEFAULT_SCOPE__":{"webapp.reflow.video.detail":{"statusCode":0,"itemInfo":{"itemStruct":{"desc":"10 best things to do in Lisbon #travel","author":{"nickname":"Kelsey"},"video":{"cover":"https://p19.tiktokcdn.com/c.jpeg"},"poi":{"id":"1","name":"Lisbon","address":"Lisbon District, Portugal"}}}}}}</script></html>"""
        val m = MetadataParser.parseTikTokPage(html)!!
        assertEquals("10 best things to do in Lisbon", m.title)
        assertEquals("Kelsey", m.author)
        assertEquals("https://p19.tiktokcdn.com/c.jpeg", m.thumbnailUrl)
        assertEquals("Lisbon", m.place?.name)
        assertEquals("Lisbon District, Portugal", m.place?.address)
    }

    @Test fun tiktok_page_without_location() {
        val html = """<script id="__UNIVERSAL_DATA_FOR_REHYDRATION__" type="application/json">{"__DEFAULT_SCOPE__":{"webapp.reflow.video.detail":{"itemInfo":{"itemStruct":{"desc":"Tacos","author":{"nickname":"Imane"},"video":{"cover":"https://x/c.jpeg"}}}}}}</script>"""
        val m = MetadataParser.parseTikTokPage(html)!!
        assertNull(m.place)
        assertNotNull(m.thumbnailUrl)
        assertNull(MetadataParser.parseTikTokPage("<html>rien</html>"))
        assertNull(MetadataParser.parseTikTokPage("""<script id="__UNIVERSAL_DATA_FOR_REHYDRATION__" type="application/json">{"__DEFAULT_SCOPE__":{}}</script>"""))
    }

    @Test fun open_graph_place_tags() {
        val html = """<head><meta property="og:title" content="Café Lomi"><meta property="place:location:latitude" content="48.8827"><meta property="place:location:longitude" content="2.3636"><meta property="og:locality" content="Paris"></head>"""
        val p = MetadataParser.parseOpenGraph(html)!!.place!!
        assertEquals("Paris", p.name)
        assertEquals(48.8827, p.lat!!, 1e-6)
        assertTrue(p.located)
    }
}
