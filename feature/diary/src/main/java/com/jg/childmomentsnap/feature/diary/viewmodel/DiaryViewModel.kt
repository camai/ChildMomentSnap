package com.jg.childmomentsnap.feature.diary.viewmodel

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jg.childmomentsnap.core.common.result.DomainResult
import com.jg.childmomentsnap.core.domain.usecase.WriteDiaryUseCase
import com.jg.childmomentsnap.core.model.Diary
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DiaryWriteUiState(
    val date: String,
    val content: String = "",
    val isSaving: Boolean = false,
    val error: DiaryWriteError? = null,
    val savedDate: String? = null,
) {
    val hasUnsavedChanges: Boolean get() = content.isNotEmpty() && savedDate == null
}

enum class DiaryWriteError { EMPTY_CONTENT, SAVE_FAILED }

@HiltViewModel
class DiaryViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val writeDiary: WriteDiaryUseCase,
) : ViewModel() {
    private val selectedDate = savedStateHandle.get<String>("date")
        ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        ?: LocalDate.now()

    private val _uiState = MutableStateFlow(
        DiaryWriteUiState(
            date = selectedDate.toString(),
            content = savedStateHandle[CONTENT_KEY] ?: "",
            savedDate = savedStateHandle[SAVED_DATE_KEY],
        )
    )
    val uiState = _uiState.asStateFlow()

    init {
        // Persist the fallback too, so an unfinished entry keeps its day after midnight.
        savedStateHandle["date"] = selectedDate.toString()
    }

    fun updateContent(content: String) {
        if (_uiState.value.isSaving || _uiState.value.savedDate != null) return
        savedStateHandle[CONTENT_KEY] = content
        _uiState.update { it.copy(content = content, error = null) }
    }

    fun save() {
        val state = _uiState.value
        if (state.isSaving || state.savedDate != null) return
        if (state.content.isBlank()) {
            _uiState.update { it.copy(error = DiaryWriteError.EMPTY_CONTENT) }
            return
        }

        // Set this before launching: two taps in the same frame cannot start two inserts.
        _uiState.update { it.copy(isSaving = true, error = null) }
        viewModelScope.launch {
            try {
                val diary = Diary(
                    date = selectedDate.atTime(LocalTime.now()).format(STORAGE_DATE_FORMAT),
                    content = state.content,
                    imagePath = "",
                    isFavorite = false,
                )
                when (val result = writeDiary(diary)) {
                    is DomainResult.Success -> {
                        if (result.data) {
                            savedStateHandle[SAVED_DATE_KEY] = state.date
                            _uiState.update { it.copy(savedDate = state.date) }
                        } else {
                            _uiState.update { it.copy(error = DiaryWriteError.SAVE_FAILED) }
                        }
                    }
                    is DomainResult.Fail -> {
                        _uiState.update { it.copy(error = DiaryWriteError.SAVE_FAILED) }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _uiState.update { it.copy(error = DiaryWriteError.SAVE_FAILED) }
            } finally {
                _uiState.update { it.copy(isSaving = false) }
            }
        }
    }

    private companion object {
        const val CONTENT_KEY = "diary_write_content"
        const val SAVED_DATE_KEY = "diary_write_saved_date"
        val STORAGE_DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    }
}
