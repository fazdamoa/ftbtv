package app.ftbtv.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class MimeTypesTest {
    @Test fun downloadsAreAlwaysVideo_whateverTheServerSays() {
        for (type in listOf("application/vnd.android.package-archive", "text/html", "video/mp4.apk", "*/*", "", null)) {
            for (container in listOf("apk", "../../x.apk", "", null)) assertEquals("$type/$container", MimeTypes.MKV, MimeTypes.forDownload(type, container))
        }
        assertEquals(MimeTypes.MP4, MimeTypes.forDownload("Video/MP4; codecs=x", "mkv"))
        assertEquals(MimeTypes.WEBM, MimeTypes.forDownload(null, "webm"))
        assertEquals(MimeTypes.TS, MimeTypes.forDownload("video/mp2t", null))
        assertEquals(listOf("mkv", "mp4", "webm", "ts"), listOf(MimeTypes.MKV, MimeTypes.MP4, MimeTypes.WEBM, MimeTypes.TS).map(MimeTypes::extension))
        assertEquals("mkv", MimeTypes.extension("apk"))
    }
}
