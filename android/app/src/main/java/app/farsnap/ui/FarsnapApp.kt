package app.farsnap.ui

import androidx.compose.runtime.Composable
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.farsnap.ui.home.HomeScreen
import app.farsnap.ui.home.PlaceholderScreen

object Routes {
    const val HOME = "home"
    const val CAMERA = "camera"
    const val REMOTE = "remote"
}

@Composable
fun FarsnapApp() {
    val nav = rememberNavController()
    NavHost(navController = nav, startDestination = Routes.HOME) {
        composable(Routes.HOME) {
            HomeScreen(
                onCamera = { nav.navigate(Routes.CAMERA) },
                onRemote = { nav.navigate(Routes.REMOTE) },
            )
        }
        composable(Routes.CAMERA) { PlaceholderScreen("Camera", onBack = nav::popBackStack) }
        composable(Routes.REMOTE) { PlaceholderScreen("Remote", onBack = nav::popBackStack) }
    }
}
