package app.ftbtv.desktop.mpv

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer

/** Serves [bytes] at every path, with range support. */
class MediaDispatcher(private val bytes: ByteArray) : Dispatcher() {
    override fun dispatch(request: RecordedRequest): MockResponse = ranged(bytes, request.getHeader("Range"))

    companion object {
        fun ranged(bytes: ByteArray, range: String?): MockResponse {
            val m = range?.let { Regex("""bytes=(\d+)-(\d*)""").find(it) }
            val start = m?.groupValues?.get(1)?.toLong() ?: 0L
            val end = m?.groupValues?.get(2)?.takeIf { it.isNotEmpty() }?.toLong()?.coerceAtMost(bytes.size - 1L) ?: (bytes.size - 1L)
            return MockResponse().setResponseCode(if (m != null) 206 else 200)
                .setHeader("Content-Type", "video/x-matroska").setHeader("Accept-Ranges", "bytes")
                .apply { if (m != null) setHeader("Content-Range", "bytes $start-$end/${bytes.size}") }
                .setBody(Buffer().write(bytes, start.toInt(), (end - start + 1).toInt()))
        }
    }
}
