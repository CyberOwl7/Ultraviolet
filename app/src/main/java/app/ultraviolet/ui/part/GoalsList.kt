package app.ultraviolet.ui.part

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.twitch.publicapi.CommunityGoal
import app.ultraviolet.twitch.publicapi.TakePartResult
import app.ultraviolet.ui.common.ProgressBar
import app.ultraviolet.ui.common.compactCount
import app.ultraviolet.ui.common.parseHexColor

/** The channel's community goals (a tab of the rewards sheet): how far each is, and giving points to one. */
@Composable
fun GoalsList(
    goals: List<CommunityGoal>,
    balance: Long?,
    onGive: suspend (goal: CommunityGoal, points: Long, id: String) -> TakePartResult,
    onPage: () -> Unit,
) {
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Note(stringResource(R.string.part_goals_note))
        goals.forEach { g -> GoalRow(g, onClick = { picked = g.id }.takeIf { g.most(null) > 0 }) }
    }
    goals.firstOrNull { it.id == picked }?.let { g ->
        PointsDialog(
            title = stringResource(R.string.part_goal_give, g.title),
            least = 1,
            most = g.most(balance),
            balance = balance,
            closed = false,
            button = { it?.let { n -> stringResource(R.string.part_goal_button, exact(n)) } ?: stringResource(R.string.part_goal_button_empty) },
            done = { stringResource(R.string.part_goal_done, exact(it), g.title) },
            send = { points, id -> onGive(g, points, id) },
            onPage = onPage,
            onDismiss = { picked = null },
        ) {
            if (g.description.isNotBlank()) Text(g.description, style = MaterialTheme.typography.bodyMedium)
            Note(stringResource(R.string.part_goal_progress, exact(g.given), exact(g.needed)))
        }
    }
}

@Composable
private fun GoalRow(g: CommunityGoal, onClick: (() -> Unit)?) {
    val label = stringResource(R.string.part_goal_give, g.title)
    Column(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
            .then(if (onClick != null) Modifier.clickable(onClickLabel = label, onClick = onClick) else Modifier)
            .padding(vertical = 10.dp, horizontal = 4.dp),
    ) {
        Text(g.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (g.description.isNotBlank()) {
            Text(g.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        ProgressBar(
            { if (g.needed <= 0) 0f else (g.given.toFloat() / g.needed).coerceIn(0f, 1f) },
            Modifier.padding(vertical = 6.dp),
            color = parseHexColor(g.color) ?: MaterialTheme.colorScheme.primary,
            height = 6.dp,
        )
        Text(
            listOfNotNull(
                stringResource(R.string.part_goal_progress, compactCount(g.given), compactCount(g.needed)),
                when {
                    onClick == null -> stringResource(R.string.part_goal_full)
                    g.givenByViewer > 0 -> stringResource(R.string.part_goal_mine, compactCount(g.givenByViewer))
                    else -> null
                },
            ).joinToString(" · "),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
