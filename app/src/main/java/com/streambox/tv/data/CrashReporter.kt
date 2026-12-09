package com.streambox.tv.data

import android.app.Activity
import android.app.Application
import android.net.Uri
import android.os.Build
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.streambox.tv.BuildConfig
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Saves a report when the app crashes; on the next start the user can send it by scanning a QR code
 * (opens a pre-filled GitHub issue on their phone). Nothing leaves the TV without the user doing that.
 */
object CrashReporter {
    private lateinit var file: File
    private lateinit var trail: File

    /** Recent screens and actions, saved so even a hard close shows what led to it. */
    private val crumbs = ArrayDeque<String>()

    fun note(what: String) {
        try {
            val line = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date()) + "  " + what
            synchronized(crumbs) {
                crumbs.addLast(line)
                while (crumbs.size > 25) crumbs.removeFirst()
                if (::trail.isInitialized) trail.writeText(crumbs.joinToString("\n"))
            }
        } catch (_: Throwable) {
        }
    }

    private fun recentSteps(): String = try {
        if (::trail.isInitialized && trail.exists()) "\nLast steps:\n" + trail.readText() + "\n" else ""
    } catch (_: Throwable) { "" }

    /** Adds a report; several crashes are kept (newest last) instead of the newest replacing the rest. */
    private fun add(report: String) {
        val old = if (file.exists()) file.readText() else ""
        val all = (if (old.isNotEmpty()) old + "\n==========\n" else "") + report
        file.writeText(if (all.length > 20_000) all.takeLast(20_000) else all)
    }

    fun install(app: Application) {
        file = File(app.filesDir, "last_crash.txt")
        trail = File(app.filesDir, "last_steps.txt")
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            try {
                val sw = StringWriter()
                e.printStackTrace(PrintWriter(sw))
                add(header() + "\nThread: ${thread.name}\n" + recentSteps() + "\n" + scrub(sw.toString()))
            } catch (_: Throwable) {
            }
            previous?.uncaughtException(thread, e)
        }
        recordSilentExits(app)
        watchScreen(app)
        // Breadcrumbs: which screen was open, so a report shows where it happened.
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(a: Activity, b: android.os.Bundle?) = note("open " + a.javaClass.simpleName)
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityResumed(a: Activity) = note("show " + a.javaClass.simpleName)
            override fun onActivityPaused(a: Activity) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: android.os.Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }

    /**
     * Remembers when the screen went off and on. A TV going to standby (power button) closes apps
     * on its own; those closes are not faults and must not show "StreamBox closed unexpectedly".
     * Saved to disk because the process is usually gone by the next start.
     */
    private fun watchScreen(app: Application) {
        val sp = app.getSharedPreferences("streambox_crash", 0)
        // The app is starting, so the screen is on now (checked after the old exits were read).
        sp.edit().putLong("screenOnAt", System.currentTimeMillis()).apply()
        try {
            val filter = android.content.IntentFilter().apply {
                addAction(android.content.Intent.ACTION_SCREEN_OFF)
                addAction(android.content.Intent.ACTION_SCREEN_ON)
            }
            androidx.core.content.ContextCompat.registerReceiver(app, object : android.content.BroadcastReceiver() {
                override fun onReceive(c: android.content.Context, i: android.content.Intent) {
                    val key = if (i.action == android.content.Intent.ACTION_SCREEN_OFF) "screenOffAt" else "screenOnAt"
                    sp.edit().putLong(key, System.currentTimeMillis()).apply()
                    note(if (key == "screenOffAt") "screen off" else "screen on")
                }
            }, filter, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        } catch (_: Throwable) {
        }
    }

    /**
     * True when Android closed the app for its own reasons rather than because of a fault:
     * the TV was in standby (screen off), or the app was killed from outside (SIGKILL / SIGTERM),
     * or it was closed for memory / resources while it was not on screen.
     */
    @androidx.annotation.RequiresApi(30)
    private fun closedBySystem(info: android.app.ApplicationExitInfo, offAt: Long, onAt: Long): Boolean {
        if (offAt > onAt && info.timestamp >= offAt) return true
        val reason = info.reason
        if (reason == android.app.ApplicationExitInfo.REASON_SIGNALED && (info.status == 9 || info.status == 15)) return true
        val offScreen = info.importance > android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE
        return offScreen && (reason == android.app.ApplicationExitInfo.REASON_LOW_MEMORY ||
            reason == android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE ||
            reason == android.app.ApplicationExitInfo.REASON_SIGNALED)
    }

    /**
     * Closes that leave no Java error (native crash, out of memory, not responding): Android 11+
     * keeps the reasons. Every one since the last check is saved, even when a report is waiting.
     */
    private fun recordSilentExits(app: Application) {
        if (Build.VERSION.SDK_INT < 30) return
        try {
            val am = app.getSystemService(android.app.ActivityManager::class.java) ?: return
            val sp = app.getSharedPreferences("streambox_crash", 0)
            val seen = sp.getLong("seenExit", 0L)
            val infos = am.getHistoricalProcessExitReasons(app.packageName, 0, 10).filter { it.timestamp > seen }
            if (infos.isEmpty()) return
            sp.edit().putLong("seenExit", infos.maxOf { it.timestamp }).apply()
            val steps = recentSteps()
            val offAt = sp.getLong("screenOffAt", 0L)
            val onAt = sp.getLong("screenOnAt", 0L)
            for (info in infos.sortedBy { it.timestamp }) {
                // TV switched off / app closed by Android itself: not a problem to report.
                if (info.reason != android.app.ApplicationExitInfo.REASON_CRASH &&
                    info.reason != android.app.ApplicationExitInfo.REASON_CRASH_NATIVE &&
                    closedBySystem(info, offAt, onAt)
                ) continue
                val why = when (info.reason) {
                    android.app.ApplicationExitInfo.REASON_CRASH -> "Crash"
                    android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "Native crash"
                    android.app.ApplicationExitInfo.REASON_ANR -> "App not responding (ANR)"
                    android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> "Closed by the system: low memory"
                    android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "Closed by the system: too much resource use"
                    android.app.ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "Initialization failure"
                    android.app.ApplicationExitInfo.REASON_SIGNALED -> "Killed by a signal (${info.status})"
                    else -> null
                } ?: continue
                // A Java crash already wrote its own report with the stack trace.
                if (info.reason == android.app.ApplicationExitInfo.REASON_CRASH && file.exists()) continue
                var trace = ""
                if (info.reason == android.app.ApplicationExitInfo.REASON_ANR) {
                    trace = try { info.traceInputStream?.bufferedReader()?.use { it.readText() } ?: "" } catch (_: Throwable) { "" }
                    // Keep the part about the app's main thread (what it was stuck on).
                    val m = trace.indexOf("\"main\"")
                    trace = if (m >= 0) trace.substring(m).take(5000) else trace.take(5000)
                }
                add(header() + "\nExit: $why (${info.description ?: ""})\nWhen: " +
                    SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(info.timestamp)) +
                    "\nMemory at exit: ${info.pss / 1024} MB\nFree VPN on: ${try { Prefs.vpnOn } catch (_: Throwable) { "?" }}\n" +
                    steps + "\n" + scrub(trace))
            }
        } catch (_: Throwable) {
        }
    }

    fun header(): String = buildString {
        append("StreamBox TV ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})\n")
        append("Device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})\n")
        append("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n")
        append("Time: ${SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())}\n")
    }

    /** Never put a provider login into a report. */
    private fun scrub(text: String): String {
        var t = text
        for (p in try { Prefs.profiles() } catch (_: Throwable) { emptyList() }) {
            for (secret in listOf(p.server, p.username, p.password, p.m3uUrl)) {
                if (secret.length >= 3) t = t.replace(secret, "•••")
            }
        }
        // Any other login that could appear in a stream address or an error (old profiles, other apps' text).
        t = t.replace(Regex("(?i)(username|user|password|pass|token|key)=[^&\\s\"']+"), "$1=•••")
            .replace(Regex("(?i)/(live|movie|series|timeshift)/[^/\\s]+/[^/\\s]+/"), "/$1/•••/•••/")
            .replace(Regex("(?i)(https?://)[^/@\\s:]+:[^/@\\s]+@"), "$1•••@")
        return t
    }

    fun lastReport(): String? = if (::file.isInitialized && file.exists()) file.readText() else null

    fun clear() {
        if (::file.isInitialized) file.delete()
    }

    /** After a crash: offer to send the report on the next start. */
    fun offerIfCrashed(activity: Activity) {
        val report = lastReport() ?: return
        AlertDialog.Builder(activity)
            .setTitle("StreamBox closed unexpectedly")
            .setMessage("A problem report was saved. Send it so the problem can be fixed? Your logins are not included.")
            .setPositiveButton("Send report") { _, _ -> showReportQr(activity, report) }
            .setNegativeButton("Not now") { _, _ -> clear() }
            .show()
    }

    fun showReportQr(activity: Activity, report: String) {
        val newest = report.substringAfterLast("==========")
        val count = report.split("==========").size
        val title = (newest.lineSequence().firstOrNull { it.contains("Exception") || it.contains("Error") || it.startsWith("Exit:") }?.take(80) ?: "Crash report") +
            if (count > 1) " (+${count - 1} more)" else ""
        val url = "https://github.com/mahmouddabash/streambox-tv/issues/new?title=" + Uri.encode("Crash: $title") +
            "&body=" + Uri.encode("```\n" + report.takeLast(1300) + "\n```")
        val pad = (20 * activity.resources.displayMetrics.density).toInt()
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        box.addView(TextView(activity).apply {
            text = "Scan with your phone to send the report:"
            setTextColor(0xFFF5F7FF.toInt())
        })
        box.addView(ImageView(activity).apply {
            val size = (300 * activity.resources.displayMetrics.density).toInt()
            setImageBitmap(com.streambox.tv.ui.Qr.bitmap(url, size))
            layoutParams = LinearLayout.LayoutParams(size, size).apply { topMargin = pad / 2 }
        })
        AlertDialog.Builder(activity)
            .setTitle("Send problem report")
            .setView(box)
            .setPositiveButton("Done") { _, _ -> clear() }
            .show()
    }
}
