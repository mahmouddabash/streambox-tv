package com.streambox.tv.ui

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocator
import com.streambox.tv.data.PlaybackTuning

/**
 * Smart buffer. Wraps the normal buffer rules and adds two things:
 *
 * - How much video must be ready before playback starts (and before it continues after a stall)
 *   follows [PlaybackTuning.level]: a steady connection starts in about a second, a connection that
 *   keeps stalling waits a few seconds longer so it stops stuttering. The level changes during
 *   playback too, so the next stall already uses the new value.
 * - When Android says memory is running low, the buffer stops growing at [PRESSURE_BUFFER_MS]
 *   instead of filling up to the maximum.
 *
 * Safety: live streams with a short live window and buffers that hit the byte limit can never reach
 * a longer wait, so playback then starts as soon as the normal rules allow.
 */
@OptIn(markerClass = [UnstableApi::class])
class AdaptiveLoadControl(
    private val base: LoadControl,
    private val targetBytes: Int
) : LoadControl by base {

    override fun shouldStartPlayback(parameters: LoadControl.Parameters): Boolean {
        if (!base.shouldStartPlayback(parameters)) return false
        var needMs = if (parameters.rebuffering) REBUFFER_MS + PlaybackTuning.rebufferExtraMs
        else START_MS + PlaybackTuning.startExtraMs
        if (parameters.targetLiveOffsetUs != C.TIME_UNSET) {
            // HLS/DASH live: never ask for more than half of the distance to the live edge.
            needMs = minOf(needMs, (parameters.targetLiveOffsetUs / 2_000L).toInt().coerceAtLeast(START_MS))
        }
        val speed = parameters.playbackSpeed.coerceAtLeast(0.1f)
        val bufferedMs = Util.usToMs(parameters.bufferedDurationUs) / speed
        if (bufferedMs >= needMs) return true
        // The buffer is (nearly) full by size: waiting would not bring in more video.
        return base.allocator.totalBytesAllocated >= targetBytes * 9L / 10
    }

    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean {
        if (PlaybackTuning.underPressure && Util.usToMs(parameters.bufferedDurationUs) >= PRESSURE_BUFFER_MS) return false
        return base.shouldContinueLoading(parameters)
    }

    // Everything the player calls is forwarded explicitly, so nothing falls back to the
    // interface's placeholder versions (which throw).
    override fun onPrepared(playerId: PlayerId) = base.onPrepared(playerId)
    override fun onTracksSelected(
        parameters: LoadControl.Parameters,
        trackGroups: TrackGroupArray,
        trackSelections: Array<out ExoTrackSelection?>
    ) = base.onTracksSelected(parameters, trackGroups, trackSelections)
    override fun onStopped(playerId: PlayerId) = base.onStopped(playerId)
    override fun onReleased(playerId: PlayerId) = base.onReleased(playerId)
    override fun getAllocator(): Allocator = base.allocator
    override fun getBackBufferDurationUs(playerId: PlayerId): Long = base.getBackBufferDurationUs(playerId)
    override fun retainBackBufferFromKeyframe(playerId: PlayerId): Boolean = base.retainBackBufferFromKeyframe(playerId)
    override fun shouldContinuePreloading(timeline: Timeline, mediaPeriodId: MediaSource.MediaPeriodId, bufferedDurationUs: Long): Boolean =
        base.shouldContinuePreloading(timeline, mediaPeriodId, bufferedDurationUs)

    companion object {
        /** Base wait before starting / after a stall on a steady connection (level 0). */
        const val START_MS = 1_000
        const val REBUFFER_MS = 1_500

        /** Buffer kept while memory is short (must stay above the longest wait, 9.5 s). */
        const val PRESSURE_BUFFER_MS = 15_000L
    }
}
