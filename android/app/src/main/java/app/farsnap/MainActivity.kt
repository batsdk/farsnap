package app.farsnap

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.farsnap.ui.FarsnapApp
import app.farsnap.ui.theme.FarsnapTheme
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    /** farsnap://pair link that opened the app (QR scanned by the system camera, or `make pair`). */
    private val pairingLink = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) pairingLink.value = intent?.dataString
        setContent {
            val link by pairingLink.collectAsStateWithLifecycle()
            FarsnapTheme {
                FarsnapApp(pairingLink = link, onPairingLinkHandled = { pairingLink.value = null })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.dataString?.let { pairingLink.value = it }
    }
}
