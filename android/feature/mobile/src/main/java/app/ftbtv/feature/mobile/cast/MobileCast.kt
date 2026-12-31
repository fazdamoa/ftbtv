package app.ftbtv.feature.mobile.cast

import android.content.Context
import app.ftbtv.core.model.FormFactor
import app.ftbtv.core.ui.di.AppContainer

/** Cast wiring for `FtbtvApp`. TVs and devices without Google Play services keep `CastController.NoOp`. */
object MobileCast {
    /** Call from `Application.onCreate` after the container exists. Never throws. */
    fun install(context: Context, container: AppContainer) {
        if (container.formFactor == FormFactor.Tv) return
        if (!GoogleCastRemote.isAvailable(context)) return
        runCatching {
            val remote = GoogleCastRemote(context)
            container.castController = CastSessionController(
                remote = remote,
                repo = container.data.playbackRepository,
                deviceProfile = container.player::deviceProfile,
                scope = container.appScope,
            )
            remoteRef = remote
        }
    }

    /** The real remote, for the route chooser (null when Cast isn't available). */
    @Volatile internal var remoteRef: GoogleCastRemote? = null
}
