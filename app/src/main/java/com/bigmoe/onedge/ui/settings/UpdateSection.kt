package com.bigmoe.onedge.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.bigmoe.onedge.i18n.tr
import com.bigmoe.onedge.update.UpdateChecker
import com.bigmoe.onedge.update.UpdateResult

/** The installed versionName, or "" when it cannot be read. */
internal fun installedVersion(context: Context): String = try {
    context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
} catch (_: Exception) {
    ""
}

/**
 * "Check for updates": one request to GitHub per tap (no background polling), the result as text, and a Download button
 * that opens the release's APK (or its page) in the browser. Taken from the owner's fork "BigMoeOnEdge snap".
 */
@Composable
internal fun UpdateSection(viewModel: SettingsViewModel) {
    val context = LocalContext.current
    val state by viewModel.updateState.collectAsState()
    val installed = remember { installedVersion(context) }

    Text(tr("Installed version: {0}", installed.ifEmpty { "?" }), style = MaterialTheme.typography.bodyLarge)
    Hint(tr("Asks GitHub once for the latest release of hamodexd217/BigMoeOnEdge-plus when you tap the button; nothing is checked in the background and nothing is installed automatically. This feature was taken from the project owner's fork of BigMoeOnEdge, \"BigMoeOnEdge snap\"."))
    Spacer(Modifier.height(8.dp))
    val checking = state is UpdateUiState.Checking
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            enabled = !checking,
            onClick = { viewModel.checkForUpdates(UpdateChecker(installedVersionProvider = { installed })) }
        ) { Text(if (checking) tr("Checking…") else tr("Check for updates")) }
        val release = ((state as? UpdateUiState.Done)?.result as? UpdateResult.Available)?.release
        if (release != null) {
            Button(onClick = { openUrl(context, release.downloadUrl) }) { Text(tr("Download")) }
        }
    }
    val result = (state as? UpdateUiState.Done)?.result
    if (result != null) {
        Spacer(Modifier.height(4.dp))
        Column {
            Text(updateMessage(result), style = MaterialTheme.typography.bodyMedium)
            if (result is UpdateResult.Available && result.release.apkUrl == null) {
                Hint(tr("This release has no APK file attached; Download opens its page."))
            }
        }
    }
}

/** The line shown under the button for each outcome (pure, so it is easy to check). */
internal fun updateMessage(result: UpdateResult): String = when (result) {
    is UpdateResult.UpToDate -> tr("You have the latest version ({0}).", result.installed)
    is UpdateResult.Available -> tr("Update available: {0} (installed: {1}).", result.release.tag, result.installed)
    UpdateResult.NoRelease -> tr("No release has been published yet.")
    UpdateResult.RateLimited -> tr("GitHub's request limit was reached. Try again later.")
    UpdateResult.Offline -> tr("No internet connection.")
    is UpdateResult.Failed -> tr("Could not check for updates ({0}).", result.detail)
}

private fun openUrl(context: Context, url: String) {
    if (!url.startsWith("https://")) return
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {
        // no browser installed: nothing to open
    }
}
