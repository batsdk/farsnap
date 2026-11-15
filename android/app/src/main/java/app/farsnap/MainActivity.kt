package app.farsnap

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.farsnap.ui.FarsnapApp
import app.farsnap.ui.theme.FarsnapTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            FarsnapTheme {
                FarsnapApp()
            }
        }
    }
}
