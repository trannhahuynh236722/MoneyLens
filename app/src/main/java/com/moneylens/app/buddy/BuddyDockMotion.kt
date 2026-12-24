package com.moneylens.app.buddy

import kotlin.math.abs

/** Distances are in sprite widths, relative to the current dock anchor. */
internal class BuddyDockMotion(private val catalog: BuddyAnimationCatalog) {
    data class Lane(val key: String, val left: Float, val right: Float)
    data class Step(val clip: String, val speed: Float = 0f, val loop: Boolean = false)
    private val queue = ArrayDeque<Step>()
    var lane: Lane? = null
        private set
    var offset = 0f
        private set
    var current: Step? = null
        private set
    private var stopping = false
    private var quietNs = 0L
    private var strolled = false
    private var previousDirection: BuddyDirection? = null
    private var translatedFrame = 0

    fun place(next: Lane?): Boolean {
        if (next == lane) return false
        lane = next
        offset = 0f
        quietNs = 0L
        strolled = false
        return cancel()
    }

    fun cancel(): Boolean {
        val moving = current != null
        queue.clear()
        current = null
        stopping = false
        translatedFrame = 0
        return moving
    }

    fun interact() {
        quietNs = 0L
        strolled = false
        stop()
    }

    fun stop() { if (current != null) stopping = true }

    fun auto(deltaNs: Long, idle: Boolean, eligible: Boolean): Step? {
        if (lane == null || !eligible || strolled || current != null) return null
        quietNs += deltaNs
        if (quietNs < 8_000_000_000L || !idle) return null
        strolled = true
        return start(run = false)
    }

    fun start(run: Boolean, direction: BuddyDirection? = null): Step? {
        val corridor = lane ?: return null
        if (current != null) return null
        val left = offset - corridor.left
        val right = corridor.right - offset
        val spaces = mapOf(BuddyDirection.LEFT to left, BuddyDirection.RIGHT to right)
        val directions = direction?.let { listOf(it) } ?: listOf(BuddyDirection.LEFT, BuddyDirection.RIGHT)
            .sortedByDescending { spaces.getValue(it) + if (it != previousDirection) .10f else 0f }
        for (candidate in directions) {
            val suffix = if (candidate == BuddyDirection.LEFT) "left" else "right"
            val sign = if (candidate == BuddyDirection.LEFT) -1f else 1f
            val walk = catalog.locomotion.walkDisplayWidthsPerSec * sign
            val sprint = catalog.locomotion.runDisplayWidthsPerSec * sign
            val route = catalog.routes[if (run) "run_$suffix" else "walk_$suffix"] ?: continue
            val steps = route.filter { it != "idle" }.map { clip ->
                val speed = when {
                    clip.startsWith("walk_") -> walk
                    clip.startsWith("run_") -> sprint
                    else -> 0f
                }
                Step(clip, speed, "_loop_" in clip)
            }
            if (steps.isEmpty() || steps.any { it.clip !in catalog.clips }) continue
            val required = steps.sumOf {
                val clip = catalog.clips.getValue(it.clip)
                val ramp = if (it.speed != 0f && !it.loop) .5 else 1.0
                abs(it.speed).toDouble() * clip.frames.size / clip.fps * ramp
            }
            if (spaces.getValue(candidate) < required + .03) continue
            previousDirection = candidate
            queue.addAll(steps)
            stopping = false
            return next()
        }
        return null
    }

    fun advance(seconds: Float, startProgress: Float, endProgress: Float) {
        val step = current ?: return
        val corridor = lane ?: return
        val clip = catalog.clips[step.clip] ?: return
        val frame = (endProgress * clip.frames.size).toInt().coerceIn(0, clip.frames.size)
        val advancedFrames = frame - translatedFrame
        if (advancedFrames <= 0) return
        translatedFrame = frame
        val progress = (startProgress + endProgress) * .5f
        val scale = when {
            "_start_" in step.clip -> progress
            "_stop_" in step.clip -> 1f - progress
            else -> 1f
        }
        offset = (offset + advancedFrames * step.speed / clip.fps * scale)
            .coerceIn(corridor.left,corridor.right)
    }

    fun next(): Step? {
        val currentClip = current?.clip.orEmpty()
        if (stopping && (currentClip.startsWith("walk_stop_") || currentClip.startsWith("run_stop_"))) {
            while(queue.isNotEmpty() && !queue.first().clip.startsWith("stand_to_sit_")) queue.removeFirst()
        }
        translatedFrame = 0
        return queue.removeFirstOrNull().also { current = it }
    }

    fun leaveLoop(): Step? = next()
}
