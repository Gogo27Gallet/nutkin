package app.nutkin.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ImportParserTest {

    private fun zip(vararg files: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> files.forEach { (n, t) -> z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } }
        return out.toByteArray()
    }

    private val tiktokJson = """
        {"Activity":{
          "Favorite Videos":{"FavoriteVideoList":[
            {"Date":"2024-05-01 10:00:00","Link":"https://www.tiktokv.com/share/video/7364000000000000001/"},
            {"Date":"2024-05-02 10:00:00","Link":"https://www.tiktokv.com/share/video/7364000000000000002/"}]},
          "Favorite Sounds":{"FavoriteSoundList":[{"Date":"2024-01-01 10:00:00","Link":"https://www.tiktok.com/music/x-123456789"}]},
          "Like List":{"ItemFavoriteList":[{"Date":"2024-01-01","Link":"https://www.tiktokv.com/share/video/7364000000000000099/"}]},
          "Video Browsing History":{"VideoList":[{"Date":"2024-01-01","Link":"https://www.tiktokv.com/share/video/7364000000000000098/"}]}
        }}
    """.trimIndent()

    @Test fun tiktokJsonKeepsOnlyFavoriteVideos() {
        val items = ImportParser.parse("user_data_tiktok.json", ByteArrayInputStream(tiktokJson.toByteArray()))
        assertEquals(listOf("https://www.tiktok.com/@/video/7364000000000000001", "https://www.tiktok.com/@/video/7364000000000000002"), items.map { it.url })
        assertTrue(items.all { it.platform == Platform.TikTok && it.savedAt != null })
    }

    @Test fun tiktokTxtExport() {
        val txt = "Date: 2024-05-01 10:00:00\nLink: https://www.tiktokv.com/share/video/7364000000000000003/\n\nDate: 2024-05-02 10:00:00\nLink: https://www.tiktokv.com/share/video/7364000000000000004/\n"
        val z = zip("TikTok/Activity/Favorite Videos.txt" to txt, "TikTok/Activity/Like List.txt" to "Link: https://www.tiktokv.com/share/video/7364000000000000005/", "TikTok/Activity/Browsing History.txt" to "Link: https://www.tiktokv.com/share/video/7364000000000000006/")
        val items = ImportParser.parse("tiktok.zip", ByteArrayInputStream(z))
        assertEquals(2, items.size)
        assertTrue(items.none { it.url.endsWith("5") || it.url.endsWith("6") })
    }

    @Test fun instagramSavedPosts() {
        val saved = """{"saved_saved_media":[{"title":"chef","string_map_data":{"Saved on":{"href":"https:\/\/www.instagram.com\/p\/C1abcDEF\/","timestamp":1700000000}}},
            {"title":"travel","string_map_data":{"Saved on":{"href":"https://www.instagram.com/reel/C2xyz_12/?igsh=abc","timestamp":1700000100}}}]}"""
        val liked = """{"likes_media_likes":[{"string_list_data":[{"href":"https://www.instagram.com/p/LIKED123/"}]}]}"""
        val z = zip("your_instagram_activity/saved/saved_posts.json" to saved, "your_instagram_activity/likes/liked_posts.json" to liked)
        val items = ImportParser.parse("instagram-export.zip", ByteArrayInputStream(z))
        assertEquals(listOf("https://www.instagram.com/p/C1abcDEF", "https://www.instagram.com/reel/C2xyz_12"), items.map { it.url })
    }

    @Test fun youtubeTakeoutPlaylistsNotHistory() {
        val later = "Video ID,Playlist Video Creation Timestamp\ndQw4w9WgXcQ,2023-01-01T10:00:00+00:00\nabcdefghijk,2023-01-02T10:00:00+00:00\n"
        val history = """<a href="https://www.youtube.com/watch?v=zzzzzzzzzzz">x</a>"""
        val z = zip(
            "Takeout/YouTube and YouTube Music/playlists/Watch later-videos.csv" to later,
            "Takeout/YouTube and YouTube Music/history/watch-history.html" to history,
            "Takeout/YouTube and YouTube Music/playlists/Liked videos-videos.csv" to "Video ID\nlikedvideo1\n",
        )
        val items = ImportParser.parse("takeout.zip", ByteArrayInputStream(z))
        assertEquals(listOf("https://www.youtube.com/watch?v=dQw4w9WgXcQ", "https://www.youtube.com/watch?v=abcdefghijk"), items.map { it.url })
    }

    @Test fun pinterestAndNestedZipAndDedup() {
        val html = """<a href="https://fr.pinterest.com/pin/123456789012/">pin</a> <a href="https://www.pinterest.com/pin/123456789012">again</a> https://pin.it/abcDEF1"""
        val inner = zip("pins.html" to html)
        val outer = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z -> z.putNextEntry(ZipEntry("pinterest.zip")); z.write(inner); z.closeEntry() } }.toByteArray()
        val items = ImportParser.parse("export.zip", ByteArrayInputStream(outer))
        assertEquals(listOf("https://www.pinterest.com/pin/123456789012", "https://pin.it/abcDEF1"), items.map { it.url })
    }

    @Test fun plainTextListOfLinks() {
        val txt = "https://vm.tiktok.com/ZMabc123/\nhttps://youtu.be/dQw4w9WgXcQ?si=xx\nhttps://www.youtube.com/shorts/abcdefghijk\nhttps://nike.com"
        val items = ImportParser.parse("links.txt", ByteArrayInputStream(txt.toByteArray()))
        assertEquals(3, items.size)
    }

    @Test fun tiktokFullArchiveFavouriteSpelling() {
        val j = """{"Your Activity":{"Watch History":{"VideoList":[{"Date":"2024-01-01","Link":"https://www.tiktokv.com/share/video/7364000000000000201/"}]}},
          "Likes and Favourites":{"Like List":{"ItemFavoriteList":[{"date":"2024-01-01","link":"https://www.tiktokv.com/share/video/7364000000000000202/"}]},
            "Favourite Videos":{"FavoriteVideoList":[{"Date":"2024-02-01 10:00:00","Link":"https://www.tiktokv.com/share/video/7364000000000000203/"}]},
            "Favorite Sounds":{"FavoriteSoundList":[{"Date":"2024-01-01","Link":"https://www.tiktokv.com/share/video/7364000000000000204/"}]}},
          "Direct Message":{"Chat":[{"Link":"https://www.tiktokv.com/share/video/7364000000000000205/"}]}}"""
        val items = ImportParser.parse("user_data_tiktok.json", ByteArrayInputStream(j.toByteArray()))
        assertEquals(listOf("https://www.tiktok.com/@/video/7364000000000000203"), items.map { it.url })
    }
}
