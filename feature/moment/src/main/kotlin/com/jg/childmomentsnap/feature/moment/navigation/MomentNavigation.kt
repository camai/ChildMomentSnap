package com.jg.childmomentsnap.feature.moment.navigation

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavOptions
import androidx.navigation.compose.composable
import androidx.navigation.navigation
import androidx.navigation.toRoute
import com.jg.childmomentsnap.core.ui.component.home.HomeRoute
import com.jg.childmomentsnap.core.ui.state.CmsAppState
import com.jg.childmomentsnap.feature.moment.screen.CameraRoute
import com.jg.childmomentsnap.feature.moment.screen.RecordingRoute
import kotlinx.serialization.Serializable


@Serializable
data object MomentGraph


@Serializable
data object MomentScreenRoute


@Serializable
data class RecordingScreenRoute(
    val imageUri: String
)


const val MOMENT_GRAPH = "moment_graph"


private const val MOMENT_ROUTE = "moment_route"


fun NavHostController.navigateToMomentGraph(navOptions: NavOptions? = null) {
    this.navigate(MomentGraph, navOptions)
}


fun NavHostController.navigateToMomentGraphXML(navOptions: NavOptions? = null) {
    this.navigate(MOMENT_GRAPH, navOptions)
}


private fun NavHostController.navigateToRecording(imageUri: String) {
    // 확인 버튼을 연달아 눌러도 녹음 화면이 겹쳐 쌓이지 않게 한다.
    navigate(RecordingScreenRoute(imageUri = imageUri)) {
        launchSingleTop = true
    }
}


fun NavGraphBuilder.momentGraph(
    appState: CmsAppState,
    useCompose: Boolean = true
) {
    val navController = appState.navController

    if (useCompose) {
        // HomeRoute.Moment로 직접 연결
        composable<HomeRoute.Moment> {
            CameraRoute(
                onBackClick = {
                    navController.popBackStack()
                },
                onNavigateUp = {
                    navController.navigateUp()
                },
                onNavigateToRecording = { imageUri ->
                    navController.navigateToRecording(imageUri)
                }
            )
        }

        composable<RecordingScreenRoute> { backStackEntry ->
            val route = backStackEntry.toRoute<RecordingScreenRoute>()
            RecordingRoute(
                imageUri = route.imageUri,
                onBackClick = {
                    navController.popBackStack()
                },
                onCompleted = {
                    navController.popBackStack(HomeRoute.Moment, inclusive = true)
                }
            )
        }
    } else {
        // XML Navigation
        navigation(
            route = MOMENT_GRAPH,
            startDestination = MOMENT_ROUTE
        ) {
            composable(route = MOMENT_ROUTE) {
                CameraRoute(
                    onBackClick = {
                        navController.popBackStack()
                    },
                    onNavigateUp = {
                        navController.navigateUp()
                    },
                    onNavigateToRecording = { imageUri ->
                        navController.navigateToRecording(imageUri)
                    }
                )
            }
        }
    }
}