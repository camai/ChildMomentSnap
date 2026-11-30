package com.jg.childmomentsnap.apps.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.jg.childmomentsnap.apps.navigation.CmsNavHost
import com.jg.childmomentsnap.core.ui.component.bottomAppBar.CmsBottomBar
import com.jg.childmomentsnap.core.ui.component.home.HomeRoute
import com.jg.childmomentsnap.core.ui.component.dialog.WriteTypeSelectionDialog
import com.jg.childmomentsnap.core.ui.navigation.SELECTED_DIARY_DATE
import com.jg.childmomentsnap.feature.diary.navigation.DiaryWriteRoute
import java.time.LocalDate
import com.jg.childmomentsnap.core.ui.state.CmsAppState
import com.jg.childmomentsnap.core.ui.state.rememberCmsAppState

@Composable
fun CmsApp(
    modifier: Modifier = Modifier,
    appState: CmsAppState = rememberCmsAppState()
) {


    var writeDate by rememberSaveable { mutableStateOf<String?>(null) }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.BottomCenter
    ) {
        CmsNavHost(appState = appState)

        CmsBottomBar(
            navController = appState.navController,
            onFabClick = {
                writeDate = appState.navController.currentBackStackEntry
                    ?.savedStateHandle?.get<String>(SELECTED_DIARY_DATE)
                    ?: LocalDate.now().toString()
            }
        )
    }

    writeDate?.let { date ->
        WriteTypeSelectionDialog(
            date = LocalDate.parse(date),
            onDismiss = { writeDate = null },
            onTypeSelected = { useCamera ->
                writeDate = null
                if (useCamera) {
                    appState.navController.navigate(HomeRoute.Moment)
                } else {
                    appState.navController.navigate(DiaryWriteRoute(date))
                }
            }
        )
    }
}