package app.ftbtv.core.data.desktop

import app.ftbtv.core.data.io.LogRedactor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.PrintStream

class LogRedactorTest {
    @Test fun hidesEveryKindOfCredential() {
        val secret = "eyJhbGciOi.J9-abc_DEF"
        for (line in listOf(
            "Opening https://media.example.com/s/$secret",
            "[ffmpeg] https://media.example.com/s/$secret: HTTP error 404 Not Found",
            "sub-add \"https://media.example.com/sub/$secret\" failed",
            "redirect to https://cdn.example.com/dl/123?token=$secret&x=1",
            "https://cdn.example.com/dl?apikey=$secret",
            "https://cdn.example.com/dl?API_KEY=$secret",
            "next=https%3A%2F%2Fmedia.example.com%2Fs%2F$secret",
            "Authorization: Bearer $secret",
            "{\"accessToken\":\"$secret\",\"refreshToken\": \"$secret\"}",
        )) assertFalse(line, LogRedactor.redact(line).contains("eyJhb"))
    }

    @Test fun leavesTheRestReadable() {
        assertEquals(
            "[ffmpeg] https://media.example.com/s/*** HTTP error 404 (try 2)",
            LogRedactor.redact("[ffmpeg] https://media.example.com/s/abc.def: HTTP error 404 (try 2)"),
        )
        assertEquals("/s/***", LogRedactor.redact(LogRedactor.redact("/s/abc"))) // twice is harmless
        for (line in listOf("creating JVM", "C:\\Users\\alex\\AppData\\Local\\ftbtv-app\\logs", "GET /v1/home 200 in 12 ms", "\tat app.ftbtv.desktop.MainKt.main(Main.kt:12)")) {
            assertEquals(line, LogRedactor.redact(line))
        }
        assertEquals("https://c.example.com/f?token=***&expires=5", LogRedactor.redact("https://c.example.com/f?token=abc&expires=5"))
    }

    @Test fun printedTextIsRedacted_evenInPieces() {
        val out = ByteArrayOutputStream()
        val s = LogRedactor.stream(PrintStream(out, true, Charsets.UTF_8))
        s.print("open https://media.example.com/s/SEC")
        s.flush()
        s.println("RET done é")
        s.println("next line")
        s.print("x ".repeat(9_000) + "https://media.example.com/s/SEC")
        s.print("RET")
        s.close()
        val text = out.toString(Charsets.UTF_8)
        assertFalse(text, text.contains("SEC") || text.contains("RET"))
        assertTrue(text, text.contains("done é") && text.contains("next line"))
    }
}
