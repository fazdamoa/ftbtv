package app.ftbtv.feature.mobile

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.ftbtv.core.ui.components.WebImagesOnly
import coil3.ImageLoader
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/** Image addresses come from the server and must not reach local files. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WebImagesOnlyTest {
    @get:Rule val tmp = TemporaryFolder()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun localFilesAndProvidersAreRefused() {
        val file = tmp.newFile("private.png").apply {
            outputStream().use { Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        fun load(loader: ImageLoader, data: String) = runBlocking { loader.execute(ImageRequest.Builder(context).data(data).build()) }

        assertTrue("Coil alone opens files", load(ImageLoader(context), "file://${file.path}") is SuccessResult)
        val guarded = ImageLoader.Builder(context).components { add(WebImagesOnly) }.build()
        for (address in listOf("file://${file.path}", file.path, "content://media/external/images/1", "android.resource://android/drawable/ic_delete", "http://img.example.com/a.png")) {
            val result = load(guarded, address)
            assertTrue(address, result is ErrorResult && result.throwable.message == "Not a web address")
        }
    }
}
