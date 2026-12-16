package com.jg.childmomentsnap.feature.home.journal

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.jg.childmomentsnap.core.ui.component.home.MomentsArt
import com.jg.childmomentsnap.core.ui.component.home.MomentsIcon
import com.jg.childmomentsnap.core.ui.component.home.MomentsPanes
import com.jg.childmomentsnap.core.ui.component.home.MomentsShell
import com.jg.childmomentsnap.core.ui.component.home.isMomentsWide
import com.jg.childmomentsnap.core.ui.component.home.MomentsTab
import com.jg.childmomentsnap.feature.home.album.AlbumScreen
import com.jg.childmomentsnap.feature.home.family.FamilyScreen
import com.jg.childmomentsnap.feature.home.family.LocalPublicSite
import com.jg.childmomentsnap.feature.home.family.PrivacyNotice

@Composable
fun MomentsHome(modifier: Modifier = Modifier, publicSite: String = "") {
    CompositionLocalProvider(LocalPublicSite provides publicSite) {
        JournalHost(hiltViewModel(), modifier)
    }
}

@Composable
internal fun JournalHost(vm: JournalViewModel, modifier: Modifier = Modifier) {
    val owner = LocalLifecycleOwner.current
    val notices = remember { SnackbarHostState() }
    val lists = rememberSaveableStateHolder()
    DisposableEffect(owner, vm) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> vm.resume()
                Lifecycle.Event.ON_STOP -> vm.background()
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(vm) { vm.messages.collect { notices.showSnackbar(it) } }
    val journal = vm.journal
    val editor = vm.editor
    val detail = vm.detail
    val account = vm.accountOverlay
    LaunchedEffect(vm.selected, account, detail, editor?.saveId) { notices.currentSnackbarData?.dismiss() }
    val welcome = vm.welcome && vm.selected != MomentsTab.FAMILY
    val fullPage = welcome || (detail != null && !isMomentsWide()) ||
        editor != null || account || !vm.loaded || vm.loadError
    BackHandler(enabled = account || editor != null || detail != null || vm.selected != MomentsTab.DIARY) {
        when {
            account -> vm.accountOverlay = false
            editor != null -> vm.closeEditor()
            detail != null -> vm.detail = null
            else -> vm.selected = MomentsTab.DIARY
        }
    }
    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize()) {
            MomentsShell(
                selected = if (fullPage) null else vm.selected,
                canWrite = journal.family.canWrite,
                onSelect = { vm.detail = null; vm.selected = it },
                onWrite = { vm.start() }
            ) {
                when {
                    vm.loadError -> CenterMessage("기존 일기를 열 수 없어요. 기록을 지우지 않고 다시 시도할게요.",
                        "다시 열기", vm::observe)
                    !vm.loaded -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
                    account -> Column {
                        BackTitle(if (editor == null) "돌아가기" else "작성하던 일기로 돌아가기") {
                            vm.accountOverlay = false
                        }
                        FamilyTab(vm)
                    }
                    editor != null -> EditorScreen(vm, editor)
                    welcome -> WelcomeScreen(vm.busy, vm::addChild) { vm.accountOverlay = true }
                    vm.selected == MomentsTab.FAMILY -> FamilyTab(vm)
                    else -> MomentsPanes(
                        showDetail = detail != null,
                        list = {
                            if (vm.selected == MomentsTab.MONTH) {
                                lists.SaveableStateProvider("album") {
                                    AlbumScreen(
                                        entries = journal.entries, children = journal.filters,
                                        month = vm.month, selectedChildId = vm.childId,
                                        onSelectChild = { vm.childId = it; vm.detail = null },
                                        onMonth = { vm.month = it; vm.detail = null },
                                        onOpen = { vm.detail = it }, onHidden = vm::hidden,
                                        photo = { entry, layout -> DiaryImage(entry.photo, vm::photo, layout) }
                                    )
                                }
                            } else lists.SaveableStateProvider("journal") { JournalFeed(vm) }
                        },
                        detail = {
                            val entry = (journal.entries + journal.undated).find {
                                it.key == detail && (vm.selected != MomentsTab.MONTH || !it.hidden)
                            }
                            if (entry == null) {
                                CenterMessage("지금은 이 일기를 볼 수 없어요.", "목록으로") { vm.detail = null }
                            } else key(entry.key) { DetailScreen(entry, vm) }
                        }
                    )
                }
            }
            // 저장 버튼과 하단 탐색, 기록하기가 안내에 가려지지 않게 한다.
            val clearance = when {
                editor != null -> 98.dp
                fullPage -> 20.dp
                vm.selected == MomentsTab.DIARY -> 172.dp
                else -> 98.dp
            }
            SnackbarHost(notices, Modifier.align(Alignment.BottomCenter).imePadding().padding(bottom = clearance))
        }
    }
}

@Composable
private fun FamilyTab(vm: JournalViewModel) {
    val shown = vm.journal.family
    key(shown.userId, shown.familyId, shown.scopeVersion, shown.role) {
        FamilyScreen(
            state = shown, localChildren = vm.journal.localChildren, draft = vm.quota, busy = vm.busy,
            onAction = { vm.family(it, shown) }, onAddLocalChild = vm::addChild, onRevoke = vm::revoke
        )
    }
}

@Composable
internal fun BackTitle(text: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "뒤로 가기") }
        Text(text, style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
internal fun CenterMessage(text: String, label: String, onAction: () -> Unit) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(text, textAlign = TextAlign.Center)
            Button(onClick = onAction) { Text(label) }
        }
    }
}

@Composable
internal fun WelcomeScreen(busy: Boolean, add: (String) -> Unit, family: () -> Unit) {
    var name by remember { mutableStateOf("") }
    Box(Modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 480.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Brand()
            MomentsIcon(MomentsArt.DIARY, Modifier.size(92.dp))
            Text("누구의 하루를 남길까요?", style = MaterialTheme.typography.headlineSmall)
            Text("성인 보호자가 쓰는 가족 일기예요. 아이 별명 하나로 시작하고 나중에 더 추가할 수 있어요.")
            OutlinedTextField(
                value = name, onValueChange = { name = it.take(40) }, singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("child_name"), label = { Text("아이 별명") },
                placeholder = { Text("예를 들면, 하루") }
            )
            Button(onClick = { add(name) }, enabled = !busy && name.isNotBlank(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("내 기기에서 시작하기") }
            Text(
                "나만 보는 일기는 이 기기에만 남아요. 앱을 지우거나 기기를 잃으면 복구할 수 없어요.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedButton(onClick = family, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                MomentsIcon(MomentsArt.FAMILY)
                Spacer(Modifier.width(8.dp))
                Text("가족 초대를 받았어요")
            }
            PrivacyNotice()
        }
    }
}
