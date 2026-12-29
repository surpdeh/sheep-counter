package io.github.surpdeh.sheepcounter.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.surpdeh.sheepcounter.app.ui.SheepCounterTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SheepCounterTheme {
                val detection = viewModel<LiveDetection>()
                val recording by detection.recorder.state.collectAsState()
                SheepCounterApp(detection.count, recording is RecordingState.Idle) { message, hasVideo, actions ->
                    LiveCountingScreen(detection, message, hasVideo, actions)
                }
            }
        }
    }
}
