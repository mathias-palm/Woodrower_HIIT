package com.example.woodrowerhiit

import com.example.woodrowerhiit.model.PlanSegment
import com.example.woodrowerhiit.model.WorkoutPlan
import com.example.woodrowerhiit.workout.WorkoutEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class WorkoutEngineTest {

    private fun plan(): WorkoutPlan = WorkoutPlan(
        listOf(
            PlanSegment(3, 5),
            PlanSegment(2, 10),
            PlanSegment(4, 7)
        )
    )

    @Test
    fun `start emits first resistance and begins at segment zero`() {
        val engine = WorkoutEngine(plan())
        val events = engine.start()

        assertEquals(WorkoutEngine.State.RUNNING, engine.state)
        assertEquals(0, engine.segmentIndex)
        assertEquals(
            listOf(WorkoutEngine.Event.ResistanceChanged(5, 0)),
            events
        )
    }

    @Test
    fun `ticks advance through segments with resistance events at boundaries`() {
        val engine = WorkoutEngine(plan())
        engine.start()

        // Segment 1 lasts 3 s: no events until the 3rd tick.
        assertEquals(emptyList<WorkoutEngine.Event>(), engine.tick())
        assertEquals(emptyList<WorkoutEngine.Event>(), engine.tick())
        assertEquals(
            listOf(WorkoutEngine.Event.ResistanceChanged(10, 1)),
            engine.tick()
        )
        assertEquals(1, engine.segmentIndex)
        assertEquals(3, engine.totalElapsedSeconds)
        assertEquals(2, engine.segmentRemainingSeconds)

        // Segment 2 lasts 2 s.
        assertEquals(emptyList<WorkoutEngine.Event>(), engine.tick())
        assertEquals(
            listOf(WorkoutEngine.Event.ResistanceChanged(7, 2)),
            engine.tick()
        )

        // Segment 3 lasts 4 s, then the workout finishes.
        repeat(3) { assertEquals(emptyList<WorkoutEngine.Event>(), engine.tick()) }
        val final = engine.tick()
        assertEquals(listOf(WorkoutEngine.Event.Finished), final)
        assertEquals(WorkoutEngine.State.FINISHED, engine.state)
        assertEquals(9, engine.totalElapsedSeconds)
    }

    @Test
    fun `pause stops time and resume continues`() {
        val engine = WorkoutEngine(plan())
        engine.start()
        engine.tick()
        engine.pause()

        assertEquals(WorkoutEngine.State.PAUSED, engine.state)
        assertEquals(emptyList<WorkoutEngine.Event>(), engine.tick())
        assertEquals(1, engine.totalElapsedSeconds)

        engine.resume()
        assertEquals(WorkoutEngine.State.RUNNING, engine.state)
        engine.tick()
        assertEquals(2, engine.totalElapsedSeconds)
    }

    @Test
    fun `empty plan cannot start`() {
        val engine = WorkoutEngine(WorkoutPlan(emptyList()))
        assertThrows(IllegalStateException::class.java) { engine.start() }
    }

    @Test
    fun `start cannot be called twice`() {
        val engine = WorkoutEngine(plan())
        engine.start()
        assertThrows(IllegalStateException::class.java) { engine.start() }
    }

    @Test
    fun `next resistance and countdown reflect current segment`() {
        val engine = WorkoutEngine(plan())
        engine.start()
        assertEquals(10, engine.nextResistance)
        assertEquals(3, engine.segmentRemainingSeconds)
    }
}

class WorkoutPlanTest {

    @Test
    fun `total seconds and segment starts are cumulative`() {
        val plan = WorkoutPlan(
            listOf(
                PlanSegment(60, 5),
                PlanSegment(30, 12),
                PlanSegment(30, 4)
            )
        )
        assertEquals(120, plan.totalSeconds)
        assertEquals(listOf(0, 60, 90), plan.segmentStartSeconds())
    }

    @Test
    fun `segments validate resistance and duration`() {
        assertThrows(IllegalArgumentException::class.java) { PlanSegment(0, 5) }
        assertThrows(IllegalArgumentException::class.java) { PlanSegment(60, 0) }
        assertThrows(IllegalArgumentException::class.java) { PlanSegment(60, 16) }
    }
}
