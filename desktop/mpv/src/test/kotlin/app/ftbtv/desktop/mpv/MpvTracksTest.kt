package app.ftbtv.desktop.mpv

import app.ftbtv.core.player.ExternalSubtitle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MpvTracksTest {
    /** Shape of a real mpv 0.42 track-list (trimmed), incl. cover art and an external subtitle. */
    private val json = """
      [{"id":1,"type":"video","src-id":0,"image":false,"albumart":false,"default":true,"forced":false,"external":false,
        "selected":true,"codec":"hevc","demux-w":3840,"demux-h":2160,"ff-index":0},
       {"id":2,"type":"video","image":true,"albumart":true,"codec":"mjpeg","demux-h":500},
       {"id":1,"type":"audio","lang":"eng","title":"TrueHD Atmos 7.1","codec":"truehd","demux-channel-count":8,"selected":true,"default":true},
       {"id":2,"type":"audio","lang":"tur","codec":"aac","demux-channel-count":2},
       {"id":3,"type":"audio","codec":"dts","codec-profile":"DTS-HD MA","audio-channels":6},
       {"id":1,"type":"sub","lang":"eng","codec":"hdmv_pgs_subtitle","forced":true},
       {"id":2,"type":"sub","lang":"fre","title":"French","codec":"ass"},
       {"id":3,"type":"sub","lang":"en","codec":"subrip","external":true,"external-filename":"https://x/sub/1","selected":true},
       {"bogus":true}, 42]
    """

    @Test fun `parses the fields used`() {
        val t = MpvTracks.parse(json)
        assertEquals(8, t.size)
        val truehd = t.first { it.type == "audio" && it.id == 1L }
        assertEquals("truehd", truehd.codec)
        assertEquals(8, truehd.channels)
        assertTrue(truehd.selected)
        assertEquals(6, t.first { it.codec == "dts" }.channels)
        assertTrue(t.first { it.codec == "mjpeg" }.image)
        assertEquals("https://x/sub/1", t.last().externalFilename)
    }

    @Test fun `garbage gives no tracks`() {
        assertEquals(emptyList<MpvTrack>(), MpvTracks.parse(null))
        assertEquals(emptyList<MpvTrack>(), MpvTracks.parse("not json"))
        assertEquals(emptyList<MpvTrack>(), MpvTracks.parse("{}"))
    }

    @Test fun `maps to track lists with Android-style labels`() {
        val ext = ExternalSubtitle("os9", "https://x/sub/1", "application/x-subrip", "en", "English · hash match")
        val lists = MpvTracks.toTrackLists(MpvTracks.parse(json), listOf(ext))
        assertEquals(listOf("v:1"), lists.video.map { it.id }) // cover art dropped
        assertEquals("2160p · HEVC", lists.video.single().label)

        assertEquals(listOf("a:1", "a:2", "a:3"), lists.audio.map { it.id })
        assertEquals("English · TrueHD · 7.1", lists.audio[0].label)
        assertEquals("en", lists.audio[0].language)
        assertEquals("tr", lists.audio[1].language)
        assertEquals("Unknown · DTS-HD · 5.1", lists.audio[2].label)

        val pgs = lists.subtitles[0]
        assertEquals("English · PGS · Forced", pgs.label)
        assertEquals("fr", lists.subtitles[1].language)
        assertEquals("ASS", lists.subtitles[1].codec)
        val external = lists.subtitles[2]
        assertEquals("os9", external.externalId)
        assertEquals("English · hash match", external.label)
        assertTrue(external.selected)
        assertTrue(!lists.subtitlesOff)
    }

    @Test fun `codec names`() {
        fun mime(codec: String, profile: String? = null, type: String = "audio") = MpvTracks.mimeOf(MpvTrack(1, type, codec = codec, codecProfile = profile))
        assertEquals("audio/eac3-joc", mime("eac3", "Dolby Digital Plus + Dolby Atmos"))
        assertEquals("audio/vnd.dts.uhd;profile=p2", mime("dts", "DTS-HD MA + DTS:X"))
        assertEquals("audio/vnd.dts", mime("dts", "DTS"))
        assertEquals("audio/raw", mime("pcm_s24le"))
        assertEquals("application/x-subrip", mime("subrip", type = "sub"))
        assertEquals("text/x-ssa", mime("ass", type = "sub"))
        assertEquals("video/x-vnd.on2.vp9", mime("vp9", type = "video"))
        assertNull(MpvTracks.mimeOf(MpvTrack(1, "audio")))
    }

    @Test fun `ids round-trip and are type-checked`() {
        assertEquals(7L, MpvTracks.parseId("s:7", 's'))
        assertNull(MpvTracks.parseId("a:7", 's'))
        assertNull(MpvTracks.parseId("s:x", 's'))
        assertNull(MpvTracks.parseId("s", 's'))
    }
}
