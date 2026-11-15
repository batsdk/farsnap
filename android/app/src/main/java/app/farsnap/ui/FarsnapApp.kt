package app.farsnap.ui

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.farsnap.camera.CameraScreen
import app.farsnap.remote.RemoteScreen
import app.farsnap.ui.home.HomeScreen

object Routes {
    const val HOME = "home"
    const val CAMERA = "camera"
    const val REMOTE = "remote?link={link}"

    fun remote(link: String? = null) = if (link == null) "remote" else "remote?link=${Uri.encode(link)}"
}

@Composable
fun FarsnapApp(pairingLink: String?, onPairingLinkHandled: () -> Unit, startRoute: String? = null) {
    val nav = rememberNavController()

    LaunchedEffect(Unit) {
        if (startRoute == Routes.CAMERA) nav.navigate(Routes.CAMERA)
    }

    // An opened pairing link jumps straight to the remote, which connects to it.
    LaunchedEffect(pairingLink) {
        if (pairingLink == null) return@LaunchedEffect
        nav.navigate(Routes.remote(pairingLink)) { popUpTo(Routes.HOME) }
        onPairingLinkHandled()
    }

    NavHost(navController = nav, startDestination = Routes.HOME) {
        composable(Routes.HOME) { entry ->
            HomeScreen(
                onCamera = { nav.navigateOnce(entry, Routes.CAMERA) },
                onRemote = { nav.navigateOnce(entry, Routes.remote()) },
            )
        }
        composable(Routes.CAMERA) { CameraScreen(onBack = { nav.popBackStack() }) }
        composable(
            Routes.REMOTE,
            arguments = listOf(navArgument("link") { type = NavType.StringType; nullable = true }),
        ) { entry ->
            RemoteScreen(onBack = { nav.popBackStack() }, pairingLink = entry.arguments?.getString("link"))
        }
    }
}

/** Ignores taps while a transition is running, so fast double taps can't stack two screens. */
private fun NavController.navigateOnce(from: NavBackStackEntry, route: String) {
    if (from.lifecycle.currentState == Lifecycle.State.RESUMED) navigate(route)
}
