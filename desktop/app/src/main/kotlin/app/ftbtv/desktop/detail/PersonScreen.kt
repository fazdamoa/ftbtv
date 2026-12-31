package app.ftbtv.desktop.detail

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ftbtv.core.model.Card
import app.ftbtv.core.ui.components.FtImage
import app.ftbtv.core.ui.di.ftViewModel
import app.ftbtv.core.ui.di.personViewModel
import app.ftbtv.core.ui.nav.Route
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtShapes
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType
import app.ftbtv.core.ui.vm.PagedList
import app.ftbtv.core.ui.vm.PersonFacts
import app.ftbtv.core.ui.vm.PersonUiState
import app.ftbtv.desktop.components.FtIconButton
import app.ftbtv.desktop.components.PosterGrid
import app.ftbtv.desktop.components.Skeleton
import app.ftbtv.desktop.components.ftClickable
import app.ftbtv.desktop.components.fullWidth
import app.ftbtv.desktop.components.rememberSource

/** Stateful person page (`Route.Person`): the shared PersonViewModel. */
@Composable
fun PersonScreen(route: Route.Person, onOpen: (Card) -> Unit, onBack: () -> Unit) {
    val vm = ftViewModel(key = route.personId) { personViewModel(route.personId) }
    val s by vm.state.collectAsStateWithLifecycle()
    PersonContent(s, route.name, route.image, onOpen, vm::retry, onBack)
}

/**
 * A cast member: headshot, role/age/birthplace, biography (click to expand) and their filmography as a responsive
 * poster grid (role · year under each title). [fallbackName]/[fallbackImage] come from the cast row.
 */
@Composable
fun PersonContent(
    state: PersonUiState,
    fallbackName: String?,
    fallbackImage: String?,
    onOpen: (Card) -> Unit,
    onRetry: () -> Unit,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val p = state.person
    val name = p?.name ?: fallbackName.orEmpty()
    val image = p?.image ?: fallbackImage
    var bioExpanded by rememberSaveable { mutableStateOf(false) }
    val list = PagedList(
        items = p?.credits.orEmpty(), page = 1, totalPages = 1,
        loading = p == null && state.error == null, error = if (p == null) state.error else null,
    )
    Box(modifier.fillMaxSize().background(FtColors.Background)) {
        PosterGrid(
            list = list, onOpen = onOpen, onLoadMore = {}, onRetry = onRetry,
            emptyTitle = "No titles listed", emptyMessage = null, errorTitle = "Couldn't load this person", tag = "person.grid",
        ) {
            fullWidth("person") {
                Row(Modifier.fillMaxWidth().padding(bottom = FtSpacing.s), verticalAlignment = Alignment.Top) {
                    if (onBack != null) {
                        FtIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", onBack, Modifier.testTag("person.back"), size = 40.dp, tooltip = "Back (Backspace)")
                        Spacer(Modifier.width(FtSpacing.l))
                    }
                    Box(Modifier.width(180.dp).aspectRatio(2f / 3f).clip(FtShapes.card).background(FtColors.SurfaceRaised), Alignment.Center) {
                        if (image != null) FtImage(image, name, Modifier.fillMaxSize())
                        else Text(initials(name), style = FtType.display.copy(color = FtColors.TextSecondary))
                    }
                    Spacer(Modifier.width(FtSpacing.xl))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
                        Text(
                            name, Modifier.testTag("person.name"), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = FtType.display.copy(fontSize = 34.sp, fontWeight = FontWeight.Black),
                        )
                        if (p != null) {
                            PersonFacts.role(p)?.let { Text(it, style = FtType.bodyStrong.copy(fontSize = 15.sp, color = FtColors.Accent)) }
                            listOfNotNull(PersonFacts.lifespan(p), PersonFacts.birthplace(p)).takeIf { it.isNotEmpty() }?.let {
                                Text(it.joinToString("  ·  "), style = FtType.body.copy(fontSize = 15.sp, color = FtColors.TextPrimary))
                            }
                            p.biography?.let { bio ->
                                val source = rememberSource()
                                Column(
                                    Modifier.widthIn(max = 820.dp).padding(top = FtSpacing.xs).testTag("person.bio")
                                        .ftClickable(source, onClickLabel = if (bioExpanded) "Show less" else "Read more") { bioExpanded = !bioExpanded },
                                    verticalArrangement = Arrangement.spacedBy(FtSpacing.xs),
                                ) {
                                    Text(
                                        bio, style = FtType.body.copy(fontSize = 15.sp, lineHeight = 23.sp),
                                        maxLines = if (bioExpanded) Int.MAX_VALUE else 5, overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(if (bioExpanded) "Show less" else "Read more", style = FtType.label.copy(fontSize = 13.sp, color = FtColors.Accent))
                                }
                            }
                        } else if (state.loading) {
                            Skeleton(Modifier.width(220.dp).height(18.dp))
                            Skeleton(Modifier.width(380.dp).height(18.dp))
                        }
                    }
                }
            }
            if (p != null && p.credits.isNotEmpty()) fullWidth("filmography") {
                Text("Filmography", Modifier.fillMaxWidth(), style = FtType.rowTitle.copy(fontSize = 20.sp))
            }
        }
    }
}
