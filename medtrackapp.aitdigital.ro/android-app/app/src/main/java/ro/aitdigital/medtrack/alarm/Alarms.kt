// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.

package ro.aitdigital.medtrack.alarm

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import ro.aitdigital.medtrack.MainActivity
import ro.aitdigital.medtrack.R
import ro.aitdigital.medtrack.data.ALL_DAYS
import ro.aitdigital.medtrack.data.Medication
import ro.aitdigital.medtrack.data.Repo
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** Datele unei alarme: un sertar la o oră, cu medicamentele din el. slot = 0: alarmă suplimentară (doar telefon). */
data class AlarmInfo(
    val slot: Int,
    val time: String,
    val medNames: String,
    val dose: String,
    val scheduleId: Long? = null,
    val profileId: Long? = null,
    /** are cutie și a ales „doar pe cutie”: pe telefon doar notificare simplă, fără sunet de alarmă */
    val quiet: Boolean = false,
) {
    fun toIntent(intent: Intent): Intent = intent
        .putExtra("quiet", quiet)
        .putExtra("slot", slot).putExtra("time", time).putExtra("medNames", medNames)
        .putExtra("dose", dose).putExtra("scheduleId", scheduleId ?: -1L)
        .putExtra("profileId", profileId ?: -1L)

    companion object {
        fun from(i: Intent) = AlarmInfo(
            slot = i.getIntExtra("slot", 1),
            time = i.getStringExtra("time").orEmpty(),
            medNames = i.getStringExtra("medNames") ?: "Medicament",
            dose = i.getStringExtra("dose") ?: "1 buc",
            scheduleId = i.getLongExtra("scheduleId", -1L).takeIf { it > 0 },
            profileId = i.getLongExtra("profileId", -1L).takeIf { it > 0 },
            quiet = i.getBooleanExtra("quiet", false),
        )
    }
}

/** O alarmă de sertar: oră + zile (gol = zilnic) + ce conține. Păstrată local pentru repornire. */
data class AlarmPlan(
    val profileId: Long,
    val slot: Int,
    val time: String,
    val days: List<Int>,
    val medNames: String,
    val dose: String,
    /** alarmă suplimentară (doar pe telefon); null = alarma unui sertar */
    val extraId: Long? = null,
    /** ultima zi în care sună (yyyy-MM-dd); null = fără sfârșit */
    val until: String? = null,
    /** sună doar cutia; telefonul arată o notificare simplă */
    val quiet: Boolean = false,
)

/* ------------------------------------------------------------------
 * Programarea alarmelor cu AlarmManager (exacte, merg și în Doze mode).
 * Sertarul e alarma: fiecare sertar pornit, cu medicamente, sună la ora lui.
 * Se programează doar URMĂTOAREA apariție; când sună, AlarmReceiver o programează pe următoarea.
 * ------------------------------------------------------------------ */
object AlarmScheduler {
    private const val SNOOZE_CODE = 900_000
    private const val TEST_CODE = 999_999

    /** Construiește planul din sertarele și medicamentele unui pacient. */
    fun plansFor(profileId: Long, drawers: List<ro.aitdigital.medtrack.data.Drawer>, meds: List<Medication>, quiet: Boolean = false): List<AlarmPlan> =
        drawers.filter { it.isOn }.mapNotNull { d ->
            val inside = meds.filter { d.slot in it.slotList }
            if (inside.isEmpty()) null else AlarmPlan(
                profileId, d.slot, d.time, d.days,
                medNames = inside.joinToString(" + ") { it.name.orEmpty() },
                dose = if (inside.size > 1) "${inside.size} medicamente" else inside.first().doseLabel,
                quiet = quiet,
            )
        }

    /** Alarmele suplimentare ale unui pacient: sună doar pe telefon, până la data lor de sfârșit. */
    fun plansForExtras(profileId: Long, extras: List<ro.aitdigital.medtrack.data.ExtraAlarm>): List<AlarmPlan> =
        extras.filter { it.isOn && !it.expired && it.id != null }.map { e ->
            AlarmPlan(profileId, 0, e.hhmm, e.days, medNames = e.label ?: "Alarmă", dose = "Alarmă suplimentară", extraId = e.id, until = e.until?.take(10))
        }

    fun savedPlans(): List<AlarmPlan> = runCatching {
        ro.aitdigital.medtrack.data.MedTrackApi.gson.fromJson<List<AlarmPlan>>(
            Repo.prefs.alarmPlansJson ?: "[]", object : com.google.gson.reflect.TypeToken<List<AlarmPlan>>() {}.type,
        )
    }.getOrNull().orEmpty()

    /** Programează (și păstrează) toate alarmele; cele care nu mai există se anulează. */
    fun rescheduleAll(context: Context, plans: List<AlarmPlan> = savedPlans()) {
        Repo.prefs.alarmPlansJson = ro.aitdigital.medtrack.data.MedTrackApi.gson.toJson(plans)
        val newCodes = mutableSetOf<String>()
        for (p in plans) {
            val lt = runCatching { LocalTime.parse(p.time) }.getOrNull() ?: continue
            // sertarul deja confirmat azi (cutie, alarmă sau atingere) sună abia data viitoare
            val doneToday = p.extraId == null && Repo.prefs.isDrawerDone(p.profileId, p.slot, p.time)
            val at = nextOccurrence(lt, p.days.ifEmpty { ALL_DAYS }, skipToday = doneToday) ?: continue
            // alarma suplimentară nu mai sună după ultima ei zi
            val last = p.until?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            if (last != null && at.toLocalDate().isAfter(last)) continue
            val code = if (p.extraId != null) 300_000 + (p.extraId % 100_000).toInt()
                else 100_000 + (p.profileId % 1000).toInt() * 10 + p.slot
            set(context, code, at, AlarmInfo(p.slot, p.time, p.medNames, p.dose, profileId = p.profileId, quiet = p.quiet))
            newCodes += "$code"
        }
        (Repo.prefs.scheduledAlarmCodes - newCodes).forEach { cancel(context, it.toInt()) }
        Repo.prefs.scheduledAlarmCodes = newCodes
    }

    fun cancelAll(context: Context) {
        Repo.prefs.scheduledAlarmCodes.forEach { cancel(context, it.toInt()) }
        Repo.prefs.scheduledAlarmCodes = emptySet()
    }

    fun snooze(context: Context, info: AlarmInfo, minutes: Long = 5) =
        set(context, SNOOZE_CODE + info.slot, LocalDateTime.now().plusMinutes(minutes), info)

    fun test(context: Context) = set(
        context, TEST_CODE, LocalDateTime.now().plusSeconds(5),
        AlarmInfo(1, "", "Alarmă de test", "1 buc"),
    )

    fun canScheduleExact(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    private fun nextOccurrence(time: LocalTime, days: List<Int>, skipToday: Boolean = false): LocalDateTime? {
        val now = LocalDateTime.now()
        for (i in (if (skipToday) 1 else 0)..7) {
            val date = LocalDate.now().plusDays(i.toLong())
            val at = date.atTime(time)
            if (at.isAfter(now) && date.dayOfWeek.value in days) return at
        }
        return null
    }

    private fun pending(context: Context, code: Int, info: AlarmInfo?): PendingIntent {
        val intent = Intent(context, AlarmReceiver::class.java).let { if (info != null) info.toIntent(it) else it }
        return PendingIntent.getBroadcast(
            context, code, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun set(context: Context, code: Int, at: LocalDateTime, info: AlarmInfo) {
        val am = context.getSystemService(AlarmManager::class.java)
        val millis = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val op = pending(context, code, info)
        if (canScheduleExact(context)) {
            val show = PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
            )
            am.setAlarmClock(AlarmManager.AlarmClockInfo(millis, show), op)
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, op)
        }
    }

    private fun cancel(context: Context, code: Int) {
        context.getSystemService(AlarmManager::class.java).cancel(pending(context, code, null))
    }
}

/* ------------------------------------------------------------------
 * Notificări: canal de alarmă (sunet în buclă + full-screen) și canal de stoc
 * ------------------------------------------------------------------ */
object Notifs {
    const val ALARM_CHANNEL = "medtrack_alarm_v5"
    private const val STOCK_CHANNEL = "medtrack_stock"
    const val ALARM_NOTIFICATION_ID = 4242

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        val sound = Uri.parse("android.resource://${context.packageName}/${R.raw.medtrack_alarm}")
        nm.createNotificationChannel(
            NotificationChannel(ALARM_CHANNEL, "Alarme medicamente", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Alarmă care sună continuu până confirmi doza"
                setSound(sound, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 800, 400, 800, 400, 1200)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setBypassDnd(true)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(STOCK_CHANNEL, "Alerte stoc și rețete", NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    private fun canNotify(context: Context) = Build.VERSION.SDK_INT < 33 ||
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun showAlarm(context: Context, info: AlarmInfo) {
        if (!canNotify(context)) return
        ensureChannels(context)
        val open = PendingIntent.getActivity(
            context, info.slot, info.toIntent(Intent(context, AlarmActivity::class.java))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = Notification.Builder(context, ALARM_CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher_monochrome)
            .setContentTitle(if (info.slot == 0) "⏰ ${info.medNames}" else "⏰ ${info.medNames} · Sertar ${info.slot}")
            .setContentText(if (info.slot == 0) "E ora ${info.time}. Alarmă suplimentară." else "E ora ${info.time}. Ia ${info.dose} din Sertarul ${info.slot}.")
            .setCategory(Notification.CATEGORY_ALARM)
            .setColor(0xFF14B8A6.toInt())
            .setOngoing(true)
            .setContentIntent(open)
            .setFullScreenIntent(open, true)
            .build()
            .apply { flags = flags or Notification.FLAG_INSISTENT } // sunetul se repetă
        context.getSystemService(NotificationManager::class.java).notify(ALARM_NOTIFICATION_ID, n)
    }

    /** „Doar pe cutie”: pe telefon o notificare obișnuită, fără alarmă pe tot ecranul. */
    fun showReminder(context: Context, info: AlarmInfo) {
        if (!canNotify(context)) return
        ensureChannels(context)
        val open = PendingIntent.getActivity(
            context, 2, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val n = Notification.Builder(context, STOCK_CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher_monochrome)
            .setContentTitle("💊 ${info.medNames} · Sertar ${info.slot}")
            .setContentText("E ora ${info.time}. Cutia sună acum: ia ${info.dose} din Sertarul ${info.slot}.")
            .setColor(0xFF14B8A6.toInt())
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(5000 + info.slot, n)
    }

    fun dismissAlarm(context: Context) =
        context.getSystemService(NotificationManager::class.java).cancel(ALARM_NOTIFICATION_ID)

    fun stockAlert(context: Context, title: String, body: String) {
        if (!canNotify(context)) return
        ensureChannels(context)
        val open = PendingIntent.getActivity(
            context, 1, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val n = Notification.Builder(context, STOCK_CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher_monochrome)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(title.hashCode(), n)
    }
}

/** Sună alarma: afișează notificarea full-screen și programează următoarea apariție. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val info = AlarmInfo.from(intent)
        // doza a fost confirmată deja azi (ex. a deschis sertarul mai devreme): nu mai sună
        val doneToday = info.slot > 0 && info.medNames != "Alarmă de test" &&
            Repo.prefs.isDrawerDone(info.profileId, info.slot, info.time)
        if (!doneToday) {
            if (info.quiet) Notifs.showReminder(context, info) // sună doar cutia
            else Notifs.showAlarm(context, info)
        }

        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                AlarmScheduler.rescheduleAll(context) // următoarea apariție, din planul salvat
            } finally {
                pending.finish()
            }
        }
    }
}

/** După restart telefon (sau acordarea permisiunii de alarme exacte) reprogramăm alarmele. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (Repo.prefs.token != null) {
                    AlarmScheduler.rescheduleAll(context)
                    ro.aitdigital.medtrack.care.Care.apply(context) // notificările aparținătorului
                }
            } finally {
                pending.finish()
            }
        }
    }
}
