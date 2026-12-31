package app.ftbtv.core.data.io

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.io.PrintStream

/**
 * Keeps credentials out of the logs. The addresses of videos and subtitles work for whoever has them, and people paste
 * logs into bug reports. [install] covers everything the app prints (the Windows launcher writes that to launcher.log).
 */
object LogRedactor {
    private const val HIDDEN = "***"

    private val RULES = listOf(
        // /s/<token> and /sub/<token>, also percent-encoded inside another address
        Regex("""((?:/|%2F)(?:s|sub)(?:/|%2F))[^/\s"'<>?&#,;)\]}]+""", RegexOption.IGNORE_CASE),
        // …token=, api_key=, apikey: "…", "refreshToken":"…"
        Regex("""((?:token|api[_-]?key|secret|password|signature|sig)["']?\s*(?:=|:|%3D)\s*["']?)[^\s"'&,;<>)\]}]+""", RegexOption.IGNORE_CASE),
        Regex("""(\b(?:Bearer|Basic)\s+)[A-Za-z0-9._~+/=-]+""", RegexOption.IGNORE_CASE),
    )

    fun redact(text: String): String = RULES.fold(text) { t, rule -> rule.replace(t) { it.groupValues[1] + HIDDEN } }

    /** Sends System.out and System.err through [redact]. Call it before anything prints or logs. */
    fun install() {
        System.setOut(stream(System.out))
        System.setErr(stream(System.err))
    }

    internal fun stream(target: PrintStream) = PrintStream(RedactingStream(target), true)
}

/**
 * Passes complete lines on, redacted. An unfinished line waits for its end even when flushed (a token could be cut in
 * two and slip through), unless it gets very long: then it's passed on up to its last space.
 */
private class RedactingStream(private val target: PrintStream) : OutputStream() {
    private val line = ByteArrayOutputStream()

    @Synchronized
    override fun write(b: Int) {
        line.write(b)
        if (b == '\n'.code) emit(line.size()) else if (line.size() >= MAX_LINE) emitLong()
    }

    @Synchronized
    override fun write(b: ByteArray, off: Int, len: Int) {
        for (i in off until off + len) write(b[i].toInt())
    }

    @Synchronized
    override fun close() = emit(line.size())

    private fun emitLong() {
        val lastSpace = line.toByteArray().indexOfLast { it == ' '.code.toByte() }
        emit(if (lastSpace > 0) lastSpace else line.size())
    }

    private fun emit(count: Int) {
        val bytes = line.toByteArray()
        line.reset()
        line.write(bytes, count, bytes.size - count)
        // Latin-1 maps every byte to a character and back, so text in any encoding gets through unchanged.
        target.write(LogRedactor.redact(String(bytes, 0, count, Charsets.ISO_8859_1)).toByteArray(Charsets.ISO_8859_1))
        target.flush()
    }

    private companion object {
        const val MAX_LINE = 16 * 1024
    }
}
