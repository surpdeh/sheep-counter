package io.github.surpdeh.sheepcounter.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.surpdeh.sheepcounter.app.ui.SheepCounterTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SheepCounterTheme {
                val detection = viewModel<LiveDetection>()
                SheepCounterApp(detection.count) { message, actions -> LiveCountingScreen(detection, message, actions) }
            }
        }
    }
}
