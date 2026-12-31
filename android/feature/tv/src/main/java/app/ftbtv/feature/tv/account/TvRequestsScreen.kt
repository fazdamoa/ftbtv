package app.ftbtv.feature.tv.account

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.Text
import app.ftbtv.core.data.repo.CatalogRepository
import app.ftbtv.core.model.Card
import app.ftbtv.core.model.Job
import app.ftbtv.core.model.JobKind
import app.ftbtv.core.model.JobStatus
import app.ftbtv.core.ui.components.FtImage
import app.ftbtv.core.ui.components.TmdbSize
import app.ftbtv.core.ui.components.portrait
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtShapes
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.vm.RequestsUiState
import app.ftbtv.feature.tv.detail.jobStatusText
import app.ftbtv.feature.tv.focus.FocusRestorer
import app.ftbtv.feature.tv.focus.rememberFocusRestorer
import app.ftbtv.feature.tv.focus.restorableFocus
import app.ftbtv.feature.tv.ui.Bar
import app.ftbtv.feature.tv.ui.MessageState
import app.ftbtv.feature.tv.ui.PanelRow
import app.ftbtv.feature.tv.ui.Skeleton
import app.ftbtv.feature.tv.ui.TvButton
import app.ftbtv.feature.tv.ui.TvDims
import app.ftbtv.feature.tv.ui.TvType
import app.ftbtv.feature.tv.ui.contentColor
import app.ftbtv.feature.tv.ui.inherit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * TV-only helper: resolves job item ids to cards (title + poster) through the cached [CatalogRepository], so the
 * Requests list can show "Dune: Part Two" instead of "m693134".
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

@Immutable
data class JobPresentation(val kind: String, val status: String, val color: Color)

fun presentJob(job: Job): JobPresentation {
    val kind = when (job.kind) {
        JobKind.Request -> "Request"
        JobKind.Play -> "Playback"
        JobKind.Follow -> "New episode (followed)"
        JobKind.Unknown -> "Job"
    }
    val color = when (job.status) {
        JobStatus.Ready -> FtColors.Success
        JobStatus.Failed -> FtColors.Error
        JobStatus.Downloading, JobStatus.Searching -> FtColors.Accent
        else -> FtColors.TextSecondary
    }
    return JobPresentation(kind, jobStatusText(job.status, job.progress, job.message), color)
}

@Composable
fun RequestsContent(
    state: RequestsUiState,
    titles: Map<String, Card>,
    onOpen: (itemId: String) -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    restorer: FocusRestorer = rememberFocusRestorer(),
) {
    LaunchedEffect(state.loading) {
        if (!state.loading) restorer.restore(state.jobs.firstOrNull()?.let { "job:${it.jobId}" } ?: "btn:refresh")
    }
    Column(modifier.fillMaxSize().background(FtColors.Background).padding(start = TvDims.contentStart, end = TvDims.safeStart, top = 27.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FtSpacing.l)) {
            Text("Requests", style = TvType.display)
            Text("Downloads you asked for and new episodes of shows you follow", Modifier.weight(1f), style = TvType.body)
            TvButton("Refresh", onRefresh, Modifier.restorableFocus(restorer, "btn:refresh"), compact = true)
        }
        Box(Modifier.fillMaxWidth().weight(1f).padding(top = FtSpacing.l)) {
            when {
                state.loading && state.jobs.isEmpty() -> Column(verticalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
                    repeat(4) { Skeleton(Modifier.fillMaxWidth().height(88.dp)) }
                }
                state.jobs.isEmpty() && state.error != null -> MessageState("Couldn't load requests", state.error, Modifier.align(Alignment.Center), isError = true)
                state.jobs.isEmpty() -> MessageState("No requests yet", "When something isn't cached, use Request on its page and it will show up here.", Modifier.align(Alignment.Center))
                else -> LazyColumn(contentPadding = PaddingValues(bottom = 48.dp), verticalArrangement = Arrangement.spacedBy(FtSpacing.xs)) {
                    items(state.jobs, key = { it.jobId }) { job ->
                        JobRow(job, titles[job.itemId], { onOpen(job.itemId) }, Modifier.restorableFocus(restorer, "job:${job.jobId}"))
                    }
                }
            }
        }
    }
}

@Composable
private fun JobRow(job: Job, card: Card?, onClick: () -> Unit, modifier: Modifier) {
    val p = presentJob(job)
    PanelRow(onClick, modifier, contentPadding = PaddingValues(FtSpacing.m)) {
        Row(horizontalArrangement = Arrangement.spacedBy(FtSpacing.l), verticalAlignment = Alignment.CenterVertically) {
            FtImage(TmdbSize.resize(card?.images?.portrait(), TmdbSize.W185), card?.title, Modifier.width(48.dp).height(72.dp).clip(FtShapes.chip))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FtSpacing.xxs)) {
                val (title, sub) = jobTitles(card, job.itemId)
                Text(title, style = TvType.bodyStrong.inherit(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(p.kind, sub).joinToString("  ·  "), style = TvType.caption.inherit(), maxLines = 1)
                if (job.status == JobStatus.Downloading && job.progress != null) Bar(job.progress!!, Modifier.width(280.dp).padding(top = FtSpacing.xs), height = 3.dp)
            }
            val focusedText = contentColor() == FtColors.OnAccent
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(if (focusedText) FtColors.OnAccent else p.color))
                Text(p.status, Modifier.width(260.dp), style = TvType.label.copy(color = if (focusedText) FtColors.OnAccent else p.color), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Episodes read better as "Severance" / "S3 · E4 · Episode 4" than as the bare episode title. */
fun jobTitles(card: Card?, itemId: String): Pair<String, String?> {
    if (card == null) return itemId to null
    if (card.kind != app.ftbtv.core.model.ItemKind.Episode) return card.title to null
    val sub = card.subtitle.orEmpty()
    val show = sub.substringAfterLast(" · ", "").ifBlank { return card.title to sub.ifBlank { null } }
    val code = sub.substringBeforeLast(" · ")
    return show to "$code · ${card.title}"
}
