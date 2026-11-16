package app.farsnap.ui

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.farsnap.camera.CameraScreen
import app.farsnap.remote.RemoteScreen
import app.farsnap.ui.home.HomeScreen
import app.farsnap.ui.onboarding.Onboarding
import app.farsnap.ui.onboarding.OnboardingScreen

object Routes {
    const val ONBOARDING = "onboarding"
    const val HOME = "home"
    const val CAMERA = "camera"
    const val REMOTE = "remote?link={link}"

    fun remote(link: String? = null) = if (link == null) "remote" else "remote?link=${Uri.encode(link)}"
}

@Composable
fun FarsnapApp(pairingLink: String?, onPairingLinkHandled: () -> Unit, startRoute: String? = null) {
    val nav = rememberNavController()
    val context = LocalContext.current
    // Links and dev routes skip the intro: the user already knows where they're going.
    val start = remember {
        if (Onboarding.isDone(context) || pairingLink != null || startRoute != null) Routes.HOME else Routes.ONBOARDING
    }

    LaunchedEffect(Unit) {
        if (startRoute == Routes.CAMERA) nav.navigate(Routes.CAMERA)
    }

    // An opened pairing link jumps straight to the remote, which connects to it.
    LaunchedEffect(pairingLink) {
        if (pairingLink == null) return@LaunchedEffect
        nav.navigate(Routes.remote(pairingLink)) { popUpTo(nav.graph.findStartDestination().id) }
        onPairingLinkHandled()
    }

    NavHost(navController = nav, startDestination = start) {
        composable(Routes.ONBOARDING) {
            OnboardingScreen(onDone = {
                Onboarding.markDone(context)
                nav.navigate(Routes.HOME) { popUpTo(Routes.ONBOARDING) { inclusive = true } }
            })
        }
        composable(Routes.HOME) { entry ->
            HomeScreen(
                onCamera = { nav.navigateOnce(entry, Routes.CAMERA) },
                onRemote = { nav.navigateOnce(entry, Routes.remote()) },
            )
        }
        // A role swap replaces one role's screen with the other's; Back still goes home.
        composable(Routes.CAMERA) {
            CameraScreen(
                onBack = { nav.popBackStack() },
                onSwap = { nav.navigate(Routes.remote()) { popUpTo(Routes.CAMERA) { inclusive = true } } },
            )
        }
        composable(
            Routes.REMOTE,
            arguments = listOf(navArgument("link") { type = NavType.StringType; nullable = true }),
        ) { entry ->
            RemoteScreen(
                onBack = { nav.popBackStack() },
                onSwap = { nav.navigate(Routes.CAMERA) { popUpTo(Routes.REMOTE) { inclusive = true } } },
                pairingLink = entry.arguments?.getString("link"),
            )
        }
    }
}

/** Ignores taps while a transition is running, so fast double taps can't stack two screens. */
private fun NavController.navigateOnce(from: NavBackStackEntry, route: String) {
    if (from.lifecycle.currentState == Lifecycle.State.RESUMED) navigate(route)
}
