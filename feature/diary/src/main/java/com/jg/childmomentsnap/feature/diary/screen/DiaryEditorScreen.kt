package com.jg.childmomentsnap.feature.diary.screen

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.jg.childmomentsnap.core.ui.component.MomentsPrimaryButton
import com.jg.childmomentsnap.feature.diary.R
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DiaryEditorScreen(
    dateText: String,
    content: String,
    isSaving: Boolean,
    errorMessage: String?,
    hasUnsavedChanges: Boolean,
    onContentChange: (String) -> Unit,
    onSave: () -> Unit,
    onBack: () -> Unit,
    title: String = "일기 쓰기",
) {
    var showDiscardDialog by rememberSaveable { mutableStateOf(false) }
    val requestBack: () -> Unit = {
        if (!isSaving) {
            if (hasUnsavedChanges) showDiscardDialog = true else onBack()
        }
    }
    BackHandler(onBack = requestBack)

    Scaffold(
        modifier = Modifier.imePadding(),
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = requestBack, enabled = !isSaving) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.diary_back),
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = readableDiaryDate(dateText),
                style = MaterialTheme.typography.titleMedium,
            )
            OutlinedTextField(
                value = content,
                onValueChange = onContentChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .testTag("diary_content"),
                enabled = !isSaving,
                label = { Text(stringResource(R.string.diary_content_label)) },
                placeholder = { Text(stringResource(R.string.diary_content_placeholder)) },
                textStyle = MaterialTheme.typography.bodyLarge,
            )
            errorMessage?.let { message ->
                Text(
                    text = message,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            if (isSaving) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    strokeWidth = 2.dp,
                )
            }
            MomentsPrimaryButton(
                text = stringResource(if (isSaving) R.string.diary_saving else R.string.diary_save),
                onClick = onSave,
                enabled = !isSaving && content.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    if (showDiscardDialog) {
        AlertDialog(
            onDismissRequest = { showDiscardDialog = false },
            title = { Text(stringResource(R.string.diary_discard_title)) },
            text = { Text(stringResource(R.string.diary_discard_message)) },
            confirmButton = {
                TextButton(
                    enabled = !isSaving,
                    onClick = {
                        showDiscardDialog = false
                        onBack()
                    },
                ) { Text(stringResource(R.string.diary_discard)) }
            },
            dismissButton = {
                TextButton(onClick = { showDiscardDialog = false }) {
                    Text(stringResource(R.string.diary_keep_editing))
                }
            },
        )
    }
}

private fun readableDiaryDate(date: String): String = runCatching {
    LocalDate.parse(date).format(DateTimeFormatter.ofPattern("yyyy년 M월 d일 EEEE", Locale.KOREAN))
}.getOrDefault(date)
