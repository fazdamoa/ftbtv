package app.ftbtv.feature.mobile.cast

import android.content.Context
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.framework.CastOptions
import com.google.android.gms.cast.framework.OptionsProvider
import com.google.android.gms.cast.framework.SessionProvider
import com.google.android.gms.cast.framework.media.CastMediaOptions
import com.google.android.gms.cast.framework.media.MediaIntentReceiver
import com.google.android.gms.cast.framework.media.NotificationOptions

/**
 * Registered in the app manifest (`com.google.android.gms.cast.framework.OPTIONS_PROVIDER_CLASS_NAME`).
 * Default Media Receiver (plays MP4/WebM/MKV with Chromecast codecs; the server picks such a release for `purpose = cast`),
 * with the SDK's media notification and lock-screen controls. Tapping the notification opens the app, where the
 * mini controller leads to the expanded controller.
 */
class CastOptionsProvider : OptionsProvider {
    override fun getCastOptions(context: Context): CastOptions {
        val notification = NotificationOptions.Builder()
            .setActions(
                listOf(MediaIntentReceiver.ACTION_REWIND, MediaIntentReceiver.ACTION_TOGGLE_PLAYBACK, MediaIntentReceiver.ACTION_FORWARD, MediaIntentReceiver.ACTION_STOP_CASTING),
                intArrayOf(1, 3),
            )
            .setSkipStepMs(10_000)
            .setTargetActivityClassName(MAIN_ACTIVITY)
            .build()
        val media = CastMediaOptions.Builder()
            .setNotificationOptions(notification)
            .build()
        return CastOptions.Builder()
            .setReceiverApplicationId(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID)
            .setCastMediaOptions(media)
            .setStopReceiverApplicationWhenEndingSession(true)
            .setResumeSavedSession(true)
            .build()
    }

    override fun getAdditionalSessionProviders(context: Context): List<SessionProvider>? = null

    private companion object {
        const val MAIN_ACTIVITY = "app.ftbtv.MainActivity"
    }
}
