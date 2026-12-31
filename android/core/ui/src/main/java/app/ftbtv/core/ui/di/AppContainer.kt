package app.ftbtv.core.ui.di

import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.ftbtv.core.data.BuildInfo
import app.ftbtv.core.data.DataModule
import app.ftbtv.core.data.repo.DeviceIdentity
import app.ftbtv.core.model.DeviceKind
import app.ftbtv.core.model.FormFactor
import app.ftbtv.core.player.CastController
import app.ftbtv.core.player.FormFactorDetector
import app.ftbtv.core.player.PlayerModule
import app.ftbtv.core.ui.components.About
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Manual dependency injection. One instance, created in `FtbtvApp.onCreate`.
 * Screens get it via [LocalAppContainer] and build ViewModels with [ftViewModel].
 */
class AppContainer(context: Context, val buildInfo: BuildInfo) {
    private val appContext = context.applicationContext

    /** App-lifetime scope (progress `stop` reports, token persistence). */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val formFactor: FormFactor = FormFactorDetector.detect(appContext)

    val data = DataModule(appContext, buildInfo, DeviceIdentity(deviceName(appContext), deviceKind(formFactor)), appScope)
    val player = PlayerModule(appContext, data, appScope)

    init {
        // Positions played offline on downloads reach the server once it's reachable again.
        appScope.launch { runCatching { player.downloader.syncOfflineProgress() } }
    }

    /** Phones replace this with a real Cast sender at start-up (`MobileCast.install`). */
    var castController: CastController = CastController.NoOp

    /** The licence text bundled with the app (`:app` copies the repository's LICENSE into its assets), in paragraphs. */
    suspend fun licence(): List<String> = withContext(Dispatchers.IO) {
        About.paragraphs(appContext.assets.open("LICENSE.txt").bufferedReader().use { it.readText() })
    }

    private companion object {
        fun deviceName(ctx: Context): String =
            runCatching { Settings.Global.getString(ctx.contentResolver, Settings.Global.DEVICE_NAME) }.getOrNull()
                ?.takeIf { it.isNotBlank() } ?: listOf(Build.MANUFACTURER.replaceFirstChar { it.uppercase() }, Build.MODEL).joinToString(" ")

        fun deviceKind(f: FormFactor) = when (f) {
            FormFactor.Tv -> DeviceKind.Tv
            FormFactor.Tablet -> DeviceKind.Tablet
            FormFactor.Phone -> DeviceKind.Phone
        }
    }
}

val LocalAppContainer = staticCompositionLocalOf<AppContainer> { error("AppContainer not provided; wrap content in CompositionLocalProvider(LocalAppContainer provides container)") }

/**
 * `val vm = ftViewModel(key = itemId) { DetailViewModel(itemId, data.catalogRepository, ...) }`.
 * Scoped to the current NavBackStackEntry (or Activity). Use [key] when the same screen type can be on the
 * back stack with different arguments.
 */
@Composable
inline fun <reified VM : ViewModel> ftViewModel(key: String? = null, crossinline create: AppContainer.() -> VM): VM {
    val container = LocalAppContainer.current
    return viewModel(key = key, factory = viewModelFactory { initializer { container.create() } })
}

/** [AppContainer.licence]; empty while it loads. */
@Composable
fun rememberLicence(): List<String> {
    val container = LocalAppContainer.current
    return produceState(emptyList<String>()) { value = container.licence() }.value
}
