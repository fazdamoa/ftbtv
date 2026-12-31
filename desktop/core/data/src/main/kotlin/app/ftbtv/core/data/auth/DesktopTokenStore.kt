package app.ftbtv.core.data.auth

import app.ftbtv.core.data.io.AtomicFiles
import app.ftbtv.core.model.FtJson
import app.ftbtv.core.model.Tokens
import app.ftbtv.core.model.User
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File

/**
 * Tokens in `<dataDir>/tokens.json`: access and refresh token protected by [protector] (DPAPI on Windows), the user
 * JSON as-is (not secret). Same contract as Android's DataStoreTokenStore: reads are in-memory, writes are persisted
 * (atomically, owner-only) before they return, so a rotated refresh token is never lost.
 *
 * The file is small, so it's loaded synchronously in the constructor: [authState] starts as SignedIn/SignedOut
 * (no splash flash), never stays Loading.
 */
class DesktopTokenStore(
    private val file: File,
    private val protector: TokenProtector,
) : TokenStore {

    @Serializable
    private data class Stored(val scheme: String, val access: String? = null, val refresh: String, val user: User)

    @Volatile private var access: String? = null
    @Volatile private var refresh: String? = null
    private val state = MutableStateFlow<AuthState>(AuthState.Loading)
    private val writeLock = Mutex()

    override val authState: StateFlow<AuthState> = state.asStateFlow()
    override val accessToken: String? get() = access
    override val refreshToken: String? get() = refresh

    init {
        load()
    }

    private fun load() {
        val stored = AtomicFiles.readTextOrNull(file)?.let { runCatching { FtJson.decodeFromString(Stored.serializer(), it) }.getOrNull() }
        val r = stored?.takeIf { it.scheme == protector.scheme }?.refresh?.let(protector::unprotect)
        if (stored != null && r != null) {
            refresh = r
            access = stored.access?.let(protector::unprotect)
            state.value = AuthState.SignedIn(stored.user)
        } else {
            state.value = AuthState.SignedOut()
        }
    }

    override suspend fun save(tokens: Tokens) = writeLock.withLock {
        val stored = Stored(protector.scheme, protector.protect(tokens.accessToken), protector.protect(tokens.refreshToken), tokens.user)
        withContext(Dispatchers.IO) { AtomicFiles.writeText(file, FtJson.encodeToString(Stored.serializer(), stored), private = true) }
        access = tokens.accessToken
        refresh = tokens.refreshToken
        state.value = AuthState.SignedIn(tokens.user)
    }

    override suspend fun clear(reason: SignOutReason) = writeLock.withLock {
        access = null
        refresh = null
        withContext(Dispatchers.IO) { file.delete() }
        state.value = AuthState.SignedOut(reason)
    }
}
