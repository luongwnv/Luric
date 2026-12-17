package com.example.akplayer.online

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Hits the live services; run with -Dlive=true. */
class ExtensionLyricsLiveTest {
    @Test
    fun extensionTracksGetYouTubeLyrics() {
        assumeTrue(System.getProperty("live") == "true")
        val songs = listOf(
            Triple("Anh Tệ", "DatKaa", 200_000L),
            Triple("Beauty And A Beat", "Justin Bieber, Nicki Minaj", 228_000L),
            Triple("Có Sao Cũng Đành", "DatKaa", 0L),
        )
        var found = 0
        for ((title, artist, duration) in songs) {
            val lyrics = LyricsSource.find("ext:tidal-web:$title", title, artist, duration, LyricsSource.YOUTUBE)
            println("$title -> synced=${lyrics?.synced} lines=${lyrics?.lines?.size}")
            if (lyrics != null) found++
        }
        assertTrue(found >= 2)
    }
}
