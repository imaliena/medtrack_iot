// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.

package ro.aitdigital.medtrack.care

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import ro.aitdigital.medtrack.MainActivity
import ro.aitdigital.medtrack.R
import ro.aitdigital.medtrack.data.MedTrackApi
import ro.aitdigital.medtrack.data.Profile
import ro.aitdigital.medtrack.data.Repo
import ro.aitdigital.medtrack.iot.Pillbox
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/**
 * Notificări pentru APARȚINĂTOR despre pacienții lui:
 *  - instant, prin MQTT (serviciu în fundal): „Mama a luat Paracetamol la 08:04”;
 *  - plasă de siguranță la 15 minute (WorkManager): verifică serverul și anunță
 *    dozele noi și pe cele NELUATE la 30 de minute după ora programată.
 */
object Care {
    data class Target(val profileId: Long, val name: String, val boxId: String?)

    private const val CHANNEL = "medtrack_care"
    private const val WORK = "medtrack_care_check"

    fun targets(): List<Target> = runCatching {
        MedTrackApi.gson.fromJson<List<Target>>(Repo.prefs.careTargetsJson ?: "[]", object : TypeToken<List<Target>>() {}.type)
    }.getOrNull().orEmpty()

    /** Apelat după fiecare reîmprospătare: pornește/oprește monitorizarea după profilurile curente. */
    fun sync(context: Context, profiles: List<Profile>) {
        val list = profiles.filter { it.isCaregiverOfLinked && it.id != null }
            .map { Target(it.id!!, it.name ?: "Pacient", it.boxId) }
        Repo.prefs.careTargetsJson = MedTrackApi.gson.toJson(list)
        apply(context, list)
    }

    fun apply(context: Context, list: List<Target> = targets()) {
        Pillbox.setCareTargets(list.map { it.profileId }, list.mapNotNull { it.boxId })
        val wm = WorkManager.getInstance(context)
        if (list.isEmpty()) {
            context.stopService(Intent(context, CareService::class.java))
            wm.cancelUniqueWork(WORK)
            return
        }
        runCatching { context.startForegroundService(Intent(context, CareService::class.java)) }
        wm.enqueueUniquePeriodicWork(
            WORK, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<CareWorker>(15, TimeUnit.MINUTES).build(),
        )
    }

    fun ensureChannel(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Pacienții mei", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Când pacientul ia sau nu ia o doză"
            }
        )
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("medtrack_care_service", "Monitorizare pacienți (permanentă)", NotificationManager.IMPORTANCE_MIN)
        )
    }

    /** Afișează o notificare o singură dată pentru aceeași cheie. */
    fun notifyOnce(context: Context, key: String, title: String, text: String) {
        val done = Repo.prefs.careNotified
        if (key in done) return
        Repo.prefs.careNotified = done + key
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        ensureChannel(context)
        val open = PendingIntent.getActivity(context, 2, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher_monochrome)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(key.hashCode(), n)
    }

    private fun actionText(action: String?) = when (action) {
        "taken" -> "a luat"
        "postponed" -> "a amânat cu 5 minute"
        "skipped" -> "a oprit alarma fără să ia"
        "unconfirmed" -> "NU a luat la timp"
        else -> action ?: "?"
    }

    /** Mesaj MQTT -> notificare. */
    fun onMessage(context: Context, msg: Pillbox.CareMsg) {
        val list = targets()
        val target = list.firstOrNull { it.profileId == msg.profileId } ?: list.firstOrNull { it.boxId != null && it.boxId == msg.boxId } ?: return
        val j = msg.json
        if (msg.profileId != null) {
            val action = j["action"]?.asString
            val meds = j["meds"]?.asString.orEmpty().ifBlank { "doza" }
            val time = j["time"]?.asString.orEmpty()
            Care.notifyOnce(
                context, "mq|${target.profileId}|$action|${LocalDate.now()}|$time|$meds",
                if (action == "taken") "✅ ${target.name} $time" else "⚠️ ${target.name} $time",
                "${target.name} ${actionText(action)}: $meds",
            )
        } else if (j["test"]?.asBoolean == true) return // alarmă de test: fără notificare
        else when (j["event"]?.asString) {
            "TAKEN" -> notifyOnce(
                context, "box|${target.profileId}|${j["compartment"]}|${LocalDateTime.now().withSecond(0)}",
                "✅ ${target.name} a deschis sertarul ${j["compartment"]?.asString}",
                "Doza ${j["medName"]?.asString.orEmpty()} a fost confirmată pe cutie.",
            )
            "MISSED" -> notifyOnce(
                context, "boxmiss|${target.profileId}|${j["compartment"]}|${LocalDateTime.now().withSecond(0)}",
                "⚠️ ${target.name} NU a luat doza",
                "Alarma de pe cutie (sertarul ${j["compartment"]?.asString}) a expirat fără să fie deschis sertarul.",
            )
        }
    }

    /**
     * Verificare pe server (la 15 minute + la pornirea aplicației):
     * doze noi confirmate și doze neluate la 30 de minute după oră.
     */
    suspend fun check(context: Context) {
        val now = LocalDateTime.now()
        for (t in targets()) {
            val meds = runCatching { Repo.api.medications(t.profileId) }.getOrNull() ?: continue
            val hist = runCatching { Repo.api.history(t.profileId) }.getOrNull() ?: continue
            val recent = hist.recent.orEmpty().mapNotNull { d ->
                val at = d.actionTime?.let { parseTime(it) } ?: return@mapNotNull null
                Triple(d, at, meds.firstOrNull { it.id == d.medicationId })
            }
            // 1) dozele confirmate în ultimele 2 ore
            for ((d, at, med) in recent) {
                if (at.isBefore(now.minusHours(2))) continue
                notifyOnce(
                    context, "dose|${d.id}",
                    if (d.status == "taken") "✅ ${t.name} ${at.toLocalTime().withSecond(0).withNano(0)}" else "⚠️ ${t.name} ${at.toLocalTime().withSecond(0).withNano(0)}",
                    "${t.name} ${actionText(d.status)}: ${med?.name ?: "doza"}",
                )
            }
            // 2) sertarele de azi neconfirmate la 30 de minute după oră (în ultimele 3 ore)
            val drawers = runCatching { Repo.api.drawers(t.profileId) }.getOrNull() ?: continue
            val takenSlots = hist.todayTakenSlots.orEmpty()
            val dow = LocalDate.now().dayOfWeek.value
            for (d in drawers) {
                val inside = meds.filter { d.slot in it.slotList }
                if (!d.ringsOn(dow) || inside.isEmpty() || d.slot in takenSlots) continue
                val lt = runCatching { LocalTime.parse(d.time) }.getOrNull() ?: continue
                val due = LocalDate.now().atTime(lt)
                if (now.isBefore(due.plusMinutes(30)) || now.isAfter(due.plusHours(3))) continue
                notifyOnce(
                    context, "miss|${t.profileId}|${d.slot}|${LocalDate.now()}",
                    "⚠️ ${t.name} nu a luat doza de la ${d.time}",
                    "${d.label}: ${inside.joinToString { it.name.orEmpty() }} nu a fost confirmat. Poate e bine să-l suni.",
                )
            }
        }
    }

    private fun parseTime(s: String): LocalDateTime? =
        runCatching { OffsetDateTime.parse(s).atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime() }.getOrNull()
            ?: runCatching { LocalDateTime.parse(s.replace(' ', 'T').take(19)) }.getOrNull()
}

/** Serviciu în fundal: ține legătura MQTT deschisă ca notificările să vină instant. */
class CareService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        Care.ensureChannel(this)
        val n = Notification.Builder(this, "medtrack_care_service")
            .setSmallIcon(R.mipmap.ic_launcher_monochrome)
            .setContentTitle("MedTrack urmărește pacienții")
            .setContentText("Primești notificări când iau sau nu iau medicamentele.")
            .setContentIntent(PendingIntent.getActivity(this, 3, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .setOngoing(true)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING else 0
        ServiceCompat.startForeground(this, 77, n, type)
        Pillbox.setCareTargets(Care.targets().map { it.profileId }, Care.targets().mapNotNull { it.boxId })
        Pillbox.connect()
        scope.launch { Pillbox.careMessages.collect { Care.onMessage(this@CareService, it) } }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (Care.targets().isEmpty()) stopSelf()
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

/** Plasa de siguranță: verifică serverul la 15 minute, chiar dacă serviciul a fost oprit de Android. */
class CareWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (Repo.prefs.token == null || Care.targets().isEmpty()) return Result.success()
        Care.check(applicationContext)
        runCatching { applicationContext.startForegroundService(Intent(applicationContext, CareService::class.java)) }
        return Result.success()
    }
}
