package app.ftbtv.feature.mobile.detail

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.ftbtv.core.model.Card
import app.ftbtv.core.ui.components.FtImage
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtShapes
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType
import app.ftbtv.core.ui.vm.PersonFacts
import app.ftbtv.core.ui.vm.PersonUiState
import app.ftbtv.feature.mobile.ui.ErrorState
import app.ftbtv.feature.mobile.ui.PosterCard
import app.ftbtv.feature.mobile.ui.Skeleton

class PersonActions(
    val onBack: () -> Unit = {},
    val onOpen: (Card) -> Unit = {},
    val onRetry: () -> Unit = {},
)

/**
 * A cast member's page: headshot, role/age/birthplace, biography (tap to expand) and their filmography as a
 * poster grid. [fallbackName]/[fallbackImage] come from the cast row so the header shows while loading.
 */
@Composable
fun PersonContent(
    state: PersonUiState,
    fallbackName: String?,
    fallbackImage: String?,
    actions: PersonActions,
    bioExpandedInitially: Boolean = false,
) {
    val p = state.person
    val name = p?.name ?: fallbackName.orEmpty()
    val image = p?.image ?: fallbackImage
    var bioExpanded by rememberSaveable { mutableStateOf(bioExpandedInitially) }
    val full = GridItemSpan(3)
    Column(Modifier.fillMaxSize().background(FtColors.Background)) {
        Spacer(Modifier.windowInsetsTopHeight(WindowInsets.statusBars))
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = FtSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = actions.onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = FtColors.TextPrimary) }
        }
        LazyVerticalGrid(
            GridCells.Fixed(3),
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = FtSpacing.l, end = FtSpacing.l, bottom = FtSpacing.xxl),
            horizontalArrangement = Arrangement.spacedBy(FtSpacing.s + 2.dp),
            verticalArrangement = Arrangement.spacedBy(FtSpacing.l),
        ) {
            item("header", span = { full }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.width(112.dp).aspectRatio(2f / 3f).clip(FtShapes.card).background(FtColors.SurfaceRaised),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (image != null) FtImage(image, name, Modifier.fillMaxSize())
                        else Icon(Icons.Rounded.Person, null, Modifier.size(48.dp), tint = FtColors.TextTertiary)
                    }
                    Spacer(Modifier.width(FtSpacing.l))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FtSpacing.xs)) {
                        Text(name, style = FtType.headline)
                        if (p != null) {
                            PersonFacts.role(p)?.let { Text(it, style = FtType.bodyStrong.copy(color = FtColors.Accent)) }
                            PersonFacts.lifespan(p)?.let { Text(it, style = FtType.body) }
                            PersonFacts.birthplace(p)?.let { Text(it, style = FtType.body) }
                        } else if (state.loading) {
                            Skeleton(Modifier.fillMaxWidth(0.5f).height(14.dp))
                            Skeleton(Modifier.fillMaxWidth(0.7f).height(14.dp))
                        }
                    }
                }
            }
            when {
                p == null && state.error != null -> item("error", span = { full }) { ErrorState(state.error!!, actions.onRetry) }
                p == null -> items(6, span = { if (it == 0) full else GridItemSpan(1) }) {
                    if (it == 0) Skeleton(Modifier.fillMaxWidth().height(80.dp)) else Skeleton(Modifier.fillMaxWidth().aspectRatio(2f / 3f))
                }
                else -> {
                    p.biography?.let { bio ->
                        item("bio", span = { full }) {
                            Column(
                                Modifier.clip(FtShapes.card).clickable { bioExpanded = !bioExpanded }.animateContentSize(),
                                verticalArrangement = Arrangement.spacedBy(FtSpacing.xs),
                            ) {
                                Text(
                                    bio, style = FtType.body,
                                    maxLines = if (bioExpanded) Int.MAX_VALUE else 5, overflow = TextOverflow.Ellipsis,
                                )
                                if (!bioExpanded) Text("More", style = FtType.label.copy(color = FtColors.Accent))
                            }
                        }
                    }
                    if (p.credits.isNotEmpty()) {
                        item("filmographyHeader", span = { full }) {
                            Text("Filmography", Modifier.padding(top = FtSpacing.s), style = FtType.rowTitle)
                        }
                        items(p.credits, key = { it.id }) { c ->
                            PosterCard(c, { actions.onOpen(c) }, width = null, caption = c.subtitle)
                        }
                    }
                }
            }
            item("navBar", span = { full }) { Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars)) }
        }
    }
}
