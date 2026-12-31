package app.ftbtv.core.data.desktop

import app.ftbtv.core.data.auth.AuthState
import app.ftbtv.core.data.auth.DesktopTokenStore
import app.ftbtv.core.data.auth.PlainTokenProtector
import app.ftbtv.core.data.auth.SignOutReason
import app.ftbtv.core.data.auth.TokenProtector
import app.ftbtv.core.data.settings.AppSettings
import app.ftbtv.core.data.settings.JsonSettingsStore
import app.ftbtv.core.data.settings.JsonTrackMemory
import app.ftbtv.core.data.settings.SubtitleColor
import app.ftbtv.core.data.settings.SubtitlePosition
import app.ftbtv.core.data.settings.SubtitleSize
import app.ftbtv.core.data.settings.SubtitleStyle
import app.ftbtv.core.data.settings.TrackChoice
import app.ftbtv.core.model.Quality
import app.ftbtv.core.model.Tokens
import app.ftbtv.core.model.User
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

class DesktopTokenStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private val tokens = Tokens("acc-123", "ref-456", 900, User(7, "alex", false))

    /** Reversible but not identity, so we can see that what's on disk isn't the plain token. */
    private object Reversing : TokenProtector {
        override val scheme = "test-reverse"
        override fun protect(plain: String) = plain.reversed()
        override fun unprotect(stored: String) = stored.reversed()
    }

    @Test fun fallbackFile_roundTrip_ownerOnly() = runTest {
        val file = File(tmp.root, "data/tokens.json")
        val store = DesktopTokenStore(file, PlainTokenProtector)
        assertEquals(AuthState.SignedOut(), store.authState.value)

        store.save(tokens)
        assertEquals("acc-123", store.accessToken)
        assertTrue(file.isFile)
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file.toPath())))
        assertFalse(File(file.parentFile, "tokens.json.tmp").exists())

        val reloaded = DesktopTokenStore(file, PlainTokenProtector)
        assertEquals(AuthState.SignedIn(tokens.user), reloaded.authState.value)
        assertEquals("acc-123", reloaded.accessToken)
        assertEquals("ref-456", reloaded.refreshToken)
    }

    @Test fun tokensGoThroughTheProtector() = runTest {
        val file = File(tmp.root, "tokens.json")
        DesktopTokenStore(file, Reversing).save(tokens)
        val text = file.readText()
        assertFalse(text.contains("ref-456"))
        assertTrue(text.contains("654-fer"))
        assertEquals("ref-456", DesktopTokenStore(file, Reversing).refreshToken)
    }

    @Test fun otherSchemeOrCorruptFile_signsOut() = runTest {
        val file = File(tmp.root, "tokens.json")
        DesktopTokenStore(file, Reversing).save(tokens)
        val other = DesktopTokenStore(file, PlainTokenProtector)
        assertEquals(AuthState.SignedOut(), other.authState.value)
        assertNull(other.refreshToken)

        file.writeText("{not json")
        assertEquals(AuthState.SignedOut(), DesktopTokenStore(file, PlainTokenProtector).authState.value)
    }

    @Test fun clear_deletesFile() = runTest {
        val file = File(tmp.root, "tokens.json")
        val store = DesktopTokenStore(file, PlainTokenProtector)
        store.save(tokens)
        store.clear(SignOutReason.SessionRevoked)
        assertEquals(AuthState.SignedOut(SignOutReason.SessionRevoked), store.authState.value)
        assertNull(store.accessToken)
        assertFalse(file.exists())
    }
}

class JsonSettingsStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun defaultsWhenMissing() {
        val s = JsonSettingsStore(File(tmp.root, "settings.json")).current
        assertEquals(JsonSettingsStore.DESKTOP_DEFAULTS, s)
        assertEquals(false, s.audioPassthrough) // desktop default (Android's is on)
        assertEquals("", s.serverUrl) // the app asks on first start
    }

    @Test fun bakedInServer_isTheDefault_andOnlyAnotherAddressIsWritten() = runTest {
        val file = File(tmp.root, "settings.json")
        fun open(baked: String) = JsonSettingsStore(file, JsonSettingsStore.DESKTOP_DEFAULTS.copy(serverUrl = baked))
        open("https://a.example.com").update { it.copy(autoplayNext = false) }
        assertFalse(file.readText().contains("serverUrl"))
        assertEquals("https://b.example.com", open("https://b.example.com").current.serverUrl) // a newer build's default

        open("https://b.example.com").update { it.copy(serverUrl = "https://mine.example.com") }
        assertEquals("https://mine.example.com", open("https://c.example.com").current.serverUrl)
    }

    @Test fun roundTrip() = runTest {
        val file = File(tmp.root, "settings.json")
        val changed = AppSettings(
            serverUrl = "http://10.0.0.2:8100",
            demoMode = true,
            quality = Quality.DataSaver,
            autoplayNext = false,
            preferredAudioLanguage = "de",
            preferredSubtitleLanguage = null,
            subtitlesEnabled = true,
            subtitleStyle = SubtitleStyle(size = SubtitleSize.ExtraLarge, color = SubtitleColor.Yellow, position = SubtitlePosition.High, bold = true),
            downloadMaxHeight = null,
        )
        JsonSettingsStore(file).update { changed }
        assertEquals(changed, JsonSettingsStore(file).current)
        // human-readable on disk
        assertTrue(file.readText().contains("\"serverUrl\": \"http://10.0.0.2:8100\""))
    }

    /** Fails when android/core/data adds a field to AppSettings: map it in JsonStores.kt (SettingsJson) too. */
    @Test fun everyFieldIsPersisted() {
        val fields = AppSettings::class.java.declaredFields.filterNot { java.lang.reflect.Modifier.isStatic(it.modifiers) }
        assertEquals("AppSettings fields: ${fields.map { it.name }}", fields.size, app.ftbtv.core.data.settings.SettingsJson.FIELD_COUNT)
        val keys = app.ftbtv.core.data.settings.SettingsJson.encode(AppSettings()).keys
        assertEquals(fields.map { it.name }.toSet(), keys)
    }

    @Test fun partialUnknownOrBadValues_fallBackToDefaults() {
        val file = File(tmp.root, "settings.json")
        file.writeText("""{ "serverUrl": "https://x.example", "quality": "ultra", "autoplayNext": "nope", "someFutureKey": 1, "subtitleStyle": { "size": "Huge", "bold": true } }""")
        val s = JsonSettingsStore(file).current
        assertEquals("https://x.example", s.serverUrl)
        assertNull(s.quality)
        assertEquals(SubtitleStyle(bold = true), s.subtitleStyle)
        assertEquals(AppSettings().autoplayNext, s.autoplayNext)

        file.writeText("garbage")
        assertEquals(JsonSettingsStore.DESKTOP_DEFAULTS, JsonSettingsStore(file).current)
    }
}

class JsonTrackMemoryTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun roundTripAcrossInstances() = runTest {
        val file = File(tmp.root, "track_choices.json")
        val m = JsonTrackMemory(file)
        assertNull(m.get("s1399"))
        m.put("s1399", TrackChoice(audioLanguage = "en", subtitlesOn = false))
        m.put("m603", TrackChoice(subtitlesOn = true, subtitleLanguage = "fr"))
        val again = JsonTrackMemory(file)
        assertEquals(TrackChoice(audioLanguage = "en", subtitlesOn = false), again.get("s1399"))
        assertEquals("fr", again.get("m603")?.subtitleLanguage)
    }
}
