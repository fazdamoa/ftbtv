package app.ftbtv.core.ui.vm

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ftbtv.core.data.api.apiError
import app.ftbtv.core.data.repo.CatalogRepository
import app.ftbtv.core.model.PersonDetail
import app.ftbtv.core.ui.components.Format
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@Immutable
data class PersonUiState(
    val loading: Boolean = true,
    val person: PersonDetail? = null,
    val error: String? = null,
)

/** A cast/crew member (`GET /v1/people/{id}`): bio, birth/death, filmography. */
class PersonViewModel(
    private val personId: String,
    private val catalog: CatalogRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(PersonUiState())
    val state: StateFlow<PersonUiState> = _state.asStateFlow()

    init {
        load()
    }

    fun retry() = load()

    private fun load() {
        _state.value = _state.value.copy(loading = true, error = null)
        viewModelScope.launch {
            _state.value = try {
                PersonUiState(loading = false, person = catalog.person(personId))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                PersonUiState(loading = false, error = e.apiError.userMessage)
            }
        }
    }
}

/** Display lines for a person's header, shared by the phone, TV and desktop screens. */
object PersonFacts {
    /** "Born 2 Sep 1964 · Age 62" or "2 Sep 1964 – 4 Aug 1962 · Died aged 36". */
    fun lifespan(p: PersonDetail): String? {
        val born = Format.date(p.birthday)
        val died = Format.date(p.deathday)
        return when {
            born != null && died != null -> "$born – $died" + (p.age?.let { " · Died aged $it" } ?: "")
            died != null -> "Died $died"
            born != null -> "Born $born" + (p.age?.let { " · Age $it" } ?: "")
            else -> null
        }
    }

    /** "Beirut, Lebanon". */
    fun birthplace(p: PersonDetail): String? = p.placeOfBirth?.takeIf { it.isNotBlank() }

    /** "Actor", "Director", … from TMDB's department. */
    fun role(p: PersonDetail): String? = when (p.knownFor) {
        null, "" -> null
        "Acting" -> "Actor"
        "Directing" -> "Director"
        "Writing" -> "Writer"
        "Production" -> "Producer"
        "Sound" -> "Composer"
        "Camera" -> "Cinematographer"
        "Editing" -> "Editor"
        else -> p.knownFor
    }

    /** Role, lifespan and birthplace on one line, " · " separated. */
    fun summary(p: PersonDetail): String = listOfNotNull(role(p), lifespan(p), birthplace(p)).joinToString(" · ")
}
