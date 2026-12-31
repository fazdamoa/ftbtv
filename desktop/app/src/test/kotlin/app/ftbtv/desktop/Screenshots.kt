package app.ftbtv.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.Density
import coil3.compose.LocalAsyncImagePreviewHandler
import app.ftbtv.core.ui.components.PreviewImages
import app.ftbtv.core.ui.theme.FtTheme
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File

/**
 * Headless screenshots (no display needed): renders [content] with Skia into `build/screenshots/<name>.png`
 * (the test task's working dir is app/). TMDB art comes from PreviewImages (cached in build/screenshot-images;
 * offline → flat placeholders).
 */
object Screenshots {
    val dir = File("build/screenshots")

    @OptIn(coil3.annotation.ExperimentalCoilApi::class)
    fun capture(name: String, width: Int = 1280, height: Int = 800, content: @Composable () -> Unit): File {
        val scene = ImageComposeScene(width, height, Density(1f)) {
            CompositionLocalProvider(
                LocalInspectionMode provides true,
                LocalAsyncImagePreviewHandler provides PreviewImages.handler(File("build/screenshot-images")),
            ) { FtTheme(content) }
        }
        try {
            var t = 0L
            repeat(6) { scene.render(t); t += 500_000_000L } // let animations/async images settle
            return save(name, scene.render(t))
        } finally {
            scene.close()
        }
    }

    /** A picture taken in a UI test: `Screenshots.save("name", onRoot().captureToImage())`. */
    fun save(name: String, image: ImageBitmap): File = save(name, Image.makeFromBitmap(image.asSkiaBitmap()))

    private fun save(name: String, image: Image): File {
        val data = image.encodeToData(EncodedImageFormat.PNG) ?: error("PNG encoding failed")
        dir.mkdirs()
        return File(dir, "$name.png").apply { writeBytes(data.bytes) }
    }
}
