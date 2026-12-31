package app.ftbtv.core.data.api

import app.ftbtv.core.data.net.CleartextBlockedException
import app.ftbtv.core.data.net.NoServerAddressException
import app.ftbtv.core.model.FtJson
import app.ftbtv.core.model.Problem
import kotlinx.serialization.SerializationException
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** Error slugs from docs/api.md plus client-side categories (no slug). */
enum class ErrorType(val slug: String?) {
    Unauthorized("unauthorized"),
    Forbidden("forbidden"),
    NotFound("not_found"),
    Validation("validation"),
    RateLimited("rate_limited"),
    InvalidCredentials("invalid_credentials"),
    InviteInvalid("invite_invalid"),
    TokenReused("token_reused"),
    AuthorizationPending("authorization_pending"),
    SlowDown("slow_down"),
    ExpiredToken("expired_token"),
    AccessDenied("access_denied"),
    NoSource("no_source"),
    SourceGone("source_gone"),

    /** OpenSubtitles isn't configured on the server or is temporarily down (503). */
    SubtitlesUnavailable("subtitles_unavailable"),
    UpstreamError("upstream_error"),

    /** 5xx without a known slug. */
    Server(null),

    /** Other HTTP status without a known slug. */
    Http(null),

    /** No connection, DNS failure, timeout. */
    Network(null),

    /** The body didn't match the contract. */
    Decoding(null),
    Unknown(null),
    ;

    companion object {
        fun fromSlug(slug: String?): ErrorType? = slug?.let { s -> entries.firstOrNull { it.slug == s } }
    }
}

/** Typed API error. [status] is the HTTP status (null for network/decoding errors). */
data class ApiError(
    val type: ErrorType,
    val status: Int? = null,
    val title: String? = null,
    val detail: String? = null,
    /** The raw problem `type` as sent by the server. */
    val rawType: String? = null,
) {
    /** A short message suitable for showing to a user. */
    val userMessage: String
        get() = detail?.takeIf { it.isNotBlank() } ?: title?.takeIf { it.isNotBlank() } ?: when (type) {
            ErrorType.Network -> "Can't reach the server. Check your connection."
            ErrorType.InvalidCredentials -> "Wrong username or password."
            ErrorType.RateLimited -> "Too many attempts. Try again in a few minutes."
            ErrorType.NoSource -> "No playable source is available right now."
            ErrorType.SourceGone -> "This source is no longer available."
            ErrorType.SubtitlesUnavailable -> "Online subtitles aren't available right now."
            ErrorType.UpstreamError -> "A service the server depends on is having trouble. Try again shortly."
            ErrorType.Unauthorized, ErrorType.TokenReused -> "You've been signed out."
            ErrorType.Forbidden -> "You don't have access to that."
            ErrorType.NotFound -> "Not found."
            ErrorType.Server -> "The server had a problem. Try again."
            else -> "Something went wrong (${status ?: type.name})."
        }
}

/** Thrown by every [FtbtvApi] call that fails. Extends IOException so OkHttp/ExoPlayer plumbing propagates it. */
class ApiException(val error: ApiError, cause: Throwable? = null) :
    IOException("${error.type}${error.status?.let { " ($it)" } ?: ""}: ${error.detail ?: error.title ?: ""}", cause)

val Throwable.apiError: ApiError
    get() = ProblemMapper.fromThrowable(this)

object ProblemMapper {

    /** Maps an HTTP error response (problem+json or not) to an [ApiError]. */
    fun fromResponse(status: Int, contentType: String?, body: String?): ApiError {
        val problem = body?.takeIf { it.isNotBlank() && looksLikeJson(contentType, it) }?.let {
            try {
                FtJson.decodeFromString(Problem.serializer(), it)
            } catch (_: SerializationException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        }
        val slug = problem?.type?.let(::slugOf)
        val type = ErrorType.fromSlug(slug) ?: fallbackFor(status)
        return ApiError(type, status, problem?.title, problem?.detail, problem?.type)
    }

    fun fromThrowable(t: Throwable): ApiError = when (t) {
        is ApiException -> t.error
        is NoServerAddressException, is CleartextBlockedException -> ApiError(ErrorType.Network, detail = t.message)
        is UnknownHostException -> ApiError(ErrorType.Network, detail = networkDetail("DNS lookup failed", t))
        is SocketTimeoutException -> ApiError(ErrorType.Network, detail = networkDetail("Timed out", t))
        is javax.net.ssl.SSLException -> ApiError(ErrorType.Network, detail = networkDetail("Secure connection failed", t))
        is SerializationException -> ApiError(ErrorType.Decoding, title = "Unexpected response from server")
        is IOException -> ApiError(ErrorType.Network, detail = networkDetail(t::class.java.simpleName, t))
        else -> ApiError(ErrorType.Unknown, title = t.message)
    }

    /** "Can't reach the server.\n(DNS lookup failed: Unable to resolve host …)" — keeps the cause visible for support. */
    private fun networkDetail(what: String, t: Throwable): String =
        "Can't reach the server. Check your connection.\n($what: ${t.message ?: t::class.java.simpleName})".take(300)

    /** `token_reused`, `https://x/problems/token_reused` and `urn:problem:token_reused` all map to `token_reused`. */
    internal fun slugOf(type: String): String = type.trimEnd('/').substringAfterLast('/').substringAfterLast(':').substringAfterLast('#')

    private fun looksLikeJson(contentType: String?, body: String) =
        contentType?.contains("json", ignoreCase = true) == true || body.trimStart().startsWith("{")

    private fun fallbackFor(status: Int): ErrorType = when (status) {
        401 -> ErrorType.Unauthorized
        403 -> ErrorType.Forbidden
        404 -> ErrorType.NotFound
        400, 422 -> ErrorType.Validation
        429 -> ErrorType.RateLimited
        in 500..599 -> ErrorType.Server
        else -> ErrorType.Http
    }
}
