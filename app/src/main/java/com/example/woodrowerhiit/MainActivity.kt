/*
 * Woodrower HIIT App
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

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Path
import kotlinx.coroutines.delay
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.sin
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.woodrowerhiit.model.WorkoutPlan
import com.example.woodrowerhiit.workout.WorkoutEngine

@SuppressLint("MissingPermission")
class MainActivity : ComponentActivity() {

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            permissionLauncher.launch(
                arrayOf(
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.ACCESS_FINE_LOCATION
                )
            )
        }
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    val vm: HiitViewModel = viewModel()
                    AppRoot(vm)
                }
            }
        }
    }
}

/**
 * Root composable that switches between Plan and Workout screens based on view model state.
 */
@Composable
fun AppRoot(vm: HiitViewModel) {
    when (vm.screen) {
        Screen.PLAN -> PlanScreen(vm)      // Edit workout plan
        Screen.WORKOUT -> WorkoutScreen(vm) // Active workout with countdown
    }
}

// ---------------------------------------------------------------- helpers

/**
 * Format seconds into MM:SS or HH:MM:SS string.
 * Example: 90 seconds -> "01:30", 3661 seconds -> "1:01:01"
 */
private fun formatTime(totalSeconds: Int): String {
    val h = totalSeconds / 3600
    val m = (totalSeconds % 3600) / 60
    val s = totalSeconds % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

// ---------------------------------------------------------------- plan screen

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlanScreen(vm: HiitViewModel) {
    val context = LocalContext.current
    val activity = context as ComponentActivity
    var showDevices by rememberSaveable { mutableStateOf(false) }
    var showWorkoutChooser by rememberSaveable { mutableStateOf(false) }
    var showSaveDialog by rememberSaveable { mutableStateOf(false) }
    var filename by rememberSaveable { mutableStateOf("") }

    // In landscape the action buttons move into the connection card so they stay visible
    val isLandscape = LocalConfiguration.current.orientation ==
        android.content.res.Configuration.ORIENTATION_LANDSCAPE

    // Sync dialog states with ViewModel
    LaunchedEffect(vm.showLoadDialog, vm.showSaveDialog) {
        if (vm.showLoadDialog) showWorkoutChooser = true
        if (vm.showSaveDialog) showSaveDialog = true
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Woodrower HIIT") }) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState())
        ) {
            ConnectionCard(
                vm = vm,
                onPickDevice = { showDevices = true },
                extraButtons = if (isLandscape) {
                    {
                        OutlinedButton(
                            onClick = { showWorkoutChooser = true },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Load Plan")
                        }
                        OutlinedButton(
                            onClick = { showSaveDialog = true },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Save Plan")
                        }
                        Button(
                            onClick = vm::startWorkout,
                            enabled = vm.bt.isConnected.value && vm.plan.segments.isNotEmpty(),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (vm.bt.isConnected.value) "Start Workout" else "Connect rower to start")
                        }
                    }
                } else null
            )

            Spacer(Modifier.height(16.dp))

            PlanTable(
                plan = vm.plan,
                currentSegmentIndex = -1,
                editable = true,
                onUpdate = vm::updateSegment,
                onRemove = vm::removeSegment,
                onAdd = vm::addSegment
            )

            if (!isLandscape) {
                Spacer(Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { showWorkoutChooser = true },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Load Plan")
                    }
                    OutlinedButton(
                        onClick = { showSaveDialog = true },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Save Plan")
                    }
                }

                Spacer(Modifier.height(16.dp))

                Button(
                    onClick = vm::startWorkout,
                    enabled = vm.bt.isConnected.value && vm.plan.segments.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (vm.bt.isConnected.value) "Start Workout" else "Connect rower to start")
                }
            }

            Text(
                "Total: ${formatTime(vm.plan.totalSeconds)}",
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier
                    .padding(top = 8.dp)
                    .align(Alignment.CenterHorizontally)
            )
        }

        if (showDevices) {
            DevicePickerDialog(vm, onDismiss = { showDevices = false })
        }
        
        if (showWorkoutChooser) {
            WorkoutChooserDialog(
                vm = vm,
                onDismiss = {
                    showWorkoutChooser = false
                    vm.showLoadDialog = false
                }
            )
        }
        
        if (showSaveDialog) {
            FileInputDialog(
                title = "Save Workout Plan",
                value = filename,
                onValueChange = { filename = it },
                onConfirm = {
                    if (filename.isNotBlank()) {
                        vm.savePlanToFile(filename)
                        filename = ""
                    }
                    showSaveDialog = false
                    vm.showSaveDialog = false
                },
                onDismiss = {
                    showSaveDialog = false
                    vm.showSaveDialog = false
                    filename = ""
                }
            )
        }
    }
}

@Composable
private fun ConnectionCard(
    vm: HiitViewModel,
    onPickDevice: () -> Unit,
    extraButtons: (@Composable RowScope.() -> Unit)? = null
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        if (vm.bt.isConnected.value) "Connected" else "Not connected",
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        vm.bt.connectionStatus.value,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                if (vm.bt.isConnected.value) {
                    OutlinedButton(onClick = vm.bt::disconnect) { Text("Disconnect") }
                } else {
                    Button(onClick = onPickDevice) {
                        Text(if (vm.bt.isScanning.value) "Scanning..." else "Connect")
                    }
                }
            }
            if (extraButtons != null) {
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    extraButtons()
                }
            }
        }
    }
}

@Composable
private fun DevicePickerDialog(vm: HiitViewModel, onDismiss: () -> Unit) {
    LaunchedEffect(Unit) { vm.bt.startScan() }

    androidx.compose.material3.AlertDialog(
        onDismissRequest = {
            vm.bt.stopScan()
            onDismiss()
        },
        title = { Text("Select rower") },
        text = {
            Column {
                if (vm.bt.devices.value.isEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(Modifier.width(24.dp))
                        Text("Scanning for the rower... pull the handle to wake it.")
                    }
                } else {
                    LazyColumn {
                        items(vm.bt.devices.value) { device: BluetoothDevice ->
                            TextButton(onClick = {
                                vm.bt.connectTo(device)
                                onDismiss()
                            }) {
                                Text(device.name ?: device.address)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                vm.bt.stopScan()
                onDismiss()
            }) { Text("Cancel") }
        }
    )
}

/**
 * Dialog showing list of saved workout plans.
 * User can select a plan to load. Replaces system file picker.
 */
@Composable
private fun WorkoutChooserDialog(vm: HiitViewModel, onDismiss: () -> Unit) {
    val workoutFiles = vm.listSavedWorkouts()  // Get all .json files from WorkoutPlans dir
    
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Select Workout Plan") },
        text = {
            Column {
                if (workoutFiles.isEmpty()) {
                    Text("No saved workout plans found.")
                } else {
                    // Scrollable list of saved workout files
                    LazyColumn {
                        items(workoutFiles) { filename ->
                            TextButton(onClick = {
                                vm.loadPlanFromExternal(filename)  // Load selected workout
                                onDismiss()
                            }) {
                                Text(filename)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun FileInputDialog(
    title: String,
    value: String,
    onValueChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    saveLocation: String = "Downloads/WorkoutPlans/ (accessible to other apps)"
) {
    var textFieldValue by rememberSaveable { mutableStateOf(value) }
    
    LaunchedEffect(value) {
        textFieldValue = value
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text("Enter filename (without extension):")
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = textFieldValue,
                    onValueChange = { 
                        textFieldValue = it
                        onValueChange(it)
                    },
                    label = { Text("Filename") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "Files are saved to: Downloads/$saveLocation",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onValueChange(textFieldValue)
                onConfirm()
            }) { Text("OK") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

// ---------------------------------------------------------------- plan table

/**
 * Table displaying workout plan segments (time ranges and resistance levels).
 * In editable mode: shows text fields for editing, remove buttons.
 * In read-only mode: highlights current segment.
 */
@Composable
fun PlanTable(
    plan: WorkoutPlan,              // The workout plan with segments
    currentSegmentIndex: Int,      // Currently active segment (-1 if none)
    editable: Boolean,             // Whether user can edit segments
    modifier: Modifier = Modifier,
    onUpdate: ((index: Int, durationSeconds: Int, resistance: Int) -> Unit)? = null,
    onRemove: ((index: Int) -> Unit)? = null,
    onAdd: (() -> Unit)? = null        // Callback to add new segment
) {
    val starts = plan.segmentStartSeconds()  // Start time of each segment
    val isLandscape = LocalConfiguration.current.orientation ==
        android.content.res.Configuration.ORIENTATION_LANDSCAPE

    Card(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(Modifier.fillMaxWidth()) {
                Text("Time", fontWeight = FontWeight.Bold, modifier = Modifier.weight(2.2f))
                Text(
                    "Resistance",
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                if (editable) Text("", modifier = Modifier.weight(0.6f))
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))

            val listState = rememberLazyListState()
            LaunchedEffect(currentSegmentIndex) {
                if (currentSegmentIndex >= 0) {
                    listState.animateScrollToItem(currentSegmentIndex)
                }
            }

            LazyColumn(state = listState, modifier = Modifier.height(if (isLandscape) 200.dp else 260.dp)) {
                itemsIndexed(plan.segments) { index, segment ->
                    val isCurrent = index == currentSegmentIndex
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                if (isCurrent) MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                                else Color.Transparent
                            )
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val timeLabel = "%s – %s".format(
                            formatTime(starts.getOrElse(index) { 0 }),
                            formatTime((starts.getOrElse(index) { 0 }) + segment.durationSeconds)
                        )
                        if (editable) {
                            var durationText by rememberSaveable(index, segment.durationSeconds) {
                                mutableStateOf(segment.durationSeconds.toString())
                            }
                            var resistanceText by rememberSaveable(index, segment.resistance) {
                                mutableStateOf(segment.resistance.toString())
                            }
                            OutlinedTextField(
                                value = durationText,
                                onValueChange = { text ->
                                    durationText = text
                                    text.toIntOrNull()?.let { onUpdate?.invoke(index, it, resistanceText.toIntOrNull() ?: segment.resistance) }
                                },
                                label = { Text(timeLabel) },
                                singleLine = true,
                                modifier = Modifier.weight(2.2f)
                            )
                            Spacer(Modifier.width(8.dp))
                            OutlinedTextField(
                                value = resistanceText,
                                onValueChange = { text ->
                                    resistanceText = text
                                    text.toIntOrNull()?.let { onUpdate?.invoke(index, durationText.toIntOrNull() ?: segment.durationSeconds, it) }
                                },
                                label = { Text("Level") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = { onRemove?.invoke(index) },
                                modifier = Modifier.weight(0.6f)
                            ) { Text("X") }
                        } else {
                            Text(
                                timeLabel,
                                modifier = Modifier.weight(2.2f),
                                fontWeight = if (isCurrent) FontWeight.Bold else null
                            )
                            Text(
                                "${segment.resistance}",
                                modifier = Modifier.weight(1f),
                                fontWeight = if (isCurrent) FontWeight.Bold else null
                            )
                        }
                    }
                }
                if (editable) {
                    item {
                        TextButton(onClick = { onAdd?.invoke() }) { Text("+ Add segment") }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- clock countdown

/**
 * Circular/elliptical countdown timer display.
 * In landscape: elliptical (wider) to fit left column.
 * In portrait: circular.
 * Shows pointer moving clockwise from 12 o'clock, with green fill indicating elapsed time.
 * Flashes red/green during last 10 seconds.
 */
@Composable
private fun ClockCountdown(
    remainingSeconds: Int,      // Current segment remaining time
    segmentDuration: Int,       // Total segment duration  
    modifier: Modifier = Modifier
) {
    // Check if we should flash (last 10 seconds)
    val isFlashing = remainingSeconds <= 10
    
    // Detect device orientation for shape adaptation
    val isLandscape = LocalConfiguration.current.orientation ==
        android.content.res.Configuration.ORIENTATION_LANDSCAPE
    
    // Calculate elapsed percentage (0.0 to 1.0) for pointer position
    val safeSegmentDuration = segmentDuration.coerceAtLeast(1)
    val elapsedPercent = 1f - (remainingSeconds.toFloat() / safeSegmentDuration)
    val elapsedPercentClamped = elapsedPercent.coerceIn(0f, 1f)
    
    // Convert percentage to angle: 0% = -90° (12 o'clock), 100% = 270°
    val pointerAngle = elapsedPercentClamped * 360f - 90f
    
    // State for flashing animation color
    var currentGreenColor by remember { mutableStateOf(Color.Green) }
    
    // Animation effect: toggle color every 250ms when flashing
    LaunchedEffect(isFlashing) {
        if (isFlashing) {
            while (true) {
                delay(250)
                currentGreenColor = if (currentGreenColor == Color.Green) Color.Red else Color.Green
            }
        } else {
            currentGreenColor = Color.Green
        }
    }
    
    // Container with adaptive size: elliptical in landscape, circular in portrait
    Box(
        modifier = modifier
            .height(if (isLandscape) 150.dp else 200.dp)
            .aspectRatio(if (isLandscape) 1.5f else 1f),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2, size.height / 2)
            val radiusX = size.width / 2 - 8.dp.toPx()   // Horizontal radius for ellipse
            val radiusY = size.height / 2 - 8.dp.toPx() // Vertical radius for ellipse
            
            // Draw clock rim (circle in portrait, ellipse in landscape)
            drawOval(
                color = Color(0xFFE0E0E0),
                topLeft = Offset(center.x - radiusX, center.y - radiusY),
                size = Size(radiusX * 2, radiusY * 2),
                style = Stroke(width = 4.dp.toPx())
            )
            
            // Draw 12 o'clock marker line at top
            drawLine(
                color = Color.Black,
                start = Offset(center.x, center.y - radiusY),
                end = Offset(center.x, center.y - radiusY + 8.dp.toPx()),
                strokeWidth = 2.dp.toPx()
            )
            
            // Draw center dot
            drawCircle(
                color = Color.Black,
                radius = 6.dp.toPx(),
                center = center
            )
            
            // Draw green filled arc from 12 o'clock to pointer (shows elapsed time)
            val fillStartAngle = -90f  // 12 o'clock in Compose coordinates
            val fillSweepAngle = pointerAngle - fillStartAngle
            
            drawArc(
                color = currentGreenColor,
                startAngle = fillStartAngle,
                sweepAngle = fillSweepAngle,
                useCenter = true,
                size = Size(radiusX * 2, radiusY * 2),
                topLeft = Offset(center.x - radiusX, center.y - radiusY)
            )
            
            // Draw pointer line from center to rim at current angle
            val angleRad = Math.toRadians(pointerAngle.toDouble())
            // Use parametric ellipse equations: x = center.x + radiusX * cos(angle)
            val pointerEndX = center.x + radiusX * 0.8f * cos(angleRad).toFloat()
            val pointerEndY = center.y + radiusY * 0.8f * sin(angleRad).toFloat()
            
            drawLine(
                color = Color.Black,
                start = center,
                end = Offset(pointerEndX, pointerEndY),
                strokeWidth = 2.dp.toPx()
            )
        }
        
        // Display remaining time in center
        Text(
            text = formatTime(remainingSeconds),
            color = Color.White,
            fontSize = 32.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .background(Color.Black.copy(alpha = 0.5f), CircleShape)
                .padding(4.dp)
        )
    }
}

// ---------------------------------------------------------------- workout screen

/**
 * Active workout screen with countdown timer, resistance display, and metrics.
 * Layout adapts to device orientation:
 * - Portrait: Stacked vertically (countdown, metrics, workout table, controls)
 * - Landscape: Split horizontally (countdown on left, table+metrics+controls on right)
 */
@Composable
fun WorkoutScreen(vm: HiitViewModel) {
    val isLandscape = LocalConfiguration.current.orientation ==
        android.content.res.Configuration.ORIENTATION_LANDSCAPE

    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(12.dp)
        ) {
            if (isLandscape) {
                // Landscape: Left = countdown, Right = table + metrics + controls
                Row(Modifier.weight(1f)) {
                    Column(Modifier.weight(1f)) {
                        ResistanceCountdownCard(vm)  // Clock and resistance
                    }
                    Column(Modifier.weight(1f)) {
                        PlanTable(
                            plan = vm.plan,
                            currentSegmentIndex = vm.segmentIndex,
                            editable = false,  // Read-only during workout
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.height(12.dp))
                        MetricsCard(vm)  // Speed, distance, calories, etc.
                        Spacer(Modifier.height(12.dp))
                        ControlRow(vm, isLandscape = true)  // Start/Pause/Stop buttons
                    }
                }
            } else {
                // Portrait: Stacked vertically
                ResistanceCountdownCard(vm)
                Spacer(Modifier.height(12.dp))
                MetricsCard(vm)
                Spacer(Modifier.height(12.dp))
                Box(Modifier.weight(1f)) {
                    PlanTable(
                        plan = vm.plan,
                        currentSegmentIndex = vm.segmentIndex,
                        editable = false
                    )
                }
                ControlRow(vm)
            }
        }
    }
}

/**
 * Card displaying current resistance level and countdown timer.
 * Shows: current resistance, next resistance, and visual countdown clock.
 */
@Composable
private fun ResistanceCountdownCard(vm: HiitViewModel) {
    val current = vm.currentResistance ?: 0  // Current resistance level (1-15)
    val segmentDuration = vm.plan.segments.getOrNull(vm.segmentIndex)?.durationSeconds ?: 1
    val remaining = vm.segmentRemainingSeconds  // Time left in current segment
    val progress = 1f - remaining.toFloat() / segmentDuration

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Resistance", style = MaterialTheme.typography.titleMedium)
            // Large display of current resistance level
            Text(
                "$current",
                fontSize = 72.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            // Show what's coming next
            Text(
                vm.nextResistance?.let { "Next: $it" } ?: "Last segment",
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(Modifier.height(12.dp))
            // Visual countdown clock showing time remaining
            ClockCountdown(
                remainingSeconds = remaining,
                segmentDuration = segmentDuration,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/**
 * Card displaying rower metrics: total time, speed, distance, calories.
 * Includes button to save current readings to file.
 */
@Composable
private fun MetricsCard(vm: HiitViewModel) {
    val data by remember { vm.bt.data }  // Live rowing data from Bluetooth
    var showSaveReadingsDialog by remember { mutableStateOf(false) }
    var readingsFilename by remember { mutableStateOf("") }
    
    Card(modifier = Modifier.fillMaxWidth()) {
        Column {
            // Row of metric displays
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                MetricCell("Total time", formatTime(vm.totalElapsedSeconds), Modifier.weight(1f))
                MetricCell("Avg speed", "%.1f m/s".format(vm.bt.averageSpeed10s()), Modifier.weight(1f))
                MetricCell("Distance", "%.0f m".format(data.distance), Modifier.weight(1f))
                MetricCell("Calories", "${data.calories} kcal", Modifier.weight(1f))
            }
            // Save button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp, start = 12.dp, end = 12.dp),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(
                    onClick = { showSaveReadingsDialog = true }
                ) {
                    Text("Save Readings")
                }
            }
        }
    }
    
    // Dialog for entering filename to save readings
    if (showSaveReadingsDialog) {
        FileInputDialog(
            title = "Save Rower Readings",
            value = readingsFilename,
            onValueChange = { readingsFilename = it },
            onConfirm = {
                if (readingsFilename.isNotBlank()) {
                    vm.saveRowerReadingsToFile(readingsFilename)  // Save to public Downloads
                    readingsFilename = ""
                }
                showSaveReadingsDialog = false
            },
            onDismiss = {
                showSaveReadingsDialog = false
                readingsFilename = ""
            },
            saveLocation = "RowerReadings/ (accessible to other apps)"
        )
    }
}

/**
 * Single metric display: label on top, value below (bold).
 */
@Composable
private fun MetricCell(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
        Text(value, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}

/**
 * Row of workout control buttons.
 * Shows Pause/Resume/Back button (depending on state) + Stop button.
 * Buttons are smaller in landscape mode.
 */
@Composable
private fun ControlRow(vm: HiitViewModel, isLandscape: Boolean = false) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = if (isLandscape) 0.dp else 12.dp),
        horizontalArrangement = Arrangement.spacedBy(if (isLandscape) 8.dp else 12.dp)
    ) {
        // Left button changes based on workout state
        when (vm.engineState) {
            WorkoutEngine.State.RUNNING -> {
                Button(
                    onClick = vm::pauseWorkout, 
                    modifier = Modifier
                        .weight(1f)
                        .height(if (isLandscape) 40.dp else 48.dp)
                ) { Text("Pause") }
            }
            WorkoutEngine.State.PAUSED -> {
                Button(
                    onClick = vm::resumeWorkout, 
                    modifier = Modifier
                        .weight(1f)
                        .height(if (isLandscape) 40.dp else 48.dp)
                ) { Text("Resume") }
            }
            WorkoutEngine.State.FINISHED -> {
                Button(
                    onClick = vm::stopWorkout, 
                    modifier = Modifier
                        .weight(1f)
                        .height(if (isLandscape) 40.dp else 48.dp)
                ) { Text("Workout done — Back") }
            }
            WorkoutEngine.State.IDLE -> {
                Button(
                    onClick = vm::stopWorkout, 
                    modifier = Modifier
                        .weight(1f)
                        .height(if (isLandscape) 40.dp else 48.dp)
                ) { Text("Back") }
            }
        }
        // Stop button always visible
        OutlinedButton(
            onClick = vm::stopWorkout, 
            modifier = Modifier
                .weight(1f)
                .height(if (isLandscape) 40.dp else 48.dp)
        ) { Text("Stop") }
    }
}
