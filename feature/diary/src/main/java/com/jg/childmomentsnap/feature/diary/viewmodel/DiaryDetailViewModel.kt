package com.jg.childmomentsnap.feature.diary.viewmodel

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jg.childmomentsnap.core.common.result.DomainResult
import com.jg.childmomentsnap.core.domain.usecase.GetDiaryByIdUseCase
import com.jg.childmomentsnap.core.domain.usecase.UpdateDiaryContentUseCase
import com.jg.childmomentsnap.core.model.Diary
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class DiaryDetailLoadError { NOT_FOUND, LOAD_FAILED }
enum class DiaryDetailSaveError { EMPTY_CONTENT, NOT_FOUND, SAVE_FAILED }

data class DiaryDetailUiState(
    val diary: Diary? = null,
    val isLoading: Boolean = false,
    val loadError: DiaryDetailLoadError? = null,
    val isEditing: Boolean = false,
    val content: String = "",
    val isSaving: Boolean = false,
    val saveError: DiaryDetailSaveError? = null
) {
    val hasUnsavedChanges: Boolean get() = isEditing && content != diary?.content
}

@HiltViewModel
class DiaryDetailViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val getDiaryByIdUseCase: GetDiaryByIdUseCase,
    private val updateDiaryContentUseCase: UpdateDiaryContentUseCase
) : ViewModel() {
    private val diaryId = savedStateHandle.get<Long>("id") ?: 0L
    private val _uiState = MutableStateFlow(DiaryDetailUiState(
        isEditing = savedStateHandle[EDITING] ?: false,
        content = savedStateHandle[DRAFT] ?: ""
    ))
    val uiState = _uiState.asStateFlow()
    private val savedEvents = Channel<Unit>(Channel.BUFFERED)
    val saved = savedEvents.receiveAsFlow()

    init { retry() }

    fun retry() {
        if (_uiState.value.isLoading || _uiState.value.isSaving) return
        _uiState.update { it.copy(isLoading = true, loadError = null) }
        viewModelScope.launch {
            try {
                when (val result = getDiaryByIdUseCase(diaryId)) {
                    is DomainResult.Success -> {
                        val diary = result.data
                        _uiState.update {
                            it.copy(
                                diary = diary,
                                loadError = if (diary == null) DiaryDetailLoadError.NOT_FOUND else null,
                                content = if (it.isEditing) it.content else diary?.content.orEmpty()
                            )
                        }
                    }
                    is DomainResult.Fail -> _uiState.update {
                        it.copy(loadError = DiaryDetailLoadError.LOAD_FAILED)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _uiState.update { it.copy(loadError = DiaryDetailLoadError.LOAD_FAILED) }
            } finally {
                _uiState.update { it.copy(isLoading = false) }
            }
        }
    }

    fun startEditing() {
        val state = _uiState.value
        val diary = state.diary ?: return
        if (state.isSaving || state.isLoading || state.isEditing) return
        savedStateHandle[EDITING] = true
        savedStateHandle[DRAFT] = diary.content
        _uiState.update { it.copy(isEditing = true, content = diary.content, saveError = null) }
    }

    fun updateContent(content: String) {
        if (!_uiState.value.isEditing || _uiState.value.isSaving) return
        savedStateHandle[DRAFT] = content
        _uiState.update { it.copy(content = content, saveError = null) }
    }

    fun cancelEditing() {
        if (_uiState.value.isSaving) return
        savedStateHandle[EDITING] = false
        savedStateHandle.remove<String>(DRAFT)
        _uiState.update {
            it.copy(isEditing = false, content = it.diary?.content.orEmpty(), saveError = null)
        }
    }

    fun save() {
        val state = _uiState.value
        val diary = state.diary ?: return
        if (!state.isEditing || state.isSaving || state.isLoading) return
        if (state.content.isBlank()) {
            _uiState.update { it.copy(saveError = DiaryDetailSaveError.EMPTY_CONTENT) }
            return
        }
        _uiState.update { it.copy(isSaving = true, saveError = null) }
        viewModelScope.launch {
            try {
                when (val result = updateDiaryContentUseCase(diary.id, state.content)) {
                    is DomainResult.Success -> if (result.data) {
                        savedStateHandle[EDITING] = false
                        savedStateHandle.remove<String>(DRAFT)
                        _uiState.update {
                            it.copy(diary = diary.copy(content = state.content), isEditing = false)
                        }
                        savedEvents.send(Unit)
                    } else {
                        _uiState.update { it.copy(saveError = DiaryDetailSaveError.NOT_FOUND) }
                    }
                    is DomainResult.Fail -> _uiState.update {
                        it.copy(saveError = DiaryDetailSaveError.SAVE_FAILED)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _uiState.update { it.copy(saveError = DiaryDetailSaveError.SAVE_FAILED) }
            } finally {
                _uiState.update { it.copy(isSaving = false) }
            }
        }
    }

    private companion object {
        const val EDITING = "diary_detail_editing"
        const val DRAFT = "diary_detail_draft"
    }
}
