package app.ultraviolet.ui.common

import android.app.Activity
import android.content.Context
import android.content.Intent

/**
 * Starts the app anew, for what can only change before any store is opened (UltravioletApp.onCreate): a restore, another
 * account. Doesn't return, unless there is nothing to start.
 */
fun restartApp(context: Context) {
    val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
    val intent = Intent.makeRestartActivityTask(launch.component)
    context.startActivity(intent)
    (context as? Activity)?.finishAffinity()
    Runtime.getRuntime().exit(0)
}
