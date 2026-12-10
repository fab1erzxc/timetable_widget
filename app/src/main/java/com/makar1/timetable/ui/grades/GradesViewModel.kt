package com.makar1.timetable.ui.grades

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.makar1.timetable.data.ApiException
import com.makar1.timetable.data.AppPrefs
import com.makar1.timetable.data.FinalApi
import com.makar1.timetable.data.FinalCredentialsStore
import com.makar1.timetable.data.FinalGradesClient
import com.makar1.timetable.data.FinalGradesParser
import com.makar1.timetable.data.FinalGradesSnapshot
import com.makar1.timetable.data.GradesCacheStore
import com.makar1.timetable.data.InMemoryGradesCacheStore
import com.makar1.timetable.data.PrefsFinalCredentialsStore
import com.makar1.timetable.data.PrefsGradesCacheStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class GradesUiState(
    val hasCredentials: Boolean = false,
    val studentLogin: String = "",
    val isLoading: Boolean = false,
    val snapshot: FinalGradesSnapshot? = null,
    val errorMessage: String? = null,
    val isPaymentError: Boolean = false
)

/**
 * Holds UI state and loading/caching logic for the Final SIS Grades tab.
 */
class GradesViewModel(
    private val gradesClient: FinalGradesClient,
    private val credentialsStore: FinalCredentialsStore,
    private val cacheStore: GradesCacheStore = InMemoryGradesCacheStore(),
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
    private val coroutineScope: CoroutineScope? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : ViewModel() {

    private val scope: CoroutineScope
        get() = coroutineScope ?: viewModelScope

    private val _uiState = MutableStateFlow(buildInitialState())
    val uiState: StateFlow<GradesUiState> = _uiState.asStateFlow()

    private var refreshJob: Job? = null
    private var refreshToken = 0L

    fun reload() {
        val hasCreds = credentialsStore.hasCredentials()
        val login = credentialsStore.finalStudent
        if (!hasCreds) {
            refreshToken++
            refreshJob?.cancel()
            cacheStore.clear()
            _uiState.value = GradesUiState(hasCredentials = false, studentLogin = login)
            return
        }
        val current = _uiState.value
        val studentChanged = current.studentLogin.isNotBlank() && current.studentLogin != login
        if (studentChanged) {
            refreshToken++
            refreshJob?.cancel()
            cacheStore.clear()
            _uiState.value = GradesUiState(hasCredentials = true, studentLogin = login)
            return
        }
        val cached = cacheStore.load()
        _uiState.update { state ->
            state.copy(
                hasCredentials = true,
                studentLogin = login,
                snapshot = state.snapshot ?: cached
            )
        }
    }

    fun refreshIfNeeded() {
        val state = _uiState.value
        if (state.hasCredentials && state.snapshot == null && !state.isLoading && state.errorMessage == null) {
            refresh()
        }
    }

    fun refresh() {
        val hasCreds = credentialsStore.hasCredentials()
        val student = credentialsStore.finalStudent
        val password = credentialsStore.finalPassword
        if (!hasCreds) {
            _uiState.update {
                it.copy(
                    hasCredentials = false,
                    studentLogin = student,
                    isLoading = false,
                    errorMessage = null,
                    isPaymentError = false
                )
            }
            return
        }

        val token = ++refreshToken
        refreshJob?.cancel()
        _uiState.update {
            it.copy(
                hasCredentials = true,
                studentLogin = student,
                isLoading = true,
                errorMessage = null,
                isPaymentError = false
            )
        }

        refreshJob = scope.launch {
            try {
                val loaded = withContext(ioDispatcher) {
                    gradesClient.fetchGrades(student, password)
                }
                if (token != refreshToken) return@launch
                val stamped = if (loaded.updatedAt > 0L) loaded else loaded.copy(updatedAt = clockMillis())
                cacheStore.save(stamped)
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        snapshot = stamped,
                        errorMessage = null,
                        isPaymentError = false
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiException) {
                if (token != refreshToken) return@launch
                val paymentError = e.code == FinalGradesParser.CODE_PAYMENT_REQUIRED
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = e.message,
                        isPaymentError = paymentError
                    )
                }
            } catch (e: Exception) {
                if (token != refreshToken) return@launch
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = e.message ?: "Не удалось загрузить оценки",
                        isPaymentError = false
                    )
                }
            }
        }
    }

    private fun buildInitialState(): GradesUiState {
        val hasCreds = credentialsStore.hasCredentials()
        val login = credentialsStore.finalStudent
        val cached = if (hasCreds) cacheStore.load() else null
        return GradesUiState(
            hasCredentials = hasCreds,
            studentLogin = login,
            snapshot = cached
        )
    }

    companion object {
        fun factory(context: Context): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                val app = context.applicationContext
                return GradesViewModel(
                    gradesClient = FinalApi(),
                    credentialsStore = PrefsFinalCredentialsStore(app),
                    cacheStore = PrefsGradesCacheStore(AppPrefs(app))
                ) as T
            }
        }
    }
}
