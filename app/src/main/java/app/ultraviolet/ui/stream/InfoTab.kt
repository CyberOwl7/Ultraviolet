package app.ultraviolet.ui.stream

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.twitch.stream.StreamPreset
import app.ultraviolet.ui.common.ConfirmDialog
import app.ultraviolet.ui.common.ErrorNote
import coil3.compose.AsyncImage

/** Title, category, tags and language, with saved presets. Nothing changes on Twitch until "Save". */
@Composable
internal fun InfoTab(vm: StreamManagerViewModel) {
    val info = vm.info.collected()
    val presets = vm.presets.collected()
    val results = vm.categoryResults.collected()
    var categoryQuery by rememberSaveable { mutableStateOf("") }
    var tagInput by rememberSaveable { mutableStateOf("") }
    var savePresetDialog by rememberSaveable { mutableStateOf(false) }
    var deletePreset by rememberSaveable { mutableStateOf<String?>(null) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            SectionCard(stringResource(R.string.info_presets)) {
                if (presets.isEmpty()) Hint(stringResource(R.string.info_presets_empty))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    presets.forEach { p: StreamPreset ->
                        InputChip(
                            selected = false,
                            onClick = { vm.applyPreset(p) },
                            label = { Text(p.name) },
                            trailingIcon = {
                                Icon(
                                    Icons.Default.Close,
                                    stringResource(R.string.info_preset_delete),
                                    Modifier.size(InputChipDefaults.IconSize).clickable { deletePreset = p.name },
                                )
                            },
                        )
                    }
                }
                OutlinedButton(onClick = { savePresetDialog = true }, enabled = info.loaded) { Text(stringResource(R.string.info_preset_save)) }
            }
        }

        item {
            SectionCard(stringResource(R.string.info_title_section)) {
                info.problem?.let { ErrorNote(it.resolve(), onRetry = { vm.loadInfo() }) }
                if (!info.loaded && info.problem == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                OutlinedTextField(
                    value = info.title,
                    onValueChange = vm::setTitle,
                    label = { Text(stringResource(R.string.info_title)) },
                    supportingText = { Text("${info.title.length}/140") },
                    modifier = Modifier.fillMaxWidth(),
                )

                Text(stringResource(R.string.info_category), style = MaterialTheme.typography.labelLarge)
                val category = info.category
                if (category != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (category.boxArtUrl.isNotEmpty()) AsyncImage(category.boxArt(52, 72), null, Modifier.size(39.dp, 54.dp))
                        Text(category.name, Modifier.weight(1f))
                        IconButton(onClick = { vm.setCategory(null) }) { Icon(Icons.Default.Close, stringResource(R.string.info_category_clear)) }
                    }
                } else {
                    Hint(stringResource(R.string.info_category_none))
                }
                OutlinedTextField(
                    value = categoryQuery,
                    onValueChange = { categoryQuery = it; vm.searchCategory(it) },
                    label = { Text(stringResource(R.string.info_category_search)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (categoryQuery.isNotBlank()) {
                    results.take(8).forEach { c ->
                        Row(
                            Modifier.fillMaxWidth().clickable { vm.setCategory(c); categoryQuery = "" }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            AsyncImage(c.boxArt(52, 72), null, Modifier.size(39.dp, 54.dp))
                            Text(c.name)
                        }
                    }
                }

                Text(stringResource(R.string.info_tags, info.tags.size), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    info.tags.forEach { tag ->
                        AssistChip(
                            onClick = { vm.removeTag(tag) },
                            label = { Text(tag) },
                            trailingIcon = { Icon(Icons.Default.Close, stringResource(R.string.info_tag_remove), Modifier.size(16.dp)) },
                        )
                    }
                }
                val addTag = {
                    vm.addTag(tagInput)
                    tagInput = ""
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = tagInput,
                        onValueChange = { tagInput = it.take(25 * 3) },
                        label = { Text(stringResource(R.string.info_tag_add)) },
                        singleLine = true,
                        enabled = info.tags.size < 10,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { addTag() }),
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = addTag, enabled = tagInput.isNotBlank() && info.tags.size < 10) { Text(stringResource(R.string.info_tag_add_button)) }
                }
                Hint(stringResource(R.string.info_tags_hint))

                OutlinedTextField(
                    value = info.language,
                    onValueChange = vm::setLanguage,
                    label = { Text(stringResource(R.string.info_language)) },
                    supportingText = { Text(stringResource(R.string.info_language_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Button(onClick = vm::saveInfo, enabled = info.loaded && !info.saving, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.info_save))
                }
            }
        }
    }

    if (savePresetDialog) {
        TextInputDialog(
            title = stringResource(R.string.info_preset_save),
            label = stringResource(R.string.info_preset_name),
            confirmLabel = stringResource(R.string.save),
            maxLength = 40,
            onConfirm = vm::savePreset,
            onDismiss = { savePresetDialog = false },
        )
    }
    deletePreset?.let { name ->
        ConfirmDialog(
            title = stringResource(R.string.info_preset_delete),
            text = stringResource(R.string.info_preset_delete_text, name),
            confirmLabel = stringResource(R.string.delete),
            onConfirm = { vm.deletePreset(name) },
            onDismiss = { deletePreset = null },
        )
    }
}
