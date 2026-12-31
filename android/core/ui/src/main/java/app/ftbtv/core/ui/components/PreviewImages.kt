package app.ftbtv.core.ui.components

import android.graphics.BitmapFactory
import coil3.asImage
import coil3.compose.AsyncImagePreviewHandler
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Real images for Compose previews and Roborazzi screenshot tests, where Coil never touches the network:
 *
 * ```
 * CompositionLocalProvider(
 *     LocalInspectionMode provides true,
 *     LocalAsyncImagePreviewHandler provides PreviewImages.handler(File("build/screenshot-images")),
 * ) { … }
 * ```
 * Each URL is downloaded once (as a smaller TMDB size) into [cacheDir]; offline → placeholder.
 */
object PreviewImages {
    @OptIn(coil3.annotation.ExperimentalCoilApi::class)
    fun handler(cacheDir: File, size: String = TmdbSize.W300): AsyncImagePreviewHandler = AsyncImagePreviewHandler { request ->
        val url = request.data as? String ?: return@AsyncImagePreviewHandler null
        val file = fetch(TmdbSize.resize(url, size) ?: url, cacheDir) ?: return@AsyncImagePreviewHandler null
        BitmapFactory.decodeFile(file.path)?.asImage()
    }

    @Synchronized
    private fun fetch(url: String, dir: File): File? {
        val file = File(dir, url.substringAfterLast('/').ifBlank { url.hashCode().toString() })
        if (file.length() > 0) return file
        return runCatching {
            dir.mkdirs()
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 5_000
            conn.readTimeout = 10_000
            conn.inputStream.use { input -> file.outputStream().use { input.copyTo(it) } }
            file
        }.getOrNull()
    }
}
