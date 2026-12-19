/*
 * Woodrower HIIT App - ViewModel
 * 
 * This program is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation, either version 4 of the License, or (at your option) any later version.
 * 
 * This program is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * 
 * You should have received a copy of the GNU General Public License along with
 * this program. If not, see <https://www.gnu.org/licenses/>.
 * 
 * Full license text: See LICENSE file in project root directory.
 */

package com.example.woodrowerhiit

import android.app.Application
import android.net.Uri
import android.os.Build
import android.os.Environment
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.woodrowerhiit.bluetooth.RowingBluetoothManager
import com.example.woodrowerhiit.bluetooth.RowingData
import com.example.woodrowerhiit.model.PlanSegment
import com.example.woodrowerhiit.model.WorkoutPlan
import com.example.woodrowerhiit.model.WorkoutPlanStore
import com.example.woodrowerhiit.workout.WorkoutEngine
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.io.File

enum class Screen { PLAN, WORKOUT }  // Navigation states

/**
 * Main ViewModel: Manages UI state, workout plan, engine, and Bluetooth.
 * Survives screen rotation (state preserved).
 */
class HiitViewModel(application: Application) : AndroidViewModel(application) {

    // Bluetooth manager for rower connection and data
    val bt = RowingBluetoothManager(application)

    // Current screen: PLAN (edit mode) or WORKOUT (active workout)
    var screen by mutableStateOf(Screen.PLAN)
        private set

    // Current workout plan (list of segments with duration and resistance)
    var plan by mutableStateOf(WorkoutPlanStore.load(application.filesDir) ?: WorkoutPlanStore.defaultPlan())
        private set

    // Workout engine state mirrored to UI
    var engineState by mutableStateOf(WorkoutEngine.State.IDLE)
        private set
    var segmentIndex by mutableStateOf(-1)        // Current segment index (-1 = none)
        private set
    var segmentElapsedSeconds by mutableStateOf(0) // Time elapsed in current segment
        private set
    var totalElapsedSeconds by mutableStateOf(0)   // Total workout time elapsed
        private set
    var segmentRemainingSeconds by mutableStateOf(0) // Time remaining in current segment
        private set

    // Dialog state controls
    var showLoadDialog by mutableStateOf(false)
    var showSaveDialog by mutableStateOf(false)
    
    // External storage directories - now using public Downloads folder
    private val publicWorkoutsDir get() = WorkoutPlanStore.getPublicWorkoutsDir()
    private val publicReadingsDir get() = WorkoutPlanStore.getPublicReadingsDir()

    private var engine: WorkoutEngine? = null  // Workout timer engine
    private var ticker: Job? = null            // Background timer coroutine
    val currentResistance: Int? get() = engine?.currentResistance  // Current target resistance
    val nextResistance: Int? get() = engine?.nextResistance        // Next segment's resistance

    // ----- Plan editing -----

    /** Update existing segment with new duration and resistance */
    fun updateSegment(index: Int, durationSeconds: Int, resistance: Int) {
        val segments = plan.segments.toMutableList()
        val current = segments.getOrNull(index) ?: return
        segments[index] = PlanSegment(
            durationSeconds.coerceAtLeast(1),           // Ensure >= 1 second
            resistance.coerceIn(PlanSegment.MIN_RESISTANCE, PlanSegment.MAX_RESISTANCE)  // Clamp to 1-15
        )
        plan = WorkoutPlan(segments)
        savePlan()  // Auto-save to internal storage
    }

    /** Add new segment to end of workout plan */
    fun addSegment(durationSeconds: Int = 60, resistance: Int = 5) {
        plan = WorkoutPlan(
            plan.segments + PlanSegment(
                durationSeconds.coerceAtLeast(1),
                resistance.coerceIn(PlanSegment.MIN_RESISTANCE, PlanSegment.MAX_RESISTANCE)
            )
        )
        savePlan()
    }

    /** Remove segment at given index */
    fun removeSegment(index: Int) {
        if (index !in plan.segments.indices) return
        plan = WorkoutPlan(plan.segments.filterIndexed { i, _ -> i != index })
        savePlan()
    }

    /** Save current plan to internal storage (for auto-save) */
    private fun savePlan() {
        WorkoutPlanStore.save(getApplication<Application>().filesDir, plan)
    }

    // ----- Plan file I/O -----
    
    /** Load workout plan from public Downloads directory */
    fun loadPlanFromFile(filename: String) {
        try {
            val loadedPlan = WorkoutPlanStore.loadFromPublicWorkouts(filename)
            if (loadedPlan != null) {
                plan = loadedPlan
                showLoadDialog = false
            }
        } catch (e: Exception) {
            // Handle error
        }
    }

    /** Save workout plan to public Downloads directory */
    fun savePlanToFile(filename: String) {
        try {
            WorkoutPlanStore.saveToPublicWorkouts(filename, plan)
            showSaveDialog = false
        } catch (e: Exception) {
            // Handle error
        }
    }

    /** Load workout plan from URI (content resolver) */
    fun loadPlanFromUri(activity: ComponentActivity, uri: Uri) {
        try {
            val content = activity.contentResolver.openInputStream(uri)?.use { it.reader().readText() }
            if (content != null) {
                val json = Json { ignoreUnknownKeys = true }
                plan = json.decodeFromString<WorkoutPlan>(content)
            }
        } catch (e: Exception) {
            // Handle error
        }
    }
    
    /** Load workout plan from public Downloads directory by filename */
    fun loadPlanFromExternal(filename: String) {
        try {
            val loadedPlan = WorkoutPlanStore.loadFromPublicWorkouts(filename)
            if (loadedPlan != null) {
                plan = loadedPlan
                showLoadDialog = false
            }
        } catch (e: Exception) {
            // Handle error
        }
    }
    
    /** Get list of saved workout plan filenames from public Downloads directory */
    fun listSavedWorkouts(): List<String> {
        return WorkoutPlanStore.listPublicWorkouts()
    }

    /** Save rower readings (speed, distance, calories, etc.) to public Downloads directory */
    fun saveRowerReadingsToFile(filename: String) {
        try {
            val readings = bt.data.value
            val json = Json { prettyPrint = true }
            val data = json.encodeToString(RowingData.serializer(), readings)
            WorkoutPlanStore.saveReadingsToPublic(filename, data)
        } catch (e: Exception) {
            // Handle error
        }
    }
    
    /** Get list of saved rower readings filenames from public Downloads directory */
    fun listSavedReadings(): List<String> {
        return WorkoutPlanStore.listPublicReadings()
    }

    // ----- Workout run -----

    /** Start workout: create engine, start timer, send first resistance command */
    fun startWorkout() {
        if (!bt.isConnected.value || plan.segments.isEmpty()) return
        stopWorkout(keepScreen = true)

        val newEngine = WorkoutEngine(plan)
        engine = newEngine
        syncEngineState()
        handleEvents(newEngine.start())  // Send initial resistance command

        // Background timer: ticks every second while running
        ticker = viewModelScope.launch {
            while (isActive && newEngine.state == WorkoutEngine.State.RUNNING) {
                delay(1000)
                handleEvents(newEngine.tick())
                syncEngineState()
            }
        }
        screen = Screen.WORKOUT
    }

    /** Pause workout timer */
    fun pauseWorkout() {
        engine?.pause()
        syncEngineState()
    }

    /** Resume paused workout */
    fun resumeWorkout() {
        engine?.resume()
        syncEngineState()
    }

    /** Stop workout (public) */
    fun stopWorkout() {
        stopWorkout(keepScreen = false)
    }

    /** Stop workout with option to keep workout screen */
    private fun stopWorkout(keepScreen: Boolean) {
        ticker?.cancel()
        ticker = null
        engine = null
        engineState = WorkoutEngine.State.IDLE
        segmentIndex = -1
        segmentElapsedSeconds = 0
        segmentRemainingSeconds = 0
        totalElapsedSeconds = 0
        if (!keepScreen) screen = Screen.PLAN  // Return to plan screen
    }

    /** Handle engine events (resistance changes, workout finished) */
    private fun handleEvents(events: List<WorkoutEngine.Event>) {
        for (event in events) {
            when (event) {
                is WorkoutEngine.Event.ResistanceChanged -> bt.setResistance(event.level)  // Send Bluetooth command
                WorkoutEngine.Event.Finished -> {
                    ticker?.cancel()
                    ticker = null
                }
            }
        }
        syncEngineState()
    }

    /** Update UI state from engine state */
    private fun syncEngineState() {
        val e = engine ?: return
        engineState = e.state
        segmentIndex = e.segmentIndex
        segmentElapsedSeconds = e.segmentElapsedSeconds
        totalElapsedSeconds = e.totalElapsedSeconds
        segmentRemainingSeconds = e.segmentRemainingSeconds
    }

    /** Cleanup when ViewModel is destroyed */
    override fun onCleared() {
        bt.close()  // Disconnect Bluetooth
        super.onCleared()
    }
}
