package app.ftbtv.feature.tv.shell

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.ftbtv.core.ui.theme.BRAND_NAME
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.feature.tv.ui.TvColors
import app.ftbtv.feature.tv.ui.TvDims
import app.ftbtv.feature.tv.ui.TvIcons
import app.ftbtv.feature.tv.ui.TvType
import app.ftbtv.feature.tv.ui.inherit
import app.ftbtv.core.ui.components.FtLogo
import app.ftbtv.core.ui.components.FtLogoSize

/** Top-level destinations in the rail, in order. */
enum class TopDest(val label: String) {
    Home("Home"), Search("Search"), Movies("Movies"), Shows("Shows"), MyList("My list"), Requests("Requests"), Settings("Settings");

    val icon: ImageVector
        get() = when (this) {
            Home -> Icons.Default.Home
            Search -> Icons.Default.Search
            Movies -> TvIcons.Movie
            Shows -> TvIcons.Tv
            MyList -> TvIcons.Library
            Requests -> TvIcons.Download
            Settings -> Icons.Default.Settings
        }
}

/**
 * Left navigation rail: icons only while collapsed; expands with labels (over the content, behind a scrim) while it
 * has focus. Entering it from the content lands on the current section ([focusRestorer] with the selected item as
 * fallback).
 */
@Composable
fun NavRail(
    selected: TopDest,
    onSelect: (TopDest) -> Unit,
    requesters: Map<TopDest, FocusRequester>,
    onFocusChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    forceExpanded: Boolean = false,
    /** Right from the menu: back into the content where you left it. Return false to fall back to a normal move. */
    onRight: () -> Boolean = { false },
) {
    var hasFocus by remember { mutableStateOf(false) }
    val expanded = hasFocus || forceExpanded
    // Leaving the screen while focused sends no focus change, so don't let the caller think the rail still has it.
    val latestOnFocusChanged by rememberUpdatedState(onFocusChanged)
    DisposableEffect(Unit) { onDispose { latestOnFocusChanged(false) } }
    val width by animateDpAsState(if (expanded) TvDims.railExpanded else TvDims.railCollapsed, tween(180), label = "rail")
    Box(
        modifier.fillMaxHeight().width(if (expanded) TvDims.railExpanded + 160.dp else TvDims.railCollapsed + 24.dp)
            .background(if (expanded) TvColors.RailScrim else TvColors.RailScrimCollapsed),
    ) {
        Column(
            Modifier.fillMaxHeight().width(width)
                .padding(vertical = 27.dp, horizontal = FtSpacing.s + FtSpacing.xxs)
                .onFocusChanged { hasFocus = it.hasFocus; onFocusChanged(it.hasFocus) }
                .onPreviewKeyEvent { e -> e.type == KeyEventType.KeyDown && e.key == Key.DirectionRight && onRight() }
                .focusRestorer(requesters.getValue(selected))
                .focusGroup(),
            verticalArrangement = Arrangement.spacedBy(FtSpacing.xs),
        ) {
            BrandMark(expanded)
            Spacer(Modifier.weight(1f))
            TopDest.entries.forEach { dest ->
                RailItem(dest, dest == selected, expanded, { onSelect(dest) }, Modifier.focusRequester(requesters.getValue(dest)))
            }
            Spacer(Modifier.weight(1.3f))
        }
    }
}

@Composable
private fun BrandMark(expanded: Boolean) {
    Box(Modifier.padding(start = 10.dp).height(36.dp), contentAlignment = Alignment.CenterStart) {
        FtLogo(FtLogoSize.rail, wordmark = expanded)
    }
}

@Composable
private fun RailItem(dest: TopDest, selected: Boolean, expanded: Boolean, onClick: () -> Unit, modifier: Modifier) {
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().height(38.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(19.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected && !expanded) FtColors.TextPrimary.copy(alpha = 0.08f) else androidx.compose.ui.graphics.Color.Transparent,
            contentColor = if (selected) FtColors.Accent else TvColors.TextMeta,
            focusedContainerColor = TvColors.FocusFill,
            focusedContentColor = TvColors.OnFocus,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
    ) {
        Row(Modifier.fillMaxHeight().padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FtSpacing.l)) {
            Icon(dest.icon, contentDescription = dest.label, modifier = Modifier.size(18.dp))
            if (expanded) Text(dest.label, style = TvType.bodyStrong.inherit(), maxLines = 1)
        }
        if (selected && !expanded) {
            Box(Modifier.align(Alignment.CenterStart).padding(start = 2.dp).size(4.dp, 16.dp).clip(CircleShape).background(FtColors.Accent))
        }
    }
}

/**
 * A top-level screen with the menu over its left edge. The content is one focus group that remembers its focused
 * element, so Right from the menu (or choosing the section you're already in) goes back to exactly where you were.
 */
@Composable
fun RailScaffold(
    top: TopDest?,
    onOpen: (TopDest) -> Unit,
    requesters: Map<TopDest, FocusRequester>,
    onRailFocusChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val contentFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    fun enterContent(): Boolean = runCatching { contentFocus.requestFocus(FocusDirection.Enter) }.getOrDefault(false)
    Box(modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().focusRequester(contentFocus).focusRestorer().focusGroup()) { content() }
        if (top != null) {
            NavRail(
                selected = top,
                onSelect = { dest -> if (dest != top) onOpen(dest) else if (!enterContent()) focusManager.moveFocus(FocusDirection.Right) },
                requesters = requesters,
                onFocusChanged = onRailFocusChanged,
                modifier = Modifier.align(Alignment.CenterStart),
                onRight = ::enterContent,
            )
        }
    }
}
