package app.ultraviolet.ui.player

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.playback.NightMode
import app.ultraviolet.ui.common.ChoiceMenuItem

/** "Night mode" in the player menu and a multi-view tile's menu: ticked while on; one switch for every player. */
@Composable
fun NightModeMenuItem(onPicked: () -> Unit) {
    val on by NightMode.on.collectAsState()
    ChoiceMenuItem(stringResource(R.string.night_mode), on, icon = Icons.Filled.Bedtime, onClick = {
        NightMode.toggle()
        onPicked()
    })
}

/** The mini player's moon: night mode on (filled, accent) or off (outline), tapped to switch. */
@Composable
fun NightModeButton(tint: Color, modifier: Modifier = Modifier, size: Int = 40) {
    val on by NightMode.on.collectAsState()
    IconButton(onClick = { NightMode.toggle() }, modifier = modifier.size(size.dp)) {
        Icon(
            if (on) Icons.Filled.Bedtime else Icons.Outlined.Bedtime,
            stringResource(if (on) R.string.night_mode_on else R.string.night_mode_off),
            tint = if (on) MaterialTheme.colorScheme.primary else tint,
            modifier = Modifier.size(20.dp),
        )
    }
}
