package app.ultraviolet.ui.common

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import app.ultraviolet.R

const val COMMUNITY_TWITCH_URL = "https://www.twitch.tv/shorkseven"
const val COMMUNITY_DISCORD_URL = "https://discord.com/invite/6xb8RAQ"

/** A quiet line pointing to the community and the developer: "Requests or issues? Visit … on Twitch or Discord!" */
@Composable
fun CommunityNote(modifier: Modifier = Modifier) {
    val linkStyle = TextLinkStyles(SpanStyle(color = MaterialTheme.colorScheme.primary))
    val twitch = stringResource(R.string.community_twitch)
    val discord = stringResource(R.string.community_discord)
    val text = buildAnnotatedString {
        append(stringResource(R.string.community_lead))
        append(' ')
        withLink(LinkAnnotation.Url(COMMUNITY_TWITCH_URL, linkStyle)) { append(twitch) }
        append(stringResource(R.string.community_or))
        withLink(LinkAnnotation.Url(COMMUNITY_DISCORD_URL, linkStyle)) { append(discord) }
        append('!')
    }
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(horizontal = 16.dp, vertical = 6.dp),
    )
}
