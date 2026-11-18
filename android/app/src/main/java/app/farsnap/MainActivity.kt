package app.farsnap

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.farsnap.ui.FarsnapApp
import app.farsnap.ui.theme.FarsnapTheme
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

const val EXTRA_ROUTE = "app.farsnap.route"

class MainActivity : ComponentActivity() {
    /** farsnap://pair link that opened the app (QR scanned by the system camera, or `make pair`). */
    private val pairingLink = MutableStateFlow<String?>(null)

    /** Screen to open on launch, e.g. `make camera` passes "camera". */
    private var startRoute: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) fadeOutSplash()
        if (savedInstanceState == null) {
            pairingLink.value = intent?.dataString
            startRoute = intent?.getStringExtra(EXTRA_ROUTE)
            File(cacheDir, "pairing-uri.txt").delete() // Stale after a kill or reinstall; the camera rewrites it.
        }
        setContent {
            val link by pairingLink.collectAsStateWithLifecycle()
            FarsnapTheme {
                FarsnapApp(pairingLink = link, onPairingLinkHandled = { pairingLink.value = null }, startRoute = startRoute)
            }
        }
    }

    /** Lets the splash icon finish its snap, then lifts the cover off instead of cutting to the app. */
    @RequiresApi(Build.VERSION_CODES.S)
    private fun fadeOutSplash() {
        splashScreen.setOnExitAnimationListener { splash ->
            val duration = splash.iconAnimationDuration?.toMillis() ?: 0
            val start = splash.iconAnimationStart?.toEpochMilli() ?: 0
            val wait = (start + duration - System.currentTimeMillis()).coerceIn(0, duration)
            // The animated icon sits in its own surface, so it needs fading separately from the cover.
            splash.iconView?.animate()?.setStartDelay(wait)?.setDuration(200)?.alpha(0f)?.scaleX(1.15f)?.scaleY(1.15f)?.start()
            splash.animate()
                .setStartDelay(wait)
                .setDuration(260)
                .alpha(0f)
                .withEndAction { splash.remove() }
                .start()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.dataString?.let { pairingLink.value = it }
    }
}
