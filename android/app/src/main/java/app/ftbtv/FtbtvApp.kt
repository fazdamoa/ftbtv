package app.ftbtv

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import app.ftbtv.core.data.BuildInfo
import app.ftbtv.core.ui.components.WebImagesOnly
import app.ftbtv.core.ui.di.AppContainer
import app.ftbtv.feature.mobile.cast.MobileCast

class FtbtvApp : Application(), SingletonImageLoader.Factory {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(
            this,
            BuildInfo(
                applicationId = BuildConfig.APPLICATION_ID,
                versionCode = BuildConfig.VERSION_CODE,
                versionName = BuildConfig.VERSION_NAME,
                debug = BuildConfig.DEBUG,
                serverUrl = BuildConfig.SERVER_URL,
                repoUrl = BuildConfig.REPO_URL,
            ),
        )
        // Phones with Google Play services get the Cast sender; TVs and others keep CastController.NoOp.
        MobileCast.install(this, container)
    }

    /** Coil shares the app's OkHttp pool (TMDB images load directly from image.tmdb.org). */
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(WebImagesOnly)
                add(OkHttpNetworkFetcherFactory(callFactory = { container.data.http.media }))
            }
            .crossfade(true)
            .build()
}
