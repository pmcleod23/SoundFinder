package com.mcleod.soundfinder

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * Full-screen alarm: alternates the whole screen white/black at full brightness so the phone
 * is visible across a dark room. Opened by the alarm notification's full-screen intent (screen
 * off / locked) or directly when the app is on screen. Closes itself when the alarm stops.
 */
class AlarmActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Max brightness for this window only; the phone's own setting is untouched.
        window.attributes = window.attributes.apply { screenBrightness = 1f }

        setContent {
            val playing by Alarm.playing.collectAsState()
            LaunchedEffect(playing) { if (!playing) finish() }
            BackHandler { Alarm.stop(this) }
            FlashingScreen(onFound = { Alarm.stop(this) })
        }
    }

    companion object {
        /** 400 ms per phase = 1.25 flashes/s, under the 3/s photosensitive-seizure threshold. */
        const val PHASE_MS = 400L
    }
}

@Composable
private fun FlashingScreen(onFound: () -> Unit) {
    var white by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(AlarmActivity.PHASE_MS)
            white = !white
        }
    }
    val bg = if (white) Color.White else Color.Black
    val fg = if (white) Color.Black else Color.White

    Box(
        modifier = Modifier.fillMaxSize().background(bg),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(32.dp),
            modifier = Modifier.padding(32.dp)
        ) {
            Text("Here I am!", color = fg, fontSize = 40.sp, fontWeight = FontWeight.Bold)
            Button(
                onClick = onFound,
                modifier = Modifier.fillMaxWidth().height(72.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD32F2F))
            ) { Text("I found it", fontSize = 24.sp, color = Color.White) }
        }
    }
}
