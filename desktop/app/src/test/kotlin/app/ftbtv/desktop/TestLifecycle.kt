package app.ftbtv.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner

/**
 * A real Compose Desktop window provides LocalLifecycleOwner (resumed while shown); headless test scenes don't, and
 * `collectAsStateWithLifecycle` needs one. Wrap stateful screens with this in tests.
 */
@Composable
fun WithTestLifecycle(content: @Composable () -> Unit) {
    val owner = remember {
        object : LifecycleOwner {
            val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
            override val lifecycle: Lifecycle get() = registry
        }
    }
    CompositionLocalProvider(LocalLifecycleOwner provides owner, content = content)
}
