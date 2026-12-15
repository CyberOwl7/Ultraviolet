package app.ultraviolet.ui.common

import android.app.Activity
import android.app.Application
import android.os.Bundle
import java.lang.ref.WeakReference

/**
 * The activity on screen, if any, for the few things that need a window but live outside the UI (the hidden bonus
 * page attaches its web view there so Chromium treats it as shown and doesn't throttle it). Weakly held.
 */
object ForegroundActivity : Application.ActivityLifecycleCallbacks {
    @Volatile private var current: WeakReference<Activity>? = null

    fun get(): Activity? = current?.get()?.takeUnless { it.isFinishing || it.isDestroyed }

    fun register(app: Application) = app.registerActivityLifecycleCallbacks(this)

    override fun onActivityResumed(activity: Activity) { current = WeakReference(activity) }
    override fun onActivityDestroyed(activity: Activity) { if (current?.get() === activity) current = null }
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
}
