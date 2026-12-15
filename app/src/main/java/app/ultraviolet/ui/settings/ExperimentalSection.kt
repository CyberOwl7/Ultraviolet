package app.ultraviolet.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.settings.PlaybackPrefs
import app.ultraviolet.twitch.playback.HttpProxy

/**
 * Settings › Experimental: everything that is there to test what Twitch accepts: the automatic integrity grab and,
 * with the twitch.tv login, the integrity token test.
 */
internal fun LazyListScope.experimentalSettings(prefs: PlaybackPrefs, vm: SettingsViewModel, webLogin: String?) {
    item {
        Text(
            stringResource(R.string.experimental_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
    item {
        SwitchRow(stringResource(R.string.auto_integrity), stringResource(R.string.auto_integrity_summary), prefs.autoIntegrity, vm::setAutoIntegrity)
    }
    if (webLogin != null) {
        item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
        item(key = "integrity-test") { IntegrityTestSection() }
    }
}

/** Settings › Playback: the stream token (with AV1 and the token proxy) and minute-watched reports, both on by default. */
internal fun LazyListScope.streamTokenSettings(prefs: PlaybackPrefs, vm: SettingsViewModel, webLogin: String?) {
    item {
        SwitchRow(stringResource(R.string.experimental_token), stringResource(R.string.experimental_token_summary), prefs.experimentalToken, vm::setExperimentalToken)
    }
    if (prefs.experimentalToken) {
        item {
            SwitchRow(stringResource(R.string.experimental_av1), stringResource(R.string.experimental_av1_summary), prefs.experimentalAv1, vm::setExperimentalAv1)
        }
        item {
            SwitchRow(stringResource(R.string.token_proxy), stringResource(R.string.token_proxy_summary), prefs.tokenProxyEnabled, vm::setTokenProxyEnabled)
        }
        if (prefs.tokenProxyEnabled) {
            item { TokenProxyFields(prefs, vm::setTokenProxy) }
        }
    }
}

/** The token proxy's address and optional login, saved together. */
@Composable
private fun TokenProxyFields(prefs: PlaybackPrefs, onSave: (String, Int?, String, String) -> Unit) {
    var host by remember(prefs.tokenProxyHost) { mutableStateOf(prefs.tokenProxyHost) }
    var port by remember(prefs.tokenProxyPort) { mutableStateOf(prefs.tokenProxyPort?.toString().orEmpty()) }
    var user by remember(prefs.tokenProxyUser) { mutableStateOf(prefs.tokenProxyUser) }
    var password by remember(prefs.tokenProxyPassword) { mutableStateOf(prefs.tokenProxyPassword) }
    val valid = HttpProxy.isValid(host, port.toIntOrNull())
    val changed = host.trim() != prefs.tokenProxyHost || port.toIntOrNull() != prefs.tokenProxyPort ||
        user.trim() != prefs.tokenProxyUser || password != prefs.tokenProxyPassword
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = host, onValueChange = { host = it }, singleLine = true, modifier = Modifier.weight(1f),
                label = { Text(stringResource(R.string.token_proxy_host)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
            OutlinedTextField(
                value = port, onValueChange = { port = it.filter(Char::isDigit).take(5) }, singleLine = true,
                modifier = Modifier.widthIn(max = 110.dp),
                label = { Text(stringResource(R.string.token_proxy_port)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
        }
        OutlinedTextField(
            value = user, onValueChange = { user = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.token_proxy_user)) },
        )
        OutlinedTextField(
            value = password, onValueChange = { password = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.token_proxy_password)) },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { onSave(host, port.toIntOrNull(), user, password) }, enabled = valid && changed) {
                Text(stringResource(R.string.save))
            }
            if (prefs.tokenProxy == null) {
                Text(
                    stringResource(R.string.token_proxy_not_set),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
