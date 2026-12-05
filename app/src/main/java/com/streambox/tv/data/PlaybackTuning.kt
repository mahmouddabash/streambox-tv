package com.streambox.tv.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/**
 * Smart playback: learns how steady each kind of connection is and how much memory the device has,
 * and tunes the player to match.
 *
 * - Buffer: every stall raises a score for the current connection (Wi-Fi, Ethernet, mobile data /
 *   hotspot, VPN); long stretches of smooth playback lower it again. The score picks how much the
 *   player buffers before it starts and before it continues after a stall. The score is kept, so a
 *   shaky hotspot in the car starts with a safer buffer next time while the home Ethernet stays fast.
 * - Memory: on low-memory TVs (1–2 GB) and whenever Android says memory is running low, the player
 *   keeps a smaller buffer and the app keeps fewer pictures in memory.
 */
object PlaybackTuning {
    /** Levels 0–3: extra milliseconds to buffer before starting / after a stall. */
    private val START_EXTRA = intArrayOf(0, 1_000, 2_000, 3_000)
    private val REBUFFER_EXTRA = intArrayOf(0, 2_500, 5_000, 8_000)

    /** Smooth playing time that earns one point back. */
    private const val SMOOTH_CREDIT_MS = 10 * 60_000L
    private const val MAX_SCORE = 8f

    @Volatile private var app: Context? = null
    @Volatile private var netKey = "wifi"
    @Volatile private var score = 0f
    private var smoothMs = 0L

    /** Android reported memory running low at this time (the player trims its buffer for a while). */
    @Volatile private var pressureAt = 0L

    fun init(context: Context) {
        app = context.applicationContext
        refreshNetwork()
    }

    // ---------------------------------------------------------------- Connection

    /** Which kind of connection is in use now: "eth", "wifi", "cell" (mobile data / hotspot) or "vpn". */
    fun refreshNetwork(): String {
        val c = app ?: return netKey
        val key = try {
            val cm = c.getSystemService(ConnectivityManager::class.java) ?: return netKey
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            when {
                Prefs.vpnOn || caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true -> "vpn"
                caps == null -> netKey
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "eth"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cell"
                cm.isActiveNetworkMetered -> "cell" // phone hotspot seen as Wi-Fi
                else -> "wifi"
            }
        } catch (_: Exception) {
            netKey
        }
        if (key != netKey || score == 0f) {
            netKey = key
            score = Prefs.stallScore(key)
            smoothMs = 0L
        }
        return key
    }

    val networkLabel: String
        get() = when (netKey) {
            "eth" -> "Ethernet"
            "cell" -> "Mobile data"
            "vpn" -> "VPN"
            else -> "Wi-Fi"
        }

    // ---------------------------------------------------------------- Learning

    /** Buffer level 0–3 for the connection in use. Mobile data and the VPN never go below 1. */
    val level: Int
        get() {
            val learned = when {
                score < 1f -> 0
                score < 3f -> 1
                score < 5f -> 2
                else -> 3
            }
            return if (netKey == "cell" || netKey == "vpn") maxOf(1, learned) else learned
        }

    val startExtraMs: Int get() = START_EXTRA[level]
    val rebufferExtraMs: Int get() = REBUFFER_EXTRA[level]

    /** The picture stopped to wait for data (not after a seek or a channel change). */
    @Synchronized
    fun onStall() {
        score = (score + 1f).coerceAtMost(MAX_SCORE)
        smoothMs = 0L
        Prefs.setStallScore(netKey, score)
    }

    /** Called while playback runs without trouble. */
    @Synchronized
    fun onSmooth(ms: Long) {
        if (score <= 0f) return
        smoothMs += ms
        if (smoothMs >= SMOOTH_CREDIT_MS) {
            smoothMs = 0L
            score = (score - 1f).coerceAtLeast(0f)
            Prefs.setStallScore(netKey, score)
        }
    }

    /** Settings → Smart buffer → Reset: forget what was learned on every connection. */
    fun reset() {
        for (k in listOf("eth", "wifi", "cell", "vpn")) Prefs.setStallScore(k, 0f)
        score = 0f
        smoothMs = 0L
    }

    fun describe(): String = "$networkLabel, level $level of 3"

    // ---------------------------------------------------------------- Memory

    private var lowRamHw: Boolean? = null
    private var totalRamMb = 0L

    /** The device itself is a low-memory one (≈ 2 GB or less, or Android marks it low-RAM). */
    fun lowRamHardware(context: Context): Boolean {
        lowRamHw?.let { return it }
        val am = context.getSystemService(android.app.ActivityManager::class.java)
        val info = android.app.ActivityManager.MemoryInfo()
        try { am?.getMemoryInfo(info) } catch (_: Exception) {}
        totalRamMb = info.totalMem / (1024 * 1024)
        val low = (am?.isLowRamDevice == true) ||
            (totalRamMb in 1..2_300) || // "2 GB" TVs report about 1.8–1.9 GB
            ((am?.memoryClass ?: 256) <= 160)
        lowRamHw = low
        return low
    }

    fun totalRamMb(context: Context): Long {
        lowRamHardware(context)
        return totalRamMb
    }

    /** Low-memory mode in effect: Settings → Low-memory mode (Auto follows the device). */
    fun lowRam(context: Context): Boolean = when (Prefs.lowRamMode) {
        1 -> true
        2 -> false
        else -> lowRamHardware(context)
    }

    /** Android asked the app to free memory (onTrimMemory while running). */
    fun onMemoryPressure() {
        pressureAt = System.currentTimeMillis()
    }

    /** True for two minutes after Android last said memory was running low. */
    val underPressure: Boolean get() = System.currentTimeMillis() - pressureAt < 120_000L
}
