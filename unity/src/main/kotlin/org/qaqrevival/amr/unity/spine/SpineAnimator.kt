package org.qaqrevival.amr.unity.spine

/**
 * Plays one animation at a time on a skeleton, with a short crossfade when it changes. Every
 * frame starts from the setup pose, which keeps keys of the previous animation from lingering.
 */
class SpineAnimator(val data: SkeletonData) {
    val skeleton = Skeleton(data)
    var current: Animation? = null
        private set
    var loop = true
        private set
    var time = 0f
        private set
    var mixDuration = 0.18f
    private var from: Animation? = null
    private var fromTime = 0f
    private var fromLoop = true
    private var mix = 1f

    init {
        skeleton.setToSetupPose()
        skeleton.updateWorldTransform()
    }

    fun setSkin(name: String?) {
        skeleton.setSkin(data.findSkin(name))
        skeleton.setSlotsToSetupPose()
    }

    fun play(name: String?, loop: Boolean = true, crossfade: Boolean = true) {
        val animation = data.findAnimation(name)
        if (crossfade && current != null && animation !== current) {
            from = current
            fromTime = time
            fromLoop = this.loop
            mix = 0f
        } else {
            from = null
        }
        current = animation
        this.loop = loop
        time = 0f
    }

    /** Whether a non-looping animation has played to its end. */
    val finished: Boolean get() = !loop && time >= (current?.duration ?: 0f)

    fun update(delta: Float) {
        time += delta
        if (from != null) {
            fromTime += delta
            mix += if (mixDuration > 0f) delta / mixDuration else 1f
            if (mix >= 1f) from = null
        }
    }

    fun seek(time: Float) {
        this.time = time
        from = null
    }

    fun apply() {
        skeleton.setToSetupPose()
        from?.apply(skeleton, fromTime, fromLoop, 1f, true)
        current?.apply(skeleton, time, loop, if (from != null) mix.coerceIn(0f, 1f) else 1f, false)
        skeleton.updateWorldTransform()
    }
}
