// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.

package ro.aitdigital.medtrack.alarm

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MedicalServices
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ro.aitdigital.medtrack.R
import ro.aitdigital.medtrack.data.Repo
import ro.aitdigital.medtrack.iot.Pillbox
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * Ecranul de alarmă (apare peste lockscreen): sunet în buclă + vibrații,
 * aprinde sertarul pe cutia ESP32 și se închide singur când sertarul e deschis.
 */
class AlarmActivity : ComponentActivity() {
    private var player: MediaPlayer? = null
    private var done = false
    private lateinit var info: AlarmInfo

    companion object {
        /** true cât timp ecranul e deschis (ca evenimentul TAKEN să nu fie salvat de două ori) */
        @Volatile var showing = false

        fun open(context: Context, info: AlarmInfo) =
            context.startActivity(info.toIntent(Intent(context, AlarmActivity::class.java)))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        info = AlarmInfo.from(intent)
        showing = true
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {} // alarma se oprește doar din butoane
        })

        Notifs.dismissAlarm(this)
        startSound()

        // alarma suplimentară (slot 0) sună doar pe telefon
        if (Repo.prefs.hasPhysicalBox && info.slot > 0) {
            Pillbox.connect()
            lifecycleScope.launch {
                // încercăm de câteva ori, până se conectează la broker
                repeat(5) {
                    delay(700)
                    if (Pillbox.triggerAlarm(info.slot, info.medNames, info.dose, timeoutSec = 120, test = info.medNames == "Alarmă de test")) return@launch
                }
            }
            lifecycleScope.launch {
                Pillbox.events.collect { if (it.event == "TAKEN" && !it.test) finishWith("taken", stopBox = false) }
            }
        }

        setContent { AlarmScreen(info, onAction = { finishWith(it) }) }
    }

    private fun startSound() {
        runCatching {
            player = MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
                val afd = resources.openRawResourceFd(R.raw.medtrack_alarm)
                setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                afd.close()
                isLooping = true
                prepare()
                start()
            }
        }
        vibrator().vibrate(VibrationEffect.createWaveform(longArrayOf(0, 800, 400, 800, 400, 1200), 0))
    }

    private fun stopSound() {
        runCatching { player?.stop(); player?.release() }
        player = null
        vibrator().cancel()
    }

    @Suppress("DEPRECATION")
    private fun vibrator(): Vibrator =
        if (android.os.Build.VERSION.SDK_INT >= 31) getSystemService(VibratorManager::class.java).defaultVibrator
        else getSystemService(Vibrator::class.java)

    private fun finishWith(action: String, stopBox: Boolean = true) {
        if (done) return
        done = true
        stopSound()
        if (stopBox && Repo.prefs.hasPhysicalBox && info.slot > 0) Pillbox.stopAlarm()
        Notifs.dismissAlarm(this)
        if (action == "postponed") AlarmScheduler.snooze(this, info)
        lifecycleScope.launch {
            // testul nu se salvează în baza de date
            if (info.medNames != "Alarmă de test" && info.slot > 0) Repo.doseAction(info.slot, action, info.scheduleId, info.profileId, info.medNames, alarmTime = info.time)
            finish()
        }
    }

    override fun onDestroy() {
        showing = false
        stopSound()
        super.onDestroy()
    }
}

private val Accent = Color(0xFF2DD4BF)

@Composable
private fun AlarmScreen(info: AlarmInfo, onAction: (String) -> Unit) {
    var clock by remember { mutableStateOf(now()) }
    LaunchedEffect(Unit) { while (true) { clock = now(); delay(10_000) } }
    val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(
        1f, 1.25f, infiniteRepeatable(tween(1100), RepeatMode.Reverse), label = "halo",
    )

    Column(
        Modifier.fillMaxSize().background(Color.Black).systemBarsPadding().padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("ALARMĂ TRATAMENT", color = Color(0xFF8E8E93), fontSize = 12.sp, letterSpacing = 2.sp)
            Text(clock, color = Color.White, fontSize = 58.sp, fontWeight = FontWeight.ExtraLight)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(150.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(132.dp).scale(pulse).background(Accent.copy(alpha = 0.25f), CircleShape))
                Box(Modifier.size(100.dp).background(Accent, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.MedicalServices, null, tint = Color(0xFF022C22), modifier = Modifier.size(44.dp))
                }
            }
            Spacer(Modifier.height(20.dp))
            Text(if (info.slot == 0) "Alarmă suplimentară" else "Sertar ${info.slot}", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Text(info.medNames, color = Color(0xFFD4D4D8), fontSize = 17.sp, textAlign = TextAlign.Center, maxLines = 2)
            Text(info.dose, color = Color(0xFF8E8E93), fontSize = 14.sp)
            Spacer(Modifier.height(16.dp))
            Text(if (info.slot == 0) "Sună doar pe telefon" else "Deschide Sertarul ${info.slot} de pe cutie", color = Accent, fontWeight = FontWeight.SemiBold)
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                onClick = { onAction("taken") },
                modifier = Modifier.fillMaxWidth().height(60.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color(0xFF022C22)),
            ) { Text("Am luat", fontSize = 18.sp, fontWeight = FontWeight.ExtraBold) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val sec = ButtonDefaults.buttonColors(containerColor = Color(0xFF1C1C1F), contentColor = Color.White)
                Button({ onAction("postponed") }, Modifier.weight(1f).height(54.dp), colors = sec) { Text("Amână 5 min") }
                Button({ onAction("skipped") }, Modifier.weight(1f).height(54.dp), colors = sec) {
                    Text("Oprește", color = Color(0xFFF87171))
                }
            }
        }
    }
}

private fun now() = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
