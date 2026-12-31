package app.ftbtv.desktop.requests

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ftbtv.core.data.repo.CatalogRepository
import app.ftbtv.core.model.Card
import app.ftbtv.core.model.ItemKind
import app.ftbtv.core.model.Job
import app.ftbtv.core.model.JobKind
import app.ftbtv.core.model.JobStatus
import app.ftbtv.core.ui.components.FtImage
import app.ftbtv.core.ui.components.Format
import app.ftbtv.core.ui.components.TmdbSize
import app.ftbtv.core.ui.components.portrait
import app.ftbtv.core.ui.di.ftViewModel
import app.ftbtv.core.ui.di.requestsViewModel
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtShapes
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType
import app.ftbtv.core.ui.vm.RequestsUiState
import app.ftbtv.desktop.components.FtButton
import app.ftbtv.desktop.components.FtIcons
import app.ftbtv.desktop.components.FtScrollbarStyle
import app.ftbtv.desktop.components.Gutter
import app.ftbtv.desktop.components.MessageState
import app.ftbtv.desktop.components.ScreenHeader
import app.ftbtv.desktop.components.Skeleton
import app.ftbtv.desktop.components.focusRing
import app.ftbtv.desktop.components.ftClickable
import app.ftbtv.desktop.components.presentJob
import app.ftbtv.desktop.components.rememberHoverFocus
import app.ftbtv.desktop.components.rememberSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Resolves job item ids to cards (title + poster) through the cached [CatalogRepository], so the list can show
 * "Dune: Part Two" instead of "m693134". (Desktop copy of the TV app's helper; not in the shared VMs.)
 */
class JobTitlesViewModel(private val catalog: CatalogRepository) : ViewModel() {
    private val _titles = MutableStateFlow<Map<String, Card>>(emptyMap())
    val titles: StateFlow<Map<String, Card>> = _titles.asStateFlow()
    private val requested = HashSet<String>()

    fun ensure(ids: Collection<String>) {
        ids.filter { requested.add(it) }.forEach { id ->
            viewModelScope.launch {
                runCatching { catalog.item(id).toCard() }.onSuccess { c -> _titles.update { it + (id to c) } }
            }
        }
    }
}

@Composable
fun RequestsScreen(onOpen: (itemId: String) -> Unit) {
    val vm = ftViewModel { requestsViewModel() }
    val titlesVm = ftViewModel { JobTitlesViewModel(data.catalogRepository) }
    val s by vm.state.collectAsStateWithLifecycle()
    val titles by titlesVm.titles.collectAsStateWithLifecycle()
    LaunchedEffect(s.jobs) { titlesVm.ensure(s.jobs.map { it.itemId }) }
    RequestsContent(s, titles, onOpen = onOpen, onRefresh = vm::refresh, onRetryJob = { vm.request(it.itemId) })
}

/** Episodes read better as "Severance" / "S3 · E4 · Episode 4" than as the bare episode title. */
fun jobTitles(card: Card?, itemId: String): Pair<String, String?> {
    if (card == null) return itemId to null
    if (card.kind != ItemKind.Episode) return card.title to card.year?.toString()
    val sub = card.subtitle.orEmpty()
    val show = sub.substringAfterLast(" · ", "").ifBlank { return card.title to sub.ifBlank { null } }
    val code = sub.substringBeforeLast(" · ")
    return show to "$code · ${card.title}"
}

/** Requests: download jobs (yours and followed shows' new episodes) with live status, polled by the ViewModel. */
@Composable
fun RequestsContent(
    state: RequestsUiState,
    titles: Map<String, Card>,
    onOpen: (itemId: String) -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    onRetryJob: (Job) -> Unit = {},
) {
    Column(modifier.fillMaxSize().background(FtColors.Background).padding(top = FtSpacing.xl)) {
        ScreenHeader(
            "Requests", Modifier.padding(horizontal = Gutter).widthIn(max = 1240.dp),
            subtitle = "Downloads you asked for and new episodes of shows you follow. Updates every few seconds.",
        ) {
            FtButton("Refresh", onRefresh, Modifier.testTag("requests.refresh"), icon = Icons.Default.Refresh, compact = true)
        }
        Box(Modifier.fillMaxWidth().weight(1f).padding(top = FtSpacing.l)) {
            when {
                state.loading && state.jobs.isEmpty() -> Column(Modifier.padding(horizontal = Gutter).widthIn(max = 1240.dp), verticalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
                    repeat(5) { Skeleton(Modifier.fillMaxWidth().height(104.dp)) }
                }
                state.jobs.isEmpty() && state.error != null -> MessageState(
                    "Couldn't load requests", state.error, Modifier.align(Alignment.Center), actionLabel = "Try again", onAction = onRefresh, isError = true,
                )
                state.jobs.isEmpty() -> MessageState(
                    "No requests yet", "When something isn't cached, use Request on its page and it will show up here.",
                    Modifier.align(Alignment.Center), icon = FtIcons.Inbox,
                )
                else -> {
                    val list = rememberLazyListState()
                    LazyColumn(
                        Modifier.fillMaxSize().testTag("requests.list"),
                        state = list,
                        contentPadding = PaddingValues(start = Gutter, end = Gutter, bottom = 48.dp),
                        verticalArrangement = Arrangement.spacedBy(FtSpacing.s),
                    ) {
                        items(state.jobs, key = { it.jobId }) { job ->
                            JobRow(job, titles[job.itemId], { onOpen(job.itemId) }, { onRetryJob(job) }, Modifier.widthIn(max = 1240.dp))
                        }
                    }
                    VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(4.dp), style = FtScrollbarStyle)
                }
            }
        }
    }
}

@Composable
private fun JobRow(job: Job, card: Card?, onClick: () -> Unit, onRetry: () -> Unit, modifier: Modifier) {
    val p = presentJob(job)
    val source = rememberSource()
    val hf = rememberHoverFocus(source)
    val shape = RoundedCornerShape(12.dp)
    val bg by animateColorAsState(if (hf.active) FtColors.SurfaceHighlight else FtColors.Surface)
    Row(
        modifier.fillMaxWidth().testTag("job:${job.jobId}").clip(shape).background(bg).focusRing(hf.focused, shape)
            .ftClickable(source, onClickLabel = "Open", onClick = onClick).padding(FtSpacing.m),
        horizontalArrangement = Arrangement.spacedBy(FtSpacing.l),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FtImage(TmdbSize.resize(card?.images?.portrait(), TmdbSize.W185), card?.title, Modifier.width(54.dp).height(80.dp).clip(FtShapes.chip))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FtSpacing.xxs + 1.dp)) {
            val (title, sub) = jobTitles(card, job.itemId)
            Text(title, style = FtType.bodyStrong.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(p.kind, sub, Format.relativeDate(job.createdAt)).joinToString("  ·  "),
                style = FtType.caption.copy(fontSize = 12.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (job.status == JobStatus.Downloading && job.progress != null) {
                Bar(job.progress!!, Modifier.padding(top = FtSpacing.xs).width(320.dp))
            }
        }
        Row(Modifier.width(300.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(p.color))
            Text(p.status, Modifier.weight(1f), style = FtType.label.copy(fontSize = 13.sp, color = p.color), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (job.status == JobStatus.Failed && job.kind == JobKind.Request) {
            FtButton("Try again", onRetry, Modifier.testTag("job.retry:${job.jobId}"), compact = true)
        } else if (job.status == JobStatus.Ready) {
            FtButton("Open", onClick, compact = true)
        } else {
            Box(Modifier.width(1.dp))
        }
    }
}

@Composable
private fun Bar(progress: Float, modifier: Modifier) {
    Box(modifier.height(4.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.14f))) {
        Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(4.dp).clip(CircleShape).background(FtColors.Accent))
    }
}
