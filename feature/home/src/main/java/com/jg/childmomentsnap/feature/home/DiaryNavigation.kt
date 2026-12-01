package com.jg.childmomentsnap.feature.home

import androidx.navigation.NavHostController
import androidx.navigation.NavDestination.Companion.hasRoute
import com.jg.childmomentsnap.core.ui.component.home.HomeRoute
import com.jg.childmomentsnap.core.ui.navigation.SAVED_DIARY_DATE

internal fun NavHostController.returnToFeedAfterDiarySaved(date: String) {
    val previous = previousBackStackEntry
    if (previous?.destination?.hasRoute<HomeRoute.Feed>() == true) {
        previous.savedStateHandle[SAVED_DIARY_DATE] = date
        popBackStack()
    } else {
        navigate(HomeRoute.Feed) {
            popUpTo<HomeGraphRoute>()
            launchSingleTop = true
        }
        currentBackStackEntry?.savedStateHandle?.set(SAVED_DIARY_DATE, date)
    }
}
