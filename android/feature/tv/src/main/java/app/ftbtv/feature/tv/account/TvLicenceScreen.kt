package app.ftbtv.feature.tv.account

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.feature.tv.focus.tryFocus
import app.ftbtv.feature.tv.ui.TvDims
import app.ftbtv.feature.tv.ui.TvType
import kotlinx.coroutines.launch

/** The full licence text. Up and Down scroll by most of a screen. */
@Composable
fun LicenceContent(paragraphs: List<String>) {
    val list = rememberLazyListState()
    val focus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    fun page(direction: Int) = scope.launch { list.animateScrollBy(direction * list.layoutInfo.viewportSize.height * 0.7f) }
    LazyColumn(
        Modifier.fillMaxSize().background(FtColors.Background).focusRequester(focus)
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (e.key) {
                    Key.DirectionDown -> { page(1); true }
                    Key.DirectionUp -> { page(-1); true }
                    else -> false
                }
            }
            .focusable(),
        state = list,
        contentPadding = PaddingValues(start = TvDims.safeStart, end = 200.dp, top = 27.dp, bottom = 64.dp),
        verticalArrangement = Arrangement.spacedBy(FtSpacing.m),
    ) {
        item { Text("Licence", Modifier.padding(bottom = FtSpacing.s), style = TvType.display) }
        items(paragraphs) { Text(it, style = TvType.body) }
    }
    LaunchedEffect(Unit) { focus.tryFocus() }
}
