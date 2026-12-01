package com.jg.childmomentsnap.feature.home

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavOptions
import androidx.navigation.navigation
import com.jg.childmomentsnap.feature.diary.navigation.DiaryWriteRoute
import com.jg.childmomentsnap.feature.diary.navigation.DiaryDetailRoute
import com.jg.childmomentsnap.core.ui.component.home.HomeRoute
import com.jg.childmomentsnap.core.ui.state.CmsAppState
import com.jg.childmomentsnap.feature.feed.navigation.feedGraph
import com.jg.childmomentsnap.feature.diary.navigation.diaryGraph
import com.jg.childmomentsnap.feature.moment.navigation.momentGraph
import com.jg.childmomentsnap.feature.my.navigation.myGraph
import kotlinx.serialization.Serializable


@Serializable
data object HomeGraphRoute


fun NavGraphBuilder.homeGraph(
    cmsAppState: CmsAppState,
) {
    navigation<HomeGraphRoute>(
        startDestination = HomeRoute.Feed
    ) {
        // Feed Tab
        feedGraph(
            appState = cmsAppState,
            useCompose = true,
            onWriteDiary = { date -> cmsAppState.navController.navigate(DiaryWriteRoute(date.toString())) },
            onOpenDiary = { id -> cmsAppState.navController.navigate(DiaryDetailRoute(id)) }
        )

        // Moment Tab
        momentGraph(
            appState = cmsAppState,
            useCompose = true
        )

        // Diary destinations
        diaryGraph(
            appState = cmsAppState,
            useCompose = true,
            onDiarySaved = cmsAppState.navController::returnToFeedAfterDiarySaved
        )

        // My Tab
        myGraph(
            appState = cmsAppState,
            useCompose = true
        )
    }
}