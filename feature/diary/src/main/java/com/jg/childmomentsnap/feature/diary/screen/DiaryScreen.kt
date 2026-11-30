package com.jg.childmomentsnap.feature.diary.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jg.childmomentsnap.feature.diary.R
import com.jg.childmomentsnap.feature.diary.viewmodel.DiaryViewModel
import com.jg.childmomentsnap.feature.diary.viewmodel.DiaryWriteError

@Composable
internal fun DiaryWriteScreenRoute(
    onBack: () -> Unit,
    onSaved: (String) -> Unit,
    viewModel: DiaryViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(state.savedDate) {
        state.savedDate?.let(onSaved)
    }

    DiaryEditorScreen(
        dateText = state.date,
        content = state.content,
        isSaving = state.isSaving,
        errorMessage = when (state.error) {
            DiaryWriteError.EMPTY_CONTENT -> stringResource(R.string.diary_empty_content)
            DiaryWriteError.SAVE_FAILED -> stringResource(R.string.diary_save_failed)
            null -> null
        },
        hasUnsavedChanges = state.hasUnsavedChanges,
        onContentChange = viewModel::updateContent,
        onSave = viewModel::save,
        onBack = onBack,
    )
}
