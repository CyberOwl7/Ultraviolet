package app.ultraviolet.ui.settings

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.BuildConfig
import app.ultraviolet.R
import app.ultraviolet.background.screenScope
import app.ultraviolet.settings.AppDateTime
import app.ultraviolet.update.Changelog
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

@HiltViewModel
class ChangelogViewModel @Inject constructor(@ApplicationContext context: Context) : ViewModel(screenScope()) {
    /** Read once the page is opened; null until then. */
    val releases = flow {
        emit(context.assets.open(Changelog.ASSET).bufferedReader().use { Changelog.parse(it.readText()) })
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.Lazily, null)
}

/** The releases for [changelogSettings], or null while they are read. */
@Composable
internal fun changelogReleases(vm: ChangelogViewModel = hiltViewModel()): List<Changelog.Release>? =
    vm.releases.collectAsStateWithLifecycle().value

/** This build's version as the changelog names it: a debug build's has a suffix. */
private val installedVersion = BuildConfig.VERSION_NAME.removeSuffix("-debug")

/** Settings › Changelog: what changed in each version, newest first; the newest is open, a tap opens the others. */
internal fun LazyListScope.changelogSettings(releases: List<Changelog.Release>?, installed: String = installedVersion) {
    if (releases == null) return
    // A version can go out without notes of its own (scripts/release.js): say so, or it looks like the app is older.
    // Not over "Since <installed>", which names it already.
    if (releases.none { it.version == installed || it.version == null }) {
        item(key = "no-notes") { Hint(stringResource(R.string.changelog_no_notes, installed)) }
    }
    items(releases, key = { it.version ?: "unreleased" }) { release ->
        ReleaseCard(release, installed, startOpen = release === releases.first())
    }
}

@Composable
private fun ReleaseCard(release: Changelog.Release, installed: String, startOpen: Boolean) {
    var open by rememberSaveable { mutableStateOf(startOpen) }
    SettingsCard {
        Row(
            Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val date = release.date?.let { dateText(it) }
            SettingText(
                release.version ?: stringResource(R.string.changelog_since, installed),
                if (release.version == installed) listOfNotNull(date, stringResource(R.string.changelog_installed)).joinToString(" · ") else date,
                Modifier.weight(1f).semantics { heading() },
            )
            Icon(
                if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                stringResource(if (open) R.string.changelog_hide else R.string.changelog_show),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (open) SelectionContainer { Sections(release.sections) }
    }
}

@Composable
private fun Sections(sections: List<Changelog.Section>) {
    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        sections.forEachIndexed { i, section ->
            Text(
                sectionTitle(section.name),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = if (i == 0) 0.dp else 8.dp).semantics { heading() },
            )
            section.entries.forEach { entry ->
                Row(Modifier.padding(start = if (entry.nested) 16.dp else 0.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("•", style = MaterialTheme.typography.bodyMedium)
                    Text(remember(entry.text) { styled(entry.text) }, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun sectionTitle(name: String): String = when (name) {
    "Added" -> stringResource(R.string.changelog_added)
    "Changed" -> stringResource(R.string.changelog_changed)
    "Removed" -> stringResource(R.string.changelog_removed)
    "Fixed" -> stringResource(R.string.changelog_fixed)
    "Security" -> stringResource(R.string.changelog_security)
    else -> name
}

private fun dateText(date: LocalDate): String =
    AppDateTime.date(date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli())

private fun styled(text: String): AnnotatedString = buildAnnotatedString {
    Changelog.pieces(text).forEach { (part, style) ->
        when (style) {
            Changelog.Style.Plain -> append(part)
            Changelog.Style.Bold -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(part) }
            Changelog.Style.Italic -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(part) }
            Changelog.Style.Code -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(part) }
        }
    }
}
