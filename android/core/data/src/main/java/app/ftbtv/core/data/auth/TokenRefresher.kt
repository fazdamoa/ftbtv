package app.ftbtv.core.data.auth

import app.ftbtv.core.data.api.ErrorType
import app.ftbtv.core.data.api.ProblemMapper
import app.ftbtv.core.data.net.BaseUrlInterceptor
import app.ftbtv.core.model.FtJson
import app.ftbtv.core.model.RefreshRequest
import app.ftbtv.core.model.Tokens
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

sealed interface RefreshOutcome {
    data class Success(val tokens: Tokens) : RefreshOutcome

    /** The server rejected the refresh token: sign out. [reused] = `token_reused` (session revoked). */
    data class Rejected(val reused: Boolean) : RefreshOutcome

    /** Network/5xx: keep the tokens, fail this request. */
    data class Failed(val cause: Throwable?) : RefreshOutcome
}

/** Blocking refresh call; runs on an OkHttp thread inside [TokenAuthenticator]. */
fun interface TokenRefresher {
    fun refresh(refreshToken: String): RefreshOutcome
}

/** `POST /v1/auth/refresh` with the [bare] client (no auth interceptor/authenticator, so it never recurses). */
class HttpTokenRefresher(private val bare: OkHttpClient) : TokenRefresher {
    override fun refresh(refreshToken: String): RefreshOutcome {
        val body = FtJson.encodeToString(RefreshRequest.serializer(), RefreshRequest(refreshToken))
            .toRequestBody("application/json".toMediaType())
        val request = Request.Builder().url(BaseUrlInterceptor.PLACEHOLDER_BASE + "v1/auth/refresh").post(body).build()
        return try {
            bare.newCall(request).execute().use { response ->
                val text = response.body?.string()
                when {
                    response.isSuccessful && text != null ->
                        RefreshOutcome.Success(FtJson.decodeFromString(Tokens.serializer(), text))
                    response.code in 400..499 -> {
                        val error = ProblemMapper.fromResponse(response.code, response.header("Content-Type"), text)
                        if (error.type == ErrorType.RateLimited) RefreshOutcome.Failed(null)
                        else RefreshOutcome.Rejected(reused = error.type == ErrorType.TokenReused)
                    }
                    else -> RefreshOutcome.Failed(null)
                }
            }
        } catch (e: IOException) {
            RefreshOutcome.Failed(e)
        } catch (e: kotlinx.serialization.SerializationException) {
            RefreshOutcome.Failed(e)
        }
    }
}
