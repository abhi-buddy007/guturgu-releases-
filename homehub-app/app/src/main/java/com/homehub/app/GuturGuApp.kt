package com.homehub.app

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process

/**
 * GuturGuApp — lightweight Application class that manages TV idle background memory.
 * On Android TV, if the user leaves the app into another app for 5 continuous minutes
 * (and is NOT playing a video, viewing a photo, or hosting a server), the process
 * terminates cleanly so the TV reclaims 100% of its RAM.
 */
class GuturGuApp : Application(), Application.ActivityLifecycleCallbacks {

    private val handler = Handler(Looper.getMainLooper())
    private var startedActivities = 0
    private var lastActivityName: String = ""

    private val idleKillRunnable = Runnable {
        if (startedActivities > 0) return@Runnable
        if (!DeviceUtils.isTv(this)) return@Runnable
        if (isProtectedScreen(lastActivityName)) return@Runnable
        if (PhoneServerService.isRunning) return@Runnable
        Process.killProcess(Process.myPid())
    }

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(this)
    }

    override fun onActivityStarted(activity: Activity) {
        startedActivities++
        lastActivityName = activity.javaClass.name
        handler.removeCallbacks(idleKillRunnable)
    }

    override fun onActivityResumed(activity: Activity) {
        lastActivityName = activity.javaClass.name
        handler.removeCallbacks(idleKillRunnable)
    }

    override fun onActivityStopped(activity: Activity) {
        if (startedActivities > 0) startedActivities--
        if (activity.javaClass.name == lastActivityName) {
            lastActivityName = activity.javaClass.name
        }
        if (startedActivities == 0 && DeviceUtils.isTv(this) && !isProtectedScreen(lastActivityName)) {
            handler.removeCallbacks(idleKillRunnable)
            handler.postDelayed(idleKillRunnable, TV_IDLE_KILL_DELAY_MS)
        }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit

    private fun isProtectedScreen(className: String): Boolean {
        return className.contains("PlayerActivity") ||
            className.contains("PhotoViewerActivity")
    }

    companion object {
        private const val TV_IDLE_KILL_DELAY_MS = 5L * 60L * 1000L // 5 minutes
    }
}
