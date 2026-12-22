package app.ultraviolet.ui.home

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.NotificationAdd
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.channels.FollowedCategory
import app.ultraviolet.channels.rememberFollowedCategories
import app.ultraviolet.notify.StreamAlerts
import app.ultraviolet.ui.common.SectionTitle
import app.ultraviolet.ui.nav.LocalAppActions
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** The categories followed in the app. */
@Composable
internal fun followedCategoryList(): List<FollowedCategory> =
    rememberFollowedCategories().followedCategories().list.collectAsStateWithLifecycle(emptyList()).value

/** Following: the followed categories ([list]) as a row of chips; a tap opens the category. */
@Composable
internal fun FollowedCategoriesRow(list: List<FollowedCategory>, modifier: Modifier = Modifier) {
    val actions = LocalAppActions.current
    Column(modifier) {
        SectionTitle(stringResource(R.string.followed_categories_title))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            list.forEach { c ->
                AssistChip(onClick = { actions.openCategory(c.id, c.name) }, label = { Text(c.name) })
            }
        }
    }
}

/** The category screen's top bar: follow (pin to Following) and the category alert (StreamAlerts). */
@Composable
fun FollowCategoryActions(id: String, name: String) {
    val deps = rememberFollowedCategories()
    val scope = rememberCoroutineScope()
    val list by deps.followedCategories().list.collectAsStateWithLifecycle(emptyList())
    val rules by deps.streamAlerts().rules.collectAsStateWithLifecycle(StreamAlerts.Rules())
    val followed = list.any { it.id == id }
    val alerting = rules.categoryList.any { it.equals(name, ignoreCase = true) }
    IconButton(onClick = { scope.launch { deps.followedCategories().set(FollowedCategory(id, name), !followed) } }) {
        Icon(
            if (followed) Icons.Default.PushPin else Icons.Outlined.PushPin,
            stringResource(if (followed) R.string.followed_categories_unfollow else R.string.followed_categories_follow),
            tint = if (followed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    IconButton(onClick = {
        scope.launch {
            val alerts = deps.streamAlerts()
            val now = alerts.rules.first()
            val lines = now.categoryList.filterNot { it.equals(name, ignoreCase = true) } + listOfNotNull(name.takeIf { !alerting })
            alerts.save(now.copy(categories = lines.joinToString("\n")))
        }
    }) {
        Icon(
            if (alerting) Icons.Default.NotificationsActive else Icons.Outlined.NotificationAdd,
            stringResource(if (alerting) R.string.followed_categories_alert_off else R.string.followed_categories_alert_on),
            tint = if (alerting) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
