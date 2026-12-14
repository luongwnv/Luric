package com.example.akplayer.online

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Hits the live services; run with -Dlive=true. */
class YouTubeLiveTest {
    private fun live() = assumeTrue(System.getProperty("live") == "true")

    private fun dump(label: String, sections: List<Section>) {
        println("== $label: ${sections.size} sections")
        for (s in sections.take(6)) {
            println("  [${s.title}] carousel=${s.carousel} items=${s.items.size}")
            for (i in s.items.take(3)) println(
                "     ${i.type} ${i.videoId ?: i.browseId} | ${i.title} | ${i.subtitle} | artist=${i.artist} album=${i.album} dur=${i.durationMs} thumb=${
                    i.thumbnail?.take(
                        50
                    )
                }"
            )
        }
    }

    @Test
    fun searchAll() {
        live();
        val r = YouTube.search("son tung mtp", null); dump(
            "search all",
            r
        ); assertTrue(r.isNotEmpty())
    }

    @Test
    fun searchSongs() {
        live();
        val r = YouTube.search("son tung mtp", YouTube.FILTER_SONGS); dump(
            "search songs",
            r
        ); assertTrue(r.flatMap { it.items }.any { it.videoId != null })
    }

    @Test
    fun searchAlbums() {
        live(); dump("search albums", YouTube.search("son tung mtp", YouTube.FILTER_ALBUMS))
    }

    @Test
    fun searchArtists() {
        live(); dump("search artists", YouTube.search("son tung mtp", YouTube.FILTER_ARTISTS))
    }

    @Test
    fun suggestions() {
        live();
        val r =
            YouTube.suggestions("son tu"); println("== suggestions $r"); assertTrue(r.isNotEmpty())
    }

    @Test
    fun home() {
        live(); dump("home", YouTube.home())
    }

    @Test
    fun moods() {
        live(); dump("moods", YouTube.moods())
    }

    @Test
    fun album() {
        live()
        val id = YouTube.search("son tung mtp", YouTube.FILTER_ALBUMS).flatMap { it.items }
            .first { it.type == OnlineItem.ALBUM }.browseId!!
        val p = YouTube.browse(
            id,
            null
        ); println("== album ${p.title} | ${p.subtitle} | ${p.thumbnail}"); dump(
            "album",
            p.sections
        )
        assertTrue(p.songs().isNotEmpty())
    }

    @Test
    fun artist() {
        live()
        val id = YouTube.search("son tung mtp", YouTube.FILTER_ARTISTS).flatMap { it.items }
            .first { it.type == OnlineItem.ARTIST }.browseId!!
        val p = YouTube.browse(
            id,
            null
        ); println("== artist ${p.title} | ${p.subtitle} | ${p.thumbnail}"); dump(
            "artist",
            p.sections
        )
    }

    @Test
    fun radio() {
        live();
        val r = YouTube.radio("kJQP7kiw5Fk", null); println("== radio ${r.size}"); r.take(4)
            .forEach { println("   ${it.videoId} ${it.title} | ${it.artist} | ${it.durationMs}") }; assertTrue(
            r.size > 5
        )
    }

    @Test
    fun lyrics() {
        live();
        val l = LyricsSource.find(
            "Despacito",
            "Luis Fonsi",
            229000
        ); println(
            "== lyrics synced=${l?.synced} lines=${l?.lines?.size} first=${
                l?.lines?.take(3)?.map { "${it.timeMs} ${it.text}" }
            }"
        ); assertTrue(l != null)
    }

    @Test
    fun lyricsForVideo() {
        live();
        val l = LyricsSource.find(
            "Muộn Rồi Mà Sao Còn",
            "Sơn Tùng M-TP",
            288000
        ); println("== mv lyrics synced=${l?.synced} lines=${l?.lines?.size}"); assertTrue(l != null)
    }

    @Test
    fun youtubeLyrics() {
        live()
        for (q in listOf("chờ chút tinh hà congb", "mộng yu amee", "và thế giới đã mất đi một người cô đơn marzuz", "đông phai mờ dáng ai datkaa", "despacito")) {
            val song = YouTube.search(q, YouTube.FILTER_SONGS).flatMap { it.items }.first { it.videoId != null }
            val yt = YouTube.lyrics(song.videoId!!)
            val lr = LyricsSource.find(song.title, song.subtitle, 0)
            val pick = LyricsSource.find(song.videoId, song.title, song.subtitle, 0, LyricsSource.AUTO)
            println("${song.title} | youtube=${yt?.synced}/${yt?.lines?.size} lrclib=${lr?.synced}/${lr?.lines?.size} picked synced=${pick?.synced} first=${pick?.lines?.take(3)?.map { "${it.timeMs}:${it.text}" }}")
        }
    }
}
