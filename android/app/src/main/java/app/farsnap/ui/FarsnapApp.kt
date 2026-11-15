package app.farsnap.ui

import androidx.compose.runtime.Composable
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.farsnap.camera.CameraScreen
import app.farsnap.remote.RemoteScreen
import app.farsnap.ui.home.HomeScreen

object Routes {
    const val HOME = "home"
    const val CAMERA = "camera"
    const val REMOTE = "remote"
}

@Composable
fun FarsnapApp() {
    val nav = rememberNavController()
    NavHost(navController = nav, startDestination = Routes.HOME) {
        composable(Routes.HOME) { entry ->
            HomeScreen(
                onCamera = { nav.navigateOnce(entry, Routes.CAMERA) },
                onRemote = { nav.navigateOnce(entry, Routes.REMOTE) },
            )
        }
        composable(Routes.CAMERA) { CameraScreen(onBack = { nav.popBackStack() }) }
        composable(Routes.REMOTE) { RemoteScreen(onBack = { nav.popBackStack() }) }
    }
}

/** Ignores taps while a transition is running, so fast double taps can't stack two screens. */
private fun NavController.navigateOnce(from: NavBackStackEntry, route: String) {
    if (from.lifecycle.currentState == Lifecycle.State.RESUMED) navigate(route)
}
