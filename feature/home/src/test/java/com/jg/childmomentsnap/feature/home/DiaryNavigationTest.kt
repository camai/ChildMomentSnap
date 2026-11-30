package com.jg.childmomentsnap.feature.home

import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.navigation.compose.ComposeNavigator
import androidx.navigation.createGraph
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.testing.TestNavHostController
import androidx.navigation.toRoute
import com.jg.childmomentsnap.feature.diary.navigation.DiaryDetailRoute
import androidx.test.core.app.ApplicationProvider
import com.jg.childmomentsnap.core.ui.component.home.HomeRoute
import com.jg.childmomentsnap.core.ui.state.CmsAppState
import com.jg.childmomentsnap.core.ui.navigation.SAVED_DIARY_DATE
import com.jg.childmomentsnap.core.ui.navigation.SELECTED_DIARY_DATE
import com.jg.childmomentsnap.feature.diary.navigation.DiaryWriteRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DiaryNavigationTest {
    private lateinit var navController: TestNavHostController

    @Before fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        navController = TestNavHostController(context).apply {
            navigatorProvider.addNavigator(ComposeNavigator())
            setLifecycleOwner(object : LifecycleOwner {
                override val lifecycle = LifecycleRegistry(this).apply {
                    currentState = Lifecycle.State.RESUMED
                }
            })
            setViewModelStore(ViewModelStore())
            val controller = this
            graph = createGraph(startDestination = HomeGraphRoute) {
                homeGraph(CmsAppState(controller))
            }
        }
    }

    @Test fun savingFromFeedReturnsToTheSameEntryWithTheSavedDate() {
        val feed = navController.currentBackStackEntry!!
        feed.savedStateHandle[SELECTED_DIARY_DATE] = "2025-12-02"
        navController.navigate(DiaryWriteRoute("2025-12-02"))

        navController.returnToFeedAfterDiarySaved("2025-12-02")

        assertSame(feed, navController.currentBackStackEntry)
        assertEquals("2025-12-02", feed.savedStateHandle.get<String>(SAVED_DIARY_DATE))
        assertEquals("2025-12-02", feed.savedStateHandle.get<String>(SELECTED_DIARY_DATE))
    }

    @Test fun savingFromMyOpensFeedAndRemovesTheEditor() {
        navController.navigate(HomeRoute.My)
        navController.navigate(DiaryWriteRoute("2026-12-01"))

        navController.returnToFeedAfterDiarySaved("2026-12-01")

        assertTrue(navController.currentDestination!!.hasRoute<HomeRoute.Feed>())
        assertEquals("2026-12-01", navController.currentBackStackEntry!!.savedStateHandle.get<String>(SAVED_DIARY_DATE))
        assertTrue(navController.currentBackStack.value.none { it.destination.hasRoute<DiaryWriteRoute>() })
        assertTrue(navController.currentBackStack.value.none { it.destination.hasRoute<HomeRoute.My>() })
    }

    @Test fun openingDetailPassesItsIdAndReturningKeepsTheFeedEntry() {
        val feed = navController.currentBackStackEntry!!
        feed.savedStateHandle[SELECTED_DIARY_DATE] = "2025-12-02"
        navController.navigate(DiaryDetailRoute(12L))

        assertTrue(navController.currentDestination!!.hasRoute<DiaryDetailRoute>())
        assertEquals(12L, navController.currentBackStackEntry!!.toRoute<DiaryDetailRoute>().id)
        navController.popBackStack()
        assertSame(feed, navController.currentBackStackEntry)
        assertEquals("2025-12-02", feed.savedStateHandle.get<String>(SELECTED_DIARY_DATE))
    }

}
