package app.ftbtv.feature.tv.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.ftbtv.core.model.Card
import app.ftbtv.core.ui.components.FtImage
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtShapes
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.vm.PagedList
import app.ftbtv.core.ui.vm.PersonFacts
import app.ftbtv.core.ui.vm.PersonUiState
import app.ftbtv.feature.tv.browse.PosterGrid
import app.ftbtv.feature.tv.browse.fullWidth
import app.ftbtv.feature.tv.focus.FocusKeys
import app.ftbtv.feature.tv.focus.FocusRestorer
import app.ftbtv.feature.tv.focus.rememberFocusRestorer
import app.ftbtv.feature.tv.focus.restorableFocus
import app.ftbtv.feature.tv.ui.Skeleton
import app.ftbtv.feature.tv.ui.TvType

/**
 * A cast member's page: headshot, role/age/birthplace and biography (OK on it expands it) above their
 * filmography as a poster grid (role · year under each poster). [fallbackName]/[fallbackImage] come from the cast
 * row so the header shows while loading. Focus starts on the first title.
 */
@Composable
fun TvPersonContent(
    state: PersonUiState,
    fallbackName: String?,
    fallbackImage: String?,
    onOpen: (Card) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    restorer: FocusRestorer = rememberFocusRestorer(),
    bioExpandedInitially: Boolean = false,
) {
    val p = state.person
    val name = p?.name ?: fallbackName.orEmpty()
    val image = p?.image ?: fallbackImage
    var bioExpanded by rememberSaveable { mutableStateOf(bioExpandedInitially) }
    val list = PagedList(
        items = p?.credits.orEmpty(), page = 1, totalPages = 1,
        loading = p == null && state.error == null, error = if (p == null) state.error else null,
    )
    val first = p?.credits?.firstOrNull()?.let { FocusKeys.grid(it.id) } ?: if (p?.biography != null) BIO_KEY else null
    LaunchedEffect(first) { if (first != null) restorer.restore(first) }

    Box(modifier.fillMaxSize().background(FtColors.Background)) {
        PosterGrid(
            list = list, restorer = restorer, onOpen = onOpen, onLoadMore = {}, onRetry = onRetry,
            emptyTitle = "No titles listed", caption = { it.subtitle },
        ) {
            fullWidth("person") {
                Row(Modifier.fillMaxWidth().padding(bottom = FtSpacing.s), verticalAlignment = Alignment.Top) {
                    Box(Modifier.width(150.dp).aspectRatio(2f / 3f).clip(FtShapes.card).background(FtColors.SurfaceRaised), Alignment.Center) {
                        if (image != null) FtImage(image, name, Modifier.fillMaxSize())
                        else Text(initials(name), style = TvType.display.copy(color = FtColors.TextSecondary))
                    }
                    Spacer(Modifier.width(FtSpacing.xl))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FtSpacing.xs)) {
                        Text(name, style = TvType.display, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (p != null) {
                            PersonFacts.role(p)?.let { Text(it, style = TvType.bodyStrong.copy(color = FtColors.Accent)) }
                            listOfNotNull(PersonFacts.lifespan(p), PersonFacts.birthplace(p)).takeIf { it.isNotEmpty() }?.let {
                                Text(it.joinToString("  ·  "), style = TvType.meta)
                            }
                            p.biography?.let { bio ->
                                Surface(
                                    onClick = { bioExpanded = !bioExpanded },
                                    modifier = Modifier.padding(top = FtSpacing.s).offset(x = -FtSpacing.s).widthIn(max = 760.dp).restorableFocus(restorer, BIO_KEY),
                                    shape = ClickableSurfaceDefaults.shape(FtShapes.card),
                                    colors = ClickableSurfaceDefaults.colors(
                                        containerColor = FtColors.Background,
                                        focusedContainerColor = FtColors.SurfaceRaised,
                                        pressedContainerColor = FtColors.SurfaceRaised,
                                    ),
                                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                                ) {
                                    Text(
                                        bio, Modifier.padding(horizontal = FtSpacing.s, vertical = FtSpacing.xs),
                                        style = TvType.body, maxLines = if (bioExpanded) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        } else if (state.loading) {
                            Skeleton(Modifier.width(240.dp).height(18.dp))
                            Skeleton(Modifier.width(420.dp).height(18.dp))
                        }
                    }
                }
            }
            if (p != null && p.credits.isNotEmpty()) fullWidth("filmography") {
                Text("Filmography", Modifier.fillMaxWidth(), style = TvType.rowTitle)
            }
        }
    }
}

private const val BIO_KEY = "btn:bio"
