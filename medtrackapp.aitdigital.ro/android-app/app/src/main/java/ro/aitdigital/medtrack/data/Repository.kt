// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.

package ro.aitdigital.medtrack.data

import android.content.Context
import android.content.SharedPreferences
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import java.time.Instant
import java.time.LocalDate

/* ------------------------------------------------------------------
 * Bază de date locală (Room / SQLite)
 *  - pending_actions: dozele confirmate fără internet, trimise mai târziu
 *  - cached_medications: ultima listă de medicamente (afișare offline +
 *    reprogramarea alarmelor după restart telefon)
 * ------------------------------------------------------------------ */

@Entity(tableName = "pending_actions")
data class PendingAction(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val compartment: Int?,
    val scheduleId: Long?,
    val action: String,
    val timestamp: String,
    val profileId: Long? = null,
    val alarmTime: String? = null, // ora sertarului pentru care s-a confirmat doza
)

@Entity(tableName = "cached_medications")
data class CachedMedication(@PrimaryKey val id: Long, val json: String)

@Dao
interface LocalDao {
    @Insert suspend fun queue(action: PendingAction)
    @Query("SELECT * FROM pending_actions ORDER BY id") suspend fun pending(): List<PendingAction>
    @Query("DELETE FROM pending_actions WHERE id = :id") suspend fun deletePending(id: Long)

    @Query("SELECT * FROM cached_medications") suspend fun cachedMeds(): List<CachedMedication>
    @Query("DELETE FROM cached_medications") suspend fun clearMeds()
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun cacheMeds(meds: List<CachedMedication>)
}

@Database(entities = [PendingAction::class, CachedMedication::class], version = 3, exportSchema = false)
abstract class LocalDb : RoomDatabase() {
    abstract fun dao(): LocalDao
}

/* ------------------------------------------------------------------
 * Preferințe simple (token, temă, mod cutie, sertare bifate azi)
 * ------------------------------------------------------------------ */

class Prefs(context: Context) {
    private val sp: SharedPreferences = context.getSharedPreferences("medtrack", Context.MODE_PRIVATE)

    var token: String?
        get() = sp.getString("token", null)
        set(v) = sp.edit().putString("token", v).apply()

    /** null = urmează tema sistemului */
    var darkMode: Boolean?
        get() = if (sp.contains("dark")) sp.getBoolean("dark", false) else null
        set(v) = sp.edit().apply { if (v == null) remove("dark") else putBoolean("dark", v) }.apply()

    /** true = cutie fizică ESP32, false = organizator virtual (doar telefon) */
    var hasPhysicalBox: Boolean
        get() = sp.getBoolean("box", true)
        set(v) = sp.edit().putBoolean("box", v).apply()

    /**
     * Doze confirmate azi: „pacient|sertar|HH:MM” („*” = oră necunoscută, se potrivește cu orice).
     * Ține de pacient și de ora alarmei: sertarul mutat la altă oră azi sună din nou.
     */
    private fun todayKey() = "done2_${LocalDate.now()}"
    private fun doneToday(): Set<String> = sp.getStringSet(todayKey(), emptySet())!!.toSet()
    fun isDrawerDone(profileId: Long?, slot: Int, time: String?): Boolean {
        val d = doneToday(); val p = profileId ?: 0L
        return "$p|$slot|*" in d || (time != null && "$p|$slot|${time.take(5)}" in d)
    }
    fun markDrawerDone(profileId: Long?, slot: Int, time: String?) {
        sp.edit().putStringSet(todayKey(), doneToday() + "${profileId ?: 0L}|$slot|${time?.take(5) ?: "*"}").apply()
    }

    var scheduledAlarmCodes: Set<String>
        get() = sp.getStringSet("alarm_codes", emptySet())!!
        set(v) = sp.edit().putStringSet("alarm_codes", v).apply()

    /** planul alarmelor (sertare) pentru acest telefon, ca JSON – pentru repornire fără internet */
    var alarmPlansJson: String?
        get() = sp.getString("alarm_plans", null)
        set(v) = sp.edit().putString("alarm_plans", v).apply()

    /** ultima versiune de program trimisă de cutie (meniul ei) și aplicată deja */
    var boxScheduleVersion: Long
        get() = sp.getLong("box_sched_v", 0L)
        set(v) = sp.edit().putLong("box_sched_v", v).apply()

    /** ID-ul cutiei asociate (ex. PB-A1B2C3), null = nicio cutie */
    var boxId: String?
        get() = sp.getString("box_id", null)
        set(v) = sp.edit().putString("box_id", v).apply()

    /** cutia veche (salvată doar pe telefon) a fost deja trecută la un pacient: nu se mai repetă */
    var boxMigrated: Boolean
        get() = sp.getBoolean("box_migrated", false)
        set(v) = sp.edit().putBoolean("box_migrated", v).apply()

    /** pacientul afișat acum în aplicație (aparținătorul poate avea mai mulți) */
    var currentProfileId: Long?
        get() = sp.getLong("profile_id", -1L).takeIf { it > 0 }
        set(v) = sp.edit().apply { if (v == null) remove("profile_id") else putLong("profile_id", v) }.apply()

    /** pacienții urmăriți de aparținător (JSON), pentru serviciul de notificări / după restart */
    var careTargetsJson: String?
        get() = sp.getString("care_targets", null)
        set(v) = sp.edit().putString("care_targets", v).apply()

    /** notificări deja afișate aparținătorului (ca să nu se repete) */
    var careNotified: Set<String>
        get() = sp.getStringSet("care_notified", emptySet())!!
        set(v) = sp.edit().putStringSet("care_notified", v.toList().takeLast(300).toSet()).apply()

    fun clearSession() = sp.edit().remove("token").remove("alarm_codes").remove("profile_id")
        .remove("care_targets").remove("alarm_plans").apply()
}

/* ------------------------------------------------------------------
 * Repository: un singur punct de acces la server + baza locală
 * ------------------------------------------------------------------ */

object Repo {
    lateinit var prefs: Prefs; private set
    lateinit var api: MedTrackApi; private set
    private lateinit var dao: LocalDao

    fun init(context: Context) {
        prefs = Prefs(context)
        api = MedTrackApi.create { prefs.token }
        // aplicația doar ascultă pe MQTT; comenzile spre cutie pleacă prin server
        ro.aitdigital.medtrack.iot.Pillbox.sender = { body ->
            check(prefs.token != null) { "Nu ești conectat în aplicație." }
            if (body["type"] in setOf("discover", "pair_start", "pair_verify")) api.boxPair(body) else api.boxPublish(body)
        }
        dao = Room.databaseBuilder(context, LocalDb::class.java, "medtrack.db")
            .fallbackToDestructiveMigration() // v2: coada offline are și pacientul (profileId)
            .build().dao()
    }

    // ---- Medicamente ----
    /** Medicamentele unui pacient, pentru afișare (offline: din cache). */
    suspend fun medications(profileId: Long?): List<Medication> = try {
        api.medications(profileId)
    } catch (e: Exception) {
        if (e is retrofit2.HttpException && e.code() == 401) throw e
        cachedMedications().filter { profileId == null || it.patientProfileId == profileId }
    }

    /**
     * Medicamentele ale căror alarme sună pe ACEST telefon (pacientul însuși / profilul propriu).
     * Sunt păstrate local: alarmele se reprogramează și după restart, fără internet.
     */
    suspend fun alarmMedications(profileIds: List<Long>): List<Medication> = try {
        val all = profileIds.flatMap { api.medications(it) }
        dao.clearMeds()
        dao.cacheMeds(all.mapNotNull { m -> m.id?.let { CachedMedication(it, MedTrackApi.gson.toJson(m)) } })
        all
    } catch (e: Exception) {
        if (e is retrofit2.HttpException && e.code() == 401) throw e
        cachedMedications()
    }

    suspend fun cachedMedications(): List<Medication> =
        dao.cachedMeds().map { MedTrackApi.gson.fromJson(it.json, Medication::class.java) }

    // ---- Doze: trimise imediat sau puse în coadă offline ----
    /** @return true dacă a ajuns pe server, false dacă a rămas în coada locală */
    suspend fun doseAction(
        compartment: Int?, action: String, scheduleId: Long? = null,
        profileId: Long? = null, medNames: String? = null, alarmTime: String? = null,
    ): Boolean {
        val at = alarmTime?.take(5)
        val item = PendingAction(
            compartment = compartment, scheduleId = scheduleId, action = action,
            timestamp = Instant.now().toString(), profileId = profileId, alarmTime = at,
        )
        if (action == "taken" && compartment != null) {
            prefs.markDrawerDone(profileId ?: prefs.currentProfileId, compartment, at)
            // cutia nu mai sună azi pentru acest sertar (la această oră)
            if (prefs.hasPhysicalBox) ro.aitdigital.medtrack.iot.Pillbox.publishTakenToBox(compartment, java.time.LocalDate.now().toString(), at)
        }
        // aparținătorul află instant (serverul publică pe MQTT)
        if (profileId != null) ro.aitdigital.medtrack.iot.Pillbox.publishDose(profileId, action, medNames, compartment)
        return try {
            send(item); true
        } catch (e: Exception) {
            dao.queue(item); false
        }
    }

    suspend fun syncPending() {
        for (p in dao.pending()) {
            try {
                send(p); dao.deletePending(p.id)
            } catch (e: Exception) {
                return // fără internet – încercăm la următoarea sincronizare
            }
        }
    }

    private suspend fun send(p: PendingAction) {
        api.doseAction(
            mapOf(
                "compartment" to p.compartment,
                "schedule_id" to p.scheduleId,
                "action" to p.action,
                "timestamp" to p.timestamp,
                "profile_id" to p.profileId,
                "alarm_time" to p.alarmTime,
            )
        )
    }
}
