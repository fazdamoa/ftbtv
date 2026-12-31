package app.ftbtv.core.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSchemeDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.TransferListener
import java.io.File
import java.io.IOException

/**
 * Only network (`https`/`http` via the app's OkHttp client, which refuses plain http outside the local network),
 * `data:` URIs (demo-mode subtitles, self-contained) and `file://` paths inside the downloads directory
 * ([localRoot]). Media3's DefaultDataSource would open any `file://`, `content://`, `asset://` and raw resources.
 * Stream and subtitle URLs come from the server, so a tampered response must not be able to point the player at
 * other files inside the app.
 */
@OptIn(UnstableApi::class)
class SafeDataSource(private val network: DataSource, private val localRoot: () -> File? = { null }) : DataSource {
    private val data = DataSchemeDataSource()
    private val file = FileDataSource()
    private var active: DataSource? = null

    override fun addTransferListener(transferListener: TransferListener) {
        network.addTransferListener(transferListener)
        data.addTransferListener(transferListener)
        file.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val source = sourceFor(dataSpec.uri) ?: throw IOException("Blocked URI: ${dataSpec.uri.scheme}")
        active = source
        return source.open(dataSpec)
    }

    private fun sourceFor(uri: Uri): DataSource? = when (kindOf(uri.scheme)) {
        Kind.Network -> network
        Kind.Data -> data
        Kind.File -> file.takeIf { isInside(uri.path, localRoot()) }
        Kind.Blocked -> null
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = checkNotNull(active).read(buffer, offset, length)

    override fun getUri(): Uri? = active?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = active?.responseHeaders ?: emptyMap()

    override fun close() {
        try {
            active?.close()
        } finally {
            active = null
        }
    }

    class Factory(private val network: DataSource.Factory, private val localRoot: () -> File? = { null }) : DataSource.Factory {
        override fun createDataSource(): DataSource = SafeDataSource(network.createDataSource(), localRoot)
    }

    enum class Kind { Network, Data, File, Blocked }

    companion object {
        fun kindOf(scheme: String?): Kind = when (scheme?.lowercase()) {
            "https", "http" -> Kind.Network
            "data" -> Kind.Data
            "file" -> Kind.File
            else -> Kind.Blocked
        }

        /** True if [path] resolves (symlinks and `..` included) to a file below [root]. */
        fun isInside(path: String?, root: File?): Boolean {
            if (path.isNullOrEmpty() || root == null) return false
            return runCatching {
                val r = root.canonicalFile
                val f = File(path).canonicalFile
                f.path.startsWith(r.path + File.separator)
            }.getOrDefault(false)
        }
    }
}
