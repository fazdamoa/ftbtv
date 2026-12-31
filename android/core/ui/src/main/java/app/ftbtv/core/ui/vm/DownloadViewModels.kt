package app.ftbtv.core.ui.vm

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ftbtv.core.data.api.apiError
import app.ftbtv.core.data.downloads.DownloadEntry
import app.ftbtv.core.data.downloads.DownloadRepository
import app.ftbtv.core.data.downloads.NotEnoughSpaceException
import app.ftbtv.core.data.settings.SettingsStore
import app.ftbtv.core.model.SourceInfo
import app.ftbtv.core.player.DownloadLimits
import app.ftbtv.core.player.Downloader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
data class DownloadsUiState(
    val entries: List<DownloadEntry> = emptyList(),
    val loading: Boolean = true,
    val usedBytes: Long = 0,
    val freeBytes: Long? = null,
)

/** The Downloads screen, plus per-item badges ([byItem]) for detail pages. Sends progress made offline on start. */
class DownloadsViewModel(
    private val downloads: DownloadRepository,
    private val downloader: Downloader,
) : ViewModel() {
    val state: StateFlow<DownloadsUiState> = downloads.entries.map { list ->
        DownloadsUiState(
            entries = list.sortedByDescending { it.record.createdAtMs },
            loading = false,
            usedBytes = list.sumOf { it.status.bytes },
            freeBytes = downloads.root?.usableSpace,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DownloadsUiState())

    val byItem: StateFlow<Map<String, DownloadEntry>> = state.map { s -> s.entries.associateBy { it.record.itemId } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    init {
        viewModelScope.launch { runCatching { downloader.syncOfflineProgress() } }
    }

    fun delete(itemId: String) {
        viewModelScope.launch { downloads.remove(itemId) }
    }
}

@Immutable
data class VersionChoices(
    val loading: Boolean = false,
    val sources: List<SourceInfo> = emptyList(),
    val error: String? = null,
)

@Immutable
data class ItemDownloadUiState(
    val itemId: String,
    val entry: DownloadEntry? = null,
    val limits: DownloadLimits = DownloadLimits(),
    val wifiOnly: Boolean = true,
    /** Resolving / waiting for the server to add the release. */
    val starting: Boolean = false,
    val progressMessage: String? = null,
    val error: String? = null,
    /** "Choose a version": null until asked for. */
    val versions: VersionChoices? = null,
    /** One-shot, e.g. "Downloading The Matrix". */
    val message: String? = null,
)

/**
 * The download sheet for one movie/episode: defaults from Settings (1080p, ≤ 10 GB), changeable per download;
 * optionally a specific version from the list (limits shown as reasons on the rest).
 */
class ItemDownloadViewModel(
    private val itemId: String,
    private val downloads: DownloadRepository,
    private val downloader: Downloader,
    settings: SettingsStore,
) : ViewModel() {
    private val local = MutableStateFlow(
        ItemDownloadUiState(itemId, limits = DownloadLimits.from(settings.current), wifiOnly = settings.current.downloadWifiOnly),
    )

    val state: StateFlow<ItemDownloadUiState> = combine(local, downloads.entry(itemId)) { s, e -> s.copy(entry = e) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, local.value)

    fun setLimits(limits: DownloadLimits) {
        val versionsShown = local.value.versions != null
        local.update { it.copy(limits = limits) }
        if (versionsShown) loadVersions()
    }

    fun loadVersions() {
        val limits = local.value.limits
        local.update { it.copy(versions = VersionChoices(loading = true)) }
        viewModelScope.launch {
            try {
                val list = downloader.sources(itemId, limits)
                local.update { it.copy(versions = VersionChoices(sources = list)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                local.update { it.copy(versions = VersionChoices(error = e.apiError.userMessage)) }
            }
        }
    }

    fun hideVersions() = local.update { it.copy(versions = null) }

    /** Downloads the best release within the current limits, or [sourceId] if given. */
    fun start(sourceId: String? = null) {
        if (local.value.starting) return
        local.update { it.copy(starting = true, error = null, progressMessage = "Finding a release…") }
        viewModelScope.launch {
            try {
                val record = downloader.start(itemId, local.value.limits, sourceId, onWaiting = { job ->
                    local.update { it.copy(progressMessage = job.message ?: "Preparing…") }
                })
                local.update { it.copy(starting = false, progressMessage = null, versions = null, message = "Downloading ${record.card.title}") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: NotEnoughSpaceException) {
                local.update { it.copy(starting = false, progressMessage = null, error = e.message) }
            } catch (e: Throwable) {
                local.update { it.copy(starting = false, progressMessage = null, error = e.apiError.userMessage) }
            }
        }
    }

    fun delete() {
        viewModelScope.launch { downloads.remove(itemId) }
    }

    fun messageShown() = local.update { it.copy(message = null) }
}
