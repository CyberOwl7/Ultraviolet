package app.ultraviolet.ui.debug

import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.background.screenScope
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.debug.DebugReport
import app.ultraviolet.ui.common.BackTopBar
import app.ultraviolet.ui.common.rememberSafeScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import javax.inject.Inject

@Serializable data object DebugRoute

@HiltViewModel
class DebugViewModel @Inject constructor(
    val report: DebugReport,
    @ApplicationContext private val context: android.content.Context,
) : ViewModel(screenScope()) {
    private val _text = MutableStateFlow<String?>(null)
    val text: StateFlow<String?> = _text.asStateFlow()

    init {
        reload()
    }

    fun reload() {
        viewModelScope.launch { _text.value = report.build() }
    }

    fun clear() {
        DebugLog.clear()
        DebugLog.clearLastCrash(context)
        reload()
    }
}

/** Settings › Debug: the report (app, device, settings, playback stats, log) to read, copy or share. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DebugScreen(onBack: () -> Unit, vm: DebugViewModel = hiltViewModel()) {
    val text by vm.text.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberSafeScope()
    Scaffold(
        topBar = {
            BackTopBar(stringResource(R.string.nav_debug), onBack = onBack) { IconButton(onClick = vm::clear) { Icon(Icons.Default.Delete, stringResource(R.string.nav_debug_clear)) } }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().padding(horizontal = 16.dp)) {
            Text(
                stringResource(R.string.nav_debug_explained),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { text?.let { t -> scope.launch { vm.report.share(context, t) } } }, enabled = text != null) {
                    Icon(Icons.Default.Share, null, Modifier.padding(end = 6.dp))
                    Text(stringResource(R.string.nav_debug_share))
                }
                OutlinedButton(onClick = {
                    text?.let {
                        vm.report.copy(it)
                        Toast.makeText(context, R.string.nav_debug_copied, Toast.LENGTH_SHORT).show()
                    }
                }, enabled = text != null) {
                    Icon(Icons.Default.ContentCopy, null, Modifier.padding(end = 6.dp))
                    Text(stringResource(R.string.nav_debug_copy))
                }
            }
            val t = text
            if (t == null) {
                CircularProgressIndicator()
            } else {
                SelectionContainer(Modifier.weight(1f).verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState())) {
                    Text(t, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 14.sp)
                }
            }
        }
    }
}
