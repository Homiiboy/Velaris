package com.novarion.velaristv

/** Shared TV transport rules, independent of title type and Android UI objects. */
internal object TvTransportPolicy {
    const val TIMELINE_STEP_MS = 1_000L
    const val JUMP_STEP_MS = 15_000L

    enum class Direction { DOWN, LEFT, OTHER }

    fun canSeek(ready: Boolean, seekable: Boolean, commandAvailable: Boolean): Boolean =
        ready && seekable && commandAvailable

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
