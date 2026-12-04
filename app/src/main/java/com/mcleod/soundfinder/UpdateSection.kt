package com.mcleod.soundfinder

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** "Check for updates" controls for the About card. All network work is in [Updater]. */
@Composable
internal fun UpdateSection(installedVersion: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by Updater.state.collectAsState()

    when (val s = state) {
        Updater.State.Idle ->
            Button3D(onClick = { scope.launch { Updater.check(installedVersion) } }) { Text("Check for updates") }

        Updater.State.Checking -> Text("Checking GitHub for updates…")

        is Updater.State.UpToDate -> {
            Text("You're up to date (v${s.version}).")
            Button3D(onClick = { scope.launch { Updater.check(installedVersion) } }) { Text("Check again") }
        }

        is Updater.State.Available -> {
            Text("Version ${s.release.version} is available.", style = MaterialTheme.typography.titleSmall)
            Button3D(onClick = { scope.launch { Updater.downloadAndInstall(context, s.release) } }) {
                Text("Download and install")
            }
        }

        is Updater.State.Downloading -> {
            Text("Downloading v${s.release.version}… ${(s.progress * 100).toInt()}%")
            LinearProgressIndicator(
                progress = { s.progress },
                modifier = Modifier.fillMaxWidth().height(8.dp),
                color = OnGreen,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                strokeCap = StrokeCap.Round,
                gapSize = 0.dp,
                drawStopIndicator = {}
            )
        }

        is Updater.State.NeedsPermission -> {
            Text(
                "Android needs your OK for SoundFinder to install its own updates. Tap Allow installs, " +
                    "turn on \"Allow from this source\", come back, then tap Download and install.",
                style = MaterialTheme.typography.bodySmall
            )
            Button3D(onClick = { Updater.openInstallPermission(context) }) { Text("Allow installs") }
            Button3D(onClick = { scope.launch { Updater.downloadAndInstall(context, s.release) } }) {
                Text("Download and install")
            }
        }

        Updater.State.Installing -> Text("Verified. Waiting for Android's install confirmation…")

        is Updater.State.Failed -> {
            Text(s.message, color = MaterialTheme.colorScheme.error)
            Button3D(onClick = { scope.launch { Updater.check(installedVersion) } }) { Text("Try again") }
        }
    }

    Text(
        "SoundFinder only goes online when you tap these buttons, and only to GitHub. It asks GitHub " +
            "for the newest release; if it's newer, it downloads the APK, checks its SHA-256 " +
            "fingerprint against the one GitHub publishes, and hands it to Android, which asks you to " +
            "confirm. Android only accepts an update signed with the same key as this app. Audio is " +
            "analysed on the phone and is never recorded or sent anywhere. Updating closes the app: " +
            "open it and turn listening back ON afterwards. Your settings are kept.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Text(
        "Source code and releases: ${Updater.REPO_URL.removePrefix("https://")}",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.primary,
        textDecoration = TextDecoration.Underline,
        modifier = Modifier.clickable { openInBrowser(context, Updater.REPO_URL) }
    )
}

private fun openInBrowser(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (_: ActivityNotFoundException) {
        // No browser installed; nothing useful to do.
    }
}
