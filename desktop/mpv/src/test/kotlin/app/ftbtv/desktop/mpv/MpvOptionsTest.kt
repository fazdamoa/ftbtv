package app.ftbtv.desktop.mpv

import app.ftbtv.core.data.settings.AppSettings
import app.ftbtv.core.data.settings.SubtitleBackground
import app.ftbtv.core.data.settings.SubtitleColor
import app.ftbtv.core.data.settings.SubtitleEdge
import app.ftbtv.core.data.settings.SubtitlePosition
import app.ftbtv.core.data.settings.SubtitleSize
import app.ftbtv.core.data.settings.SubtitleStyle
import app.ftbtv.core.player.ResolvedTrackPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class MpvOptionsTest {
    private fun List<MpvOption>.value(name: String) = lastOrNull { it.name == name }?.value

    @Test fun `mpv may not open anything but the stream`() {
        val o = MpvOptions.initial(MpvSettings())
        for (name in listOf("access-references", "load-unsafe-playlists", "autoload-files", "audio-file-auto", "cover-art-auto", "sub-auto", "ytdl", "config", "load-scripts", "resume-playback", "curl-enabled")) {
            assertEquals(name, "no", o.value(name))
        }
        assertEquals("yes", o.value("tls-verify"))
        assertEquals("", o.value("ordered-chapters-files"))
    }

    @Test fun `overlay mode turns mpv's own controls off`() {
        val o = MpvOptions.initial(MpvSettings(appVersion = "0.1.0"))
        assertEquals("gpu-next,gpu", o.value("vo"))
        assertEquals("auto-safe", o.value("hwdec"))
        assertEquals("no", o.value("osc"))
        assertEquals("no", o.value("input-default-bindings"))
        assertEquals("no", o.value("input-cursor"))
        assertEquals("yes", o.value("keep-open"))
        assertEquals("yes", o.value("idle"))
        assertEquals("no", o.value("ytdl"))
        assertEquals("ftbtv-windows/0.1.0", o.value("user-agent"))
        assertEquals("yes", o.value("tls-verify"))
        assertEquals("yes", o.value("hr-seek"))
        assertEquals("400MiB", o.value("demuxer-max-bytes"))
        assertEquals("", o.value("audio-spdif"))
        assertEquals("force", o.value("sub-ass-override"))
    }

    @Test fun `built-in controls mode enables the OSC and default bindings`() {
        val o = MpvOptions.initial(MpvSettings(builtInControls = true))
        assertEquals("yes", o.value("osc"))
        assertEquals("yes", o.value("input-default-bindings"))
        assertEquals("yes", o.value("input-cursor"))
        assertEquals("no", o.value("input-vo-keyboard")) // keys are forwarded from AWT
    }

    @Test fun `headless uses null outputs and no gpu options`() {
        val o = MpvOptions.initial(MpvSettings(output = MpvVideoOutput.Headless))
        assertEquals("null", o.value("vo"))
        assertEquals("null", o.value("ao"))
        assertNull(o.value("hwdec"))
    }

    @Test fun `passthrough lists the bitstream codecs`() {
        val s = MpvSettings.from(AppSettings(audioPassthrough = true), "1.0")
        assertEquals("ac3,eac3,dts,dts-hd,truehd", MpvOptions.initial(s).value("audio-spdif"))
    }

    @Test fun `default subtitle style is white with a black outline and no box`() {
        val o = MpvOptions.subtitleStyle(SubtitleStyle())
        assertEquals("38", o.value("sub-font-size"))
        assertEquals("#FFFFFF", o.value("sub-color"))
        assertEquals("outline-and-shadow", o.value("sub-border-style"))
        assertEquals("2.5", o.value("sub-outline-size"))
        assertEquals("#000000", o.value("sub-outline-color"))
        assertEquals("0", o.value("sub-shadow-offset"))
        assertEquals("no", o.value("sub-bold"))
        assertEquals("58", o.value("sub-margin-y"))
        assertEquals("sub-border-size", o.first { it.name == "sub-outline-size" }.fallbackName)
    }

    @Test fun `box, colour, size, position and bold map`() {
        val o = MpvOptions.subtitleStyle(
            SubtitleStyle(SubtitleSize.ExtraLarge, SubtitleColor.Yellow, SubtitleBackground.SemiTransparent, SubtitleEdge.Outline, SubtitlePosition.High, bold = true),
        )
        assertEquals("54", o.value("sub-font-size"))
        assertEquals("#FFE14D", o.value("sub-color"))
        assertEquals("background-box", o.value("sub-border-style"))
        assertEquals("#99000000", o.value("sub-back-color"))
        assertEquals("0", o.value("sub-outline-size"))
        assertEquals("115", o.value("sub-margin-y"))
        assertEquals("yes", o.value("sub-bold"))
        assertEquals("#FF000000", MpvOptions.subtitleStyle(SubtitleStyle(background = SubtitleBackground.Black)).value("sub-back-color"))
    }

    @Test fun `drop shadow and no edge`() {
        val shadow = MpvOptions.subtitleStyle(SubtitleStyle(edge = SubtitleEdge.DropShadow))
        assertEquals("0", shadow.value("sub-outline-size"))
        assertEquals("2.5", shadow.value("sub-shadow-offset"))
        val none = MpvOptions.subtitleStyle(SubtitleStyle(edge = SubtitleEdge.None))
        assertEquals("0", none.value("sub-outline-size"))
        assertEquals("0", none.value("sub-shadow-offset"))
    }

    @Test fun `sizes follow the TV fractions of a 720p window`() {
        assertEquals(listOf(32, 38, 45, 54), SubtitleSize.entries.map(MpvOptions::fontSize))
        assertEquals(listOf(29, 58, 115), SubtitlePosition.entries.map(MpvOptions::marginY))
    }

    @Test fun `subtitles off keeps only forced tracks in the audio language`() {
        val o = MpvOptions.trackSelection(ResolvedTrackPreferences(listOf("en"), emptyList(), subtitlesOn = false))
        assertEquals("en,eng", o.value("alang"))
        assertEquals("", o.value("slang"))
        assertEquals("no", o.value("subs-fallback"))
        assertEquals("yes", o.value("subs-fallback-forced"))
        assertEquals("forced", o.value("subs-with-matching-audio"))
        assertEquals("auto", o.value("aid"))
    }

    @Test fun `subtitles on lists preferred languages and allows the default track`() {
        val o = MpvOptions.trackSelection(ResolvedTrackPreferences(listOf("fr", "en"), listOf("fr", "en"), subtitlesOn = true))
        assertEquals("fr,fra,fre,en,eng", o.value("alang"))
        assertEquals("fr,fra,fre,en,eng", o.value("slang"))
        assertEquals("default", o.value("subs-fallback"))
        assertEquals("yes", o.value("subs-with-matching-audio"))
    }

    @Test fun `language spellings`() {
        assertEquals(listOf("de", "deu", "ger"), MpvOptions.spellings("de-DE"))
        assertEquals(listOf("en", "eng"), MpvOptions.spellings("EN"))
        assertEquals(emptyList<String>(), MpvOptions.spellings(" "))
        assertFalse(MpvOptions.languageList(listOf("en", "en")).contains("en,en,"))
    }
}
