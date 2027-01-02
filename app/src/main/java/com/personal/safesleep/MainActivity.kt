package com.personal.safesleep

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                SafeSleepScreen()
            }
        }
    }
}

@Composable
fun SafeSleepScreen() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(SafeSleepService.PREFS, 0) }

    var selectedUri by remember {
        mutableStateOf(prefs.getString("mp3_uri", null)?.let { Uri.parse(it) })
    }
    var thresholdDb by remember {
        mutableFloatStateOf(prefs.getFloat(SafeSleepService.THRESHOLD, -25f))
    }
    var durationSec by remember {
        mutableFloatStateOf(prefs.getFloat(SafeSleepService.DURATION, 1.5f))
    }

    var automaticAlerts by remember {
        mutableStateOf(prefs.getBoolean(SafeSleepService.AUTO_ALERTS, SafeSleepService.DEFAULT_AUTO_ALERTS))
    }

    val outputPaused by SafeSleepService.outputPaused.collectAsState()
    val isRunning by SafeSleepService.isRunning.collectAsState()
    val currentDb by SafeSleepService.currentDb.collectAsState()
    val phase by SafeSleepService.phase.collectAsState()
    val isTriggered = phase != PlaybackPhase.NORMAL

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { }

    LaunchedEffect(Unit) {
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        permissionLauncher.launch(perms.toTypedArray())
    }

    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            context.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
            selectedUri = uri
            prefs.edit().putString("mp3_uri", uri.toString()).apply()
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Color(0xFF0D0F12)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                Text(
                    text = "SafeSleep Guard",
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )

                // Status & Live Mic Meter Card
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = when {
                            isTriggered -> Color(0xFF5C1919)
                            isRunning -> Color(0xFF142E24)
                            else -> Color(0xFF1A1E24)
                        }
                    ),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = when {
                                outputPaused -> "AUDIO PAUSED — MIC MONITORING"
                                phase == PlaybackPhase.FADING_OUT -> "NOISE DETECTED — FADING OUT"
                                phase == PlaybackPhase.MUTED -> "MUTED — WAITING FOR QUIET"
                                phase == PlaybackPhase.FADING_IN -> "QUIET — FADING IN"
                                isRunning -> "ACTIVE — PIXEL MIC MONITORING"
                                else -> "IDLE — READY"
                            },
                            fontWeight = FontWeight.Bold,
                            color = when {
                                isTriggered -> Color(0xFFFF8A8A)
                                isRunning -> Color(0xFF6EE7B7)
                                else -> Color(0xFF9CA3AF)
                            }
                        )

                        Text(
                            text = "Room Noise Level: ${currentDb.toInt()} dBFS (Trigger: ${thresholdDb.toInt()} dBFS)",
                            color = Color.White,
                            fontSize = 14.sp
                        )

                        val normalizedLevel = ((currentDb + 90f) / 90f).coerceIn(0f, 1f)
                        LinearProgressIndicator(
                            progress = { normalizedLevel },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(10.dp),
                            color = if (currentDb >= thresholdDb) Color(0xFFEF4444) else Color(0xFF38BDF8),
                            trackColor = Color(0xFF2D333B)
                        )
                    }
                }

                // MP3 Selector
                OutlinedButton(
                    onClick = { filePicker.launch(arrayOf("audio/*")) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(
                        text = if (selectedUri != null) "MP3 Loaded (Tap to Change)" else "Select White Noise MP3",
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                }

                // Threshold Slider
                Column {
                    Text(
                        text = "Noise Threshold: ${thresholdDb.toInt()} dBFS",
                        color = Color.White,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "Lower = more sensitive (-40 dBFS is quiet speech; -15 dBFS is loud alarm)",
                        color = Color.Gray,
                        fontSize = 12.sp
                    )
                    Slider(
                        value = thresholdDb,
                        onValueChange = {
                            thresholdDb = it
                            prefs.edit().putFloat(SafeSleepService.THRESHOLD, it).apply()
                        },
                        valueRange = -60f..-5f
                    )
                }

                // Sustained Duration Slider
                Column {
                    Text(
                        text = "Sustained Duration: ${"%.1f".format(durationSec)} seconds",
                        color = Color.White,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "Fade back in after ${"%.1f".format(durationSec * 2)} seconds of quiet",
                        color = Color.Gray,
                        fontSize = 12.sp
                    )
                    Slider(
                        value = durationSec,
                        onValueChange = {
                            durationSec = it
                            prefs.edit().putFloat(SafeSleepService.DURATION, it).apply()
                        },
                        valueRange = 0.5f..5.0f
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth().toggleable(
                        value = automaticAlerts,
                        role = Role.Switch,
                        onValueChange = {
                            automaticAlerts = it
                            prefs.edit().putBoolean(SafeSleepService.AUTO_ALERTS, it).apply()
                        }
                    ),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Automatic alerts", fontWeight = FontWeight.Medium)
                        Text(
                            "Send phone and watch notifications when noise triggers a fade. Audio fades either way.",
                            fontSize = 12.sp,
                            color = Color.LightGray
                        )
                    }
                    Switch(checked = automaticAlerts, onCheckedChange = null)
                }

                // Test Zepp Watch Vibration Button
                TextButton(
                    onClick = {
                        val intent = Intent(context, SafeSleepService::class.java).apply {
                            action = SafeSleepService.ACTION_TEST_ALERT
                        }
                        context.startService(intent)
                    },
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    Text("Send Test Alert to Zepp Watch")
                }
            }

            if (outputPaused) {
                Button(onClick = {
                    context.startService(Intent(context, SafeSleepService::class.java).apply {
                        action = SafeSleepService.ACTION_RESUME
                    })
                }, modifier = Modifier.fillMaxWidth()) {
                    Text("RESUME AUDIO")
                }
            }

            // Primary Start / Stop Button
            Button(
                onClick = {
                    if (isRunning) {
                        val stopIntent = Intent(context, SafeSleepService::class.java).apply {
                            action = SafeSleepService.ACTION_STOP
                        }
                        context.startService(stopIntent)
                    } else if (selectedUri != null) {
                        val startIntent = Intent(context, SafeSleepService::class.java).apply {
                            action = SafeSleepService.ACTION_START
                            putExtra(SafeSleepService.EXTRA_URI, selectedUri.toString())
                        }
                        ContextCompat.startForegroundService(context, startIntent)
                    }
                },
                enabled = isRunning || selectedUri != null,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isRunning) Color(0xFFDC2626) else Color(0xFF2563EB)
                ),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(60.dp)
            ) {
                Text(
                    text = if (isRunning) "STOP SLEEP GUARD" else "START SLEEP GUARD",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }
        }
    }
}

