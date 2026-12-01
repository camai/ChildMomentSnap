package com.jg.childmomentsnap.feature.diary.screen

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.jg.childmomentsnap.feature.diary.R
import com.jg.childmomentsnap.feature.diary.viewmodel.DiaryDetailLoadError
import com.jg.childmomentsnap.feature.diary.viewmodel.DiaryDetailSaveError
import com.jg.childmomentsnap.feature.diary.viewmodel.DiaryDetailUiState
import com.jg.childmomentsnap.feature.diary.viewmodel.DiaryDetailViewModel

@Composable
internal fun DiaryDetailScreenRoute(
    onBack: () -> Unit,
    onSaved: () -> Unit,
    viewModel: DiaryDetailViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val currentOnSaved by rememberUpdatedState(onSaved)
    LaunchedEffect(viewModel) { viewModel.saved.collect { currentOnSaved() } }

    val showingEditor = state.isEditing && state.diary != null && !state.isLoading && state.loadError == null
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    val requestBack: () -> Unit = {
        if (state.hasUnsavedChanges) confirmDiscard = true else onBack()
    }
    // A restored draft also needs protection if its initial database read fails.
    BackHandler(enabled = !showingEditor && state.hasUnsavedChanges) { confirmDiscard = true }
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text(stringResource(R.string.diary_detail_discard_title)) },
            text = { Text(stringResource(R.string.diary_detail_discard_message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDiscard = false
                    viewModel.cancelEditing()
                    onBack()
                }) { Text(stringResource(R.string.diary_detail_discard)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscard = false }) {
                    Text(stringResource(R.string.diary_detail_continue_editing))
                }
            }
        )
    }

    if (showingEditor) {
        DiaryEditorScreen(
            title = stringResource(R.string.diary_detail_edit_title),
            dateText = state.diary!!.date,
            content = state.content,
            isSaving = state.isSaving,
            errorMessage = state.saveError?.let { stringResource(it.messageResource()) },
            hasUnsavedChanges = state.hasUnsavedChanges,
            onContentChange = viewModel::updateContent,
            onSave = viewModel::save,
            onBack = viewModel::cancelEditing
        )
    } else {
        DiaryDetailScreen(state, requestBack, viewModel::retry, viewModel::startEditing)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DiaryDetailScreen(
    state: DiaryDetailUiState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onEdit: () -> Unit
) {
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.diary_detail_title)) },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.diary_detail_back))
                }
            }
        )
    }) { padding ->
        when {
            state.isLoading -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            state.loadError != null -> Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(stringResource(if (state.loadError == DiaryDetailLoadError.NOT_FOUND) {
                    R.string.diary_detail_not_found
                } else {
                    R.string.diary_detail_load_failed
                }))
                Button(onClick = onRetry) { Text(stringResource(R.string.diary_detail_retry)) }
            }
            state.diary != null -> Column(
                modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                Text(state.diary.date, style = MaterialTheme.typography.titleMedium)
                if (state.diary.imagePath.isNotBlank()) {
                    AsyncImage(
                        model = state.diary.imagePath,
                        contentDescription = stringResource(R.string.diary_detail_photo),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp)
                    )
                }
                Text(state.diary.content, style = MaterialTheme.typography.bodyLarge)
                Button(onClick = onEdit, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.diary_detail_edit))
                }
            }
        }
    }
}

private fun DiaryDetailSaveError.messageResource(): Int = when (this) {
    DiaryDetailSaveError.EMPTY_CONTENT -> R.string.diary_detail_empty_content
    DiaryDetailSaveError.NOT_FOUND -> R.string.diary_detail_save_not_found
    DiaryDetailSaveError.SAVE_FAILED -> R.string.diary_detail_save_failed
}
