package app.ultraviolet.ui.settings

import android.Manifest
import android.content.Context
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import app.ultraviolet.R
import app.ultraviolet.notify.canPostNotifications

/**
 * Asks for what Android wants before the app may lurk by itself: notifications (they show the lurk, with Stop; it runs without them too) and, with an
 * explanation first, the exemption from battery optimisation. Auto-lurk is on from the start, so this comes when the
 * first channel is picked ([added]) or when auto-lurk is started by hand ([start]).
 */
@Stable
class LurkSetup internal constructor(private val vm: AutoLurkViewModel, private val context: Context) {
    internal var explain by mutableStateOf(false)
        private set
    internal var askNotifications: () -> Unit = {}

    /** What follows once everything was asked; [onDecline]: also when the explanation was turned down. */
    private var then: () -> Unit = {}
    private var onDecline = false

    /**
     * A channel was picked for auto-lurk or its watch streak: asks for what is missing (the battery exemption only
     * once, it can be given in Settings later), then checks the channels. Nothing while auto-lurk is off.
     */
    fun added() = vm.ifEnabled {
        begin(onDecline = true, then = vm::checkNow) { vm.askExemptionOnce { ask -> if (ask) explain = true else finish() } }
    }

    /** Auto-lurk is being turned on by hand: asks for what is missing, then [then], unless the user cancels. */
    fun start(then: () -> Unit) = begin(onDecline = false, then) { explain = true }

    private var askExemption: () -> Unit = {}

    private fun begin(onDecline: Boolean, then: () -> Unit, askExemption: () -> Unit) {
        this.onDecline = onDecline
        this.then = then
        this.askExemption = askExemption
        if (canPostNotifications(context)) battery() else askNotifications()
    }

    /** After the notification question, whatever the answer. */
    internal fun battery() = if (vm.exempt()) finish() else askExemption()

    internal fun accept() {
        explain = false
        requestAutoLurkExemption(context)
        finish()
    }

    internal fun decline() {
        explain = false
        if (onDecline) finish()
    }

    private fun finish() = then()
}

/** A [LurkSetup] with its dialog. */
@Composable
fun rememberLurkSetup(vm: AutoLurkViewModel = hiltViewModel()): LurkSetup {
    val context = LocalContext.current
    val setup = remember(vm, context) { LurkSetup(vm, context) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { setup.battery() }
    setup.askNotifications = { if (Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS) else setup.battery() }
    if (setup.explain) {
        AlertDialog(
            onDismissRequest = setup::decline,
            title = { Text(stringResource(R.string.autolurk_explain_title)) },
            text = { Text(stringResource(R.string.autolurk_explain_text), Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = setup::accept) { Text(stringResource(R.string.autolurk_explain_continue)) } },
            dismissButton = { TextButton(onClick = setup::decline) { Text(stringResource(R.string.cancel)) } },
        )
    }
    return setup
}
