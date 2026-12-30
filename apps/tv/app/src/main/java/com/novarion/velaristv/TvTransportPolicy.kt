package com.novarion.velaristv

/** Shared TV transport rules, independent of title type and Android UI objects. */
internal object TvTransportPolicy {
    const val TIMELINE_STEP_MS = 1_000L
    const val JUMP_STEP_MS = 15_000L

    enum class Direction { DOWN, LEFT, OTHER }

    fun canSeek(ready: Boolean, seekable: Boolean, commandAvailable: Boolean): Boolean =
        ready && seekable && commandAvailable

    /** Do not intercept ordinary navigation when the controller is already open,
     * or left from the dismiss button (which returns to the next-episode action). */
    fun opensTimeline(direction: Direction, controlsVisible: Boolean,
                     playerRootFocused: Boolean, endActionFocused: Boolean,
                     dismissFocused: Boolean): Boolean = when (direction) {
        Direction.DOWN -> !endActionFocused && (!controlsVisible || playerRootFocused)
        Direction.LEFT -> !controlsVisible && endActionFocused && !dismissFocused
        Direction.OTHER -> false
    }
}
