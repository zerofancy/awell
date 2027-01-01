package top.ntutn.awall.ui

import android.app.Activity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import top.ntutn.awall.BuildConfig
import top.ntutn.awall.R
import top.ntutn.awall.update.AppUpdateViewModel
import top.ntutn.updater.compose.AndroidUpdateHost
import top.ntutn.updater.compose.DownloadStrings
import top.ntutn.updater.compose.UpdateStrings
import top.ntutn.updater.compose.UpdateUiState

@Composable
internal fun AppUpdateSection(updates: AppUpdateViewModel, activity: Activity, foreground: Boolean) {
    val controller = if (updates.enabled) updates.controller else null
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.app_version, BuildConfig.VERSION_NAME),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (updates.enabled && controller == null) {
                Text(
                    text = stringResource(R.string.update_unsupported),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (controller != null) {
            val state by controller.state.collectAsState()
            TextButton(
                onClick = { controller.check() },
                enabled = foreground && state !is UpdateUiState.Checking,
            ) {
                Text(stringResource(R.string.check_for_update))
            }
        }
    }
    if (controller != null) {
        AndroidUpdateHost(
            controller = controller,
            activity = activity,
            foreground = foreground,
            strings = UpdateStrings.Chinese,
            downloadStrings = DownloadStrings.Chinese.copy(saveHint = stringResource(R.string.update_download_save_hint)),
        )
    }
}
