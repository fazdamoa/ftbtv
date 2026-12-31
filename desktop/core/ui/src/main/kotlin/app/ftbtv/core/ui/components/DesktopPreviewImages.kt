package app.ftbtv.core.ui.components

import coil3.asImage
import coil3.compose.AsyncImagePreviewHandler
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Desktop replacement for android/core/ui/.../components/PreviewImages.kt (same API): real TMDB art in headless
 * screenshot tests, where Coil never touches the network.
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
        val url = request.data as? String ?: return@AsyncImagePreviewHandler placeholder()
        val file = fetch(TmdbSize.resize(url, size) ?: url, cacheDir) ?: return@AsyncImagePreviewHandler placeholder()
        runCatching { Bitmap.makeFromImage(Image.makeFromEncoded(file.readBytes())).asImage() }.getOrElse { placeholder() }
    }

    /** Coil 3.2's preview handler must return an image: a 1×1 pixel in FtColors.SurfaceRaised. */
    private fun placeholder() = Bitmap().apply {
        allocN32Pixels(1, 1)
        erase(0xFF1C1C26.toInt())
    }.asImage()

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
