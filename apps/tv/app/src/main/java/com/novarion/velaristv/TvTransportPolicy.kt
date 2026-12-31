package com.novarion.velaristv

/** Shared TV transport rules, independent of title type and Android UI objects. */
internal object TvTransportPolicy {
    const val TIMELINE_STEP_MS = 1_000L
    const val JUMP_STEP_MS = 15_000L

    enum class Direction { DOWN, LEFT, OTHER }

    fun canSeek(ready: Boolean, seekable: Boolean, commandAvailable: Boolean): Boolean =
        ready && seekable && commandAvailable

    data class Buffering(val minMs:Int,val maxMs:Int,val startupMs:Int,val rebufferMs:Int,val backMs:Int)
    fun buffering(lowRam:Boolean) =
        if (lowRam) Buffering(20_000,40_000,1_000,1_500,20_000)
        else Buffering(30_000,60_000,1_000,1_500,30_000)

    /** Down from hidden controls or a control above the timeline goes straight
     * to it. Do not intercept scrub keys or the dismiss-button's left route. */
    fun opensTimeline(direction: Direction, controlsVisible: Boolean,
                     aboveTimeline: Boolean, endActionFocused: Boolean,
                     dismissFocused: Boolean, timelineFocused: Boolean = false): Boolean = when (direction) {
        Direction.DOWN -> !timelineFocused && !endActionFocused && (!controlsVisible || aboveTimeline)
        Direction.LEFT -> !timelineFocused && endActionFocused && !dismissFocused
        Direction.OTHER -> false
    }
}
