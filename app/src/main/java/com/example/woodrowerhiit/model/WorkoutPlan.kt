/*
 * Woodrower HIIT App - Workout Plan Model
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

package com.example.woodrowerhiit.model

import android.os.Environment
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** Single workout segment: duration + resistance level */
@Serializable
data class PlanSegment(
    val durationSeconds: Int,   // Segment duration in seconds
    val resistance: Int        // Resistance level (1-15)
) {
    init {
        require(durationSeconds > 0) { "duration must be positive" }
        require(resistance in MIN_RESISTANCE..MAX_RESISTANCE) { "resistance must be $MIN_RESISTANCE..$MAX_RESISTANCE" }
    }

    companion object {
        const val MIN_RESISTANCE = 1
        const val MAX_RESISTANCE = 15
    }
}

/** Complete workout plan: ordered list of segments */
@Serializable
data class WorkoutPlan(
    val segments: List<PlanSegment> = emptyList()
) {
    // Total workout duration
    val totalSeconds: Int get() = segments.sumOf { it.durationSeconds }

    /** Calculate start time (in seconds) of each segment */
    fun segmentStartSeconds(): List<Int> {
        val starts = mutableListOf<Int>()
        var t = 0
        for (s in segments) {
            starts.add(t)
            t += s.durationSeconds
        }
        return starts
    }
}

object WorkoutPlanStore {
    private const val FILE_NAME = "workout_plan.json"  // Legacy internal storage filename
    const val WORKOUT_DIR = "WorkoutPlans"             // External storage directory name
    private const val READINGS_DIR = "RowerReadings"   // Rower readings directory name
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    /**
     * Get the public Downloads directory for saving workout files.
     * Falls back to app's external files directory if Downloads is not available.
     */
    fun getPublicWorkoutsDir(): File? {
        val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        return if (downloadsDir != null && downloadsDir.exists()) {
            File(downloadsDir, WORKOUT_DIR)
        } else {
            null
        }
    }

    /**
     * Get the public Downloads directory for saving rower readings.
     * Falls back to app's external files directory if Downloads is not available.
     */
    fun getPublicReadingsDir(): File? {
        val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        return if (downloadsDir != null && downloadsDir.exists()) {
            File(downloadsDir, READINGS_DIR)
        } else {
            null
        }
    }

    /** Create default HIIT workout: warmup, 8 sprint/recovery intervals, cooldown */
    fun defaultPlan(): WorkoutPlan {
        val segments = buildList {
            add(PlanSegment(120, 5))                       // warmup: 2 min at level 5
            repeat(8) {
                add(PlanSegment(30, 12))                   // sprint: 30 sec at level 12
                add(PlanSegment(90, 7))                    // recovery: 90 sec at level 7
            }
            add(PlanSegment(120, 4))                       // cooldown: 2 min at level 4
        }
        return WorkoutPlan(segments)
    }

    /** Load workout plan from internal storage (legacy) */
    fun load(filesDir: File): WorkoutPlan? {
        val file = File(filesDir, FILE_NAME)
        if (!file.exists()) return null
        return try {
            json.decodeFromString<WorkoutPlan>(file.readText())
        } catch (e: Exception) {
            null
        }
    }

    /** Save workout plan to internal storage (legacy) */
    fun save(filesDir: File, plan: WorkoutPlan) {
        File(filesDir, FILE_NAME).writeText(json.encodeToString(WorkoutPlan.serializer(), plan))
    }

    /** Load workout plan from specific file */
    fun loadFromFile(file: File): WorkoutPlan {
        return json.decodeFromString<WorkoutPlan>(file.readText())
    }

    /** Save workout plan to specific file */
    fun saveToFile(file: File, plan: WorkoutPlan) {
        file.writeText(json.encodeToString(WorkoutPlan.serializer(), plan))
    }

    /** Get list of all saved workout files from external storage */
    fun listSavedWorkouts(externalFilesDir: File): List<String> {
        val workoutDir = File(externalFilesDir, WORKOUT_DIR)
        return if (workoutDir.exists() && workoutDir.isDirectory) {
            workoutDir.listFiles()?.filter { it.name.endsWith(".json") }?.map { it.name } ?: emptyList()
        } else {
            emptyList()
        }
    }

    /** Save workout plan to external storage. Creates directory if needed. */
    fun saveToExternal(externalFilesDir: File, filename: String, plan: WorkoutPlan) {
        val workoutDir = File(externalFilesDir, WORKOUT_DIR)
        if (!workoutDir.exists()) {
            workoutDir.mkdirs()  // Create directory if it doesn't exist
        }
        val file = File(workoutDir, "$filename.json")
        file.writeText(json.encodeToString(WorkoutPlan.serializer(), plan))
        // Make file readable by other apps (file managers can open it)
        file.setReadable(true, false)
    }

    /** Load workout plan from external storage by filename */
    fun loadFromExternal(externalFilesDir: File, filename: String): WorkoutPlan? {
        val workoutDir = File(externalFilesDir, WORKOUT_DIR)
        val file = File(workoutDir, filename)
        return if (file.exists()) {
            try {
                json.decodeFromString<WorkoutPlan>(file.readText())
            } catch (e: Exception) {
                null  // Return null if file is corrupted
            }
        } else {
            null  // Return null if file doesn't exist
        }
    }

    /**
     * Save workout plan to public Downloads directory.
     * Creates directory if needed.
     * Makes file readable by other apps.
     */
    fun saveToPublicWorkouts(filename: String, plan: WorkoutPlan): Boolean {
        val publicDir = getPublicWorkoutsDir()
        return if (publicDir != null) {
            if (!publicDir.exists()) {
                publicDir.mkdirs()
            }
            try {
                val file = File(publicDir, "$filename.json")
                file.writeText(json.encodeToString(WorkoutPlan.serializer(), plan))
                file.setReadable(true, false)  // Make readable by other apps
                true
            } catch (e: Exception) {
                false
            }
        } else {
            false
        }
    }

    /**
     * Load workout plan from public Downloads directory.
     */
    fun loadFromPublicWorkouts(filename: String): WorkoutPlan? {
        val publicDir = getPublicWorkoutsDir()
        return if (publicDir != null) {
            val file = File(publicDir, filename)
            if (file.exists()) {
                try {
                    json.decodeFromString<WorkoutPlan>(file.readText())
                } catch (e: Exception) {
                    null
                }
            } else {
                null
            }
        } else {
            null
        }
    }

    /**
     * Get list of all saved workout files from public Downloads directory.
     */
    fun listPublicWorkouts(): List<String> {
        val publicDir = getPublicWorkoutsDir()
        return if (publicDir != null && publicDir.exists() && publicDir.isDirectory) {
            publicDir.listFiles()?.filter { it.name.endsWith(".json") }?.map { it.name } ?: emptyList()
        } else {
            emptyList()
        }
    }

    /**
     * Save rower readings to public Downloads directory.
     * Creates directory if needed.
     * Makes file readable by other apps.
     */
    fun saveReadingsToPublic(filename: String, data: String): Boolean {
        val publicDir = getPublicReadingsDir()
        return if (publicDir != null) {
            if (!publicDir.exists()) {
                publicDir.mkdirs()
            }
            try {
                val file = File(publicDir, "$filename.json")
                file.writeText(data)
                file.setReadable(true, false)  // Make readable by other apps
                true
            } catch (e: Exception) {
                false
            }
        } else {
            false
        }
    }

    /**
     * Get list of all saved rower readings from public Downloads directory.
     */
    fun listPublicReadings(): List<String> {
        val publicDir = getPublicReadingsDir()
        return if (publicDir != null && publicDir.exists() && publicDir.isDirectory) {
            publicDir.listFiles()?.filter { it.name.endsWith(".json") }?.map { it.name } ?: emptyList()
        } else {
            emptyList()
        }
    }
}
