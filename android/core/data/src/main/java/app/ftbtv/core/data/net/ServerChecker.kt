package app.ftbtv.core.data.net

import app.ftbtv.core.model.FtJson
import app.ftbtv.core.model.Health
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.UnknownHostException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import java.security.cert.CertificateExpiredException
import java.security.cert.CertificateNotYetValidException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException

/** Why an address can't be used as the server. */
enum class ServerProblem {
    /** The text isn't a usable address (nothing was sent). */
    InvalidAddress,

    /** No such name, no answer, or connection refused. */
    Unreachable,

    /** Something answers, but a secure connection can't be made or its certificate isn't trusted. */
    Certificate,

    /** A proxy answers for the address, but the server behind it doesn't (5xx). */
    ServerDown,

    /** Something else lives at that address. */
    NotFtbtv,
}

sealed interface ServerCheck {
    /** [url] is the address to store: the one checked, or where it permanently redirects to. */
    data class Ok(val url: String, val version: String) : ServerCheck

    /** [message] is ready to show. */
    data class Failed(val problem: ServerProblem, val message: String) : ServerCheck
}

/** Asks `GET <url>/healthz` whether an ftbtv server lives at an address. [client] must not rewrite URLs. */
class ServerChecker(private val client: OkHttpClient, private val io: CoroutineDispatcher = Dispatchers.IO) {

    /** [url] is an [AddressResult.Valid.url]. */
    suspend fun check(url: String): ServerCheck = runInterruptible(io) {
        val request = Request.Builder().url("$url/healthz").header("Accept", "application/json").build()
        try {
            client.newCall(request).execute().use(::judge)
        } catch (e: IOException) {
            explain(url, e)
        }
    }

    private fun judge(response: Response): ServerCheck {
        val reached = response.request.url
        if (response.code >= 500) {
            return ServerCheck.Failed(
                ServerProblem.ServerDown,
                "${reached.host} answers, but the ftbtv server behind it doesn't (error ${response.code}). Check that it's running.",
            )
        }
        val health = if (!response.isSuccessful) null else {
            val body = response.peekBody(MAX_BODY).string()
            runCatching { FtJson.decodeFromString(Health.serializer(), body) }.getOrNull()
        }
        val version = health?.version
        if (health?.ok != true || version.isNullOrBlank()) {
            return ServerCheck.Failed(
                ServerProblem.NotFtbtv,
                "${reached.host} isn't an ftbtv server. Check the address with whoever runs it.",
            )
        }
        return ServerCheck.Ok(ServerAddress.originOf(reached), version)
    }

    private fun explain(url: String, e: IOException): ServerCheck.Failed {
        val parsed = url.toHttpUrl()
        val host = parsed.host
        val causes = causesOf(e)
        return when {
            e is CleartextBlockedException -> ServerCheck.Failed(
                ServerProblem.Certificate, "$host sends the app to an insecure http:// address, so it can't be used safely.",
            )
            e is UnknownHostException -> ServerCheck.Failed(
                ServerProblem.Unreachable, "Can't find $host. Check the spelling, and that this device is online.",
            )
            causes.any { it is CertificateExpiredException || it is CertificateNotYetValidException } -> ServerCheck.Failed(
                ServerProblem.Certificate,
                "The security certificate of $host isn't valid today. Check this device's date and time; if they're right, the server's certificate has expired.",
            )
            causes.any { it is CertificateException || it is CertPathValidatorException || it is SSLPeerUnverifiedException } -> ServerCheck.Failed(
                ServerProblem.Certificate,
                "The security certificate of $host isn't trusted. It may be self-signed or made out to another name.",
            )
            causes.any { it is SSLException } -> ServerCheck.Failed(
                ServerProblem.Certificate, "Can't make a secure connection to $host. Its https isn't set up correctly.",
            )
            else -> ServerCheck.Failed(
                ServerProblem.Unreachable,
                "Can't reach ${ServerAddress.display(url)}. Check the address and that the server is running" +
                    if (ServerAddress.isLocalHost(host)) ", and that this device is on the same network." else ".",
            )
        }
    }

    /** With several addresses for a name (IPv6 and IPv4), OkHttp reports the later attempts as suppressed exceptions. */
    private fun causesOf(e: Throwable): List<Throwable> =
        (listOf(e) + e.suppressed).flatMap { first -> generateSequence(first) { it.cause }.take(8) }

    private companion object {
        const val MAX_BODY = 64L * 1024
    }
}
