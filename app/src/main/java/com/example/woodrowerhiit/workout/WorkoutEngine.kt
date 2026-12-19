package com.example.woodrowerhiit.workout

import com.example.woodrowerhiit.model.WorkoutPlan

/**
 * Pure segment state machine for one workout run.
 *
 * The engine never talks to Bluetooth or clocks itself; the ViewModel feeds
 * it elapsed seconds and reacts to the returned events. This keeps the
 * transition logic unit-testable.
 */
class WorkoutEngine(private val plan: WorkoutPlan) {

    enum class State { IDLE, RUNNING, PAUSED, FINISHED }

    sealed interface Event {
        /** Resistance changed: the new target level was set. */
        data class ResistanceChanged(val level: Int, val segmentIndex: Int) : Event

        /** Workout finished (all segments done). */
        data object Finished : Event
    }

    var state: State = State.IDLE
        private set

    /** Index of the current segment, or -1 when not running/finished. */
    var segmentIndex: Int = -1
        private set

    /** Elapsed seconds inside the current segment. */
    var segmentElapsedSeconds: Int = 0
        private set

    /** Total elapsed active seconds (excludes paused time). */
    var totalElapsedSeconds: Int = 0
        private set

    val totalPlanSeconds: Int get() = plan.totalSeconds

    val currentResistance: Int?
        get() = plan.segments.getOrNull(segmentIndex)?.resistance

    val nextResistance: Int?
        get() = plan.segments.getOrNull(segmentIndex + 1)?.resistance

    val segmentRemainingSeconds: Int
        get() = plan.segments.getOrNull(segmentIndex)
            ?.let { it.durationSeconds - segmentElapsedSeconds } ?: 0

    fun start(): List<Event> {
        check(state == State.IDLE) { "workout already started" }
        check(plan.segments.isNotEmpty()) { "plan is empty" }
        state = State.RUNNING
        segmentIndex = 0
        segmentElapsedSeconds = 0
        totalElapsedSeconds = 0
        return listOf(Event.ResistanceChanged(plan.segments[0].resistance, 0))
    }

    fun pause() {
        if (state == State.RUNNING) state = State.PAUSED
    }

    fun resume() {
        if (state == State.PAUSED) state = State.RUNNING
    }

    /** Move to the next segment (or finish). Called on segment boundaries. */
    private fun advance(): List<Event> {
        segmentIndex += 1
        segmentElapsedSeconds = 0
        val segment = plan.segments.getOrNull(segmentIndex)
        return if (segment == null) {
            state = State.FINISHED
            listOf(Event.Finished)
        } else {
            listOf(Event.ResistanceChanged(segment.resistance, segmentIndex))
        }
    }

    /**
     * Feed one second of elapsed workout time. Returns the events produced
     * by any transition in that second.
     */
    fun tick(): List<Event> {
        if (state != State.RUNNING) return emptyList()
        totalElapsedSeconds += 1
        segmentElapsedSeconds += 1
        val duration = plan.segments.getOrNull(segmentIndex)?.durationSeconds ?: 0
        return if (segmentElapsedSeconds >= duration) advance() else emptyList()
    }
}
