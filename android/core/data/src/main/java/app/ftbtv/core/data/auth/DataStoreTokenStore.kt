package app.ftbtv.core.data.auth

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.ftbtv.core.model.FtJson
import app.ftbtv.core.model.Tokens
import app.ftbtv.core.model.User
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Tokens persisted in a Preferences DataStore. Access and refresh tokens are encrypted with [cipher]
 * (an Android Keystore AES-GCM key in production); the user JSON is stored as-is (not secret).
 */
class DataStoreTokenStore(
    private val dataStore: DataStore<Preferences>,
    private val cipher: SecretCipher,
    scope: CoroutineScope,
) : TokenStore {

    @Volatile private var access: String? = null
    @Volatile private var refresh: String? = null
    private val state = MutableStateFlow<AuthState>(AuthState.Loading)
    private val writeLock = Mutex()

    override val authState: StateFlow<AuthState> = state.asStateFlow()
    override val accessToken: String? get() = access
    override val refreshToken: String? get() = refresh

    init {
        scope.launch { load() }
    }

    private suspend fun load() {
        val prefs = dataStore.data.first()
        val r = prefs[KEY_REFRESH]?.let(cipher::decrypt)
        val a = prefs[KEY_ACCESS]?.let(cipher::decrypt)
        val user = prefs[KEY_USER]?.let { runCatching { FtJson.decodeFromString(User.serializer(), it) }.getOrNull() }
        if (r != null && user != null) {
            access = a
            refresh = r
            if (state.value == AuthState.Loading) state.value = AuthState.SignedIn(user)
        } else if (state.value == AuthState.Loading) {
            state.value = AuthState.SignedOut()
        }
    }

    override suspend fun save(tokens: Tokens) = writeLock.withLock {
        dataStore.edit {
            it[KEY_ACCESS] = cipher.encrypt(tokens.accessToken)
            it[KEY_REFRESH] = cipher.encrypt(tokens.refreshToken)
            it[KEY_USER] = FtJson.encodeToString(User.serializer(), tokens.user)
        }
        access = tokens.accessToken
        refresh = tokens.refreshToken
        state.value = AuthState.SignedIn(tokens.user)
    }

    override suspend fun clear(reason: SignOutReason) = writeLock.withLock {
        access = null
        refresh = null
        dataStore.edit { it.clear() }
        state.value = AuthState.SignedOut(reason)
    }

    private companion object {
        val KEY_ACCESS = stringPreferencesKey("access_enc")
        val KEY_REFRESH = stringPreferencesKey("refresh_enc")
        val KEY_USER = stringPreferencesKey("user_json")
    }
}
