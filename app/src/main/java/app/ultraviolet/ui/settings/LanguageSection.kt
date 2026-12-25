package app.ultraviolet.ui.settings

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import app.ultraviolet.R
import app.ultraviolet.language.AppLanguage
import app.ultraviolet.widget.LiveWidget

/** Settings › Appearance › Language: the app in another language than the phone. */
internal fun LazyListScope.languageSettings() {
    item(key = "language") { LanguageRow() }
}

@Composable
private fun LanguageRow() {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val resources = LocalResources.current // another language: the choice is read again
    val current = remember(resources) { AppLanguage.current(context) }
    val languages = remember(resources) { AppLanguage.available(context).map { it to AppLanguage.nameOf(it) } }
    Heading(stringResource(R.string.language_title))
    PickRow(
        stringResource(R.string.language_title), stringResource(R.string.language_summary), current,
        listOf<Pair<String?, String>>(null to stringResource(R.string.language_phone)) + languages,
    ) { tag ->
        if (tag != current) {
            if (AppLanguage.choose(context, tag)) activity?.recreate()
            LiveWidget.refresh(context.applicationContext)
        }
    }
}
