// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.

package ro.aitdigital.medtrack.data

import com.google.gson.FieldNamingPolicy
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonParser
import okhttp3.OkHttpClient
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query
import java.util.concurrent.TimeUnit

/* ------------------------------------------------------------------
 * Modele (răspunsurile serverului Laravel / MySQL).
 * Toate câmpurile sunt nullable: PHP trimite uneori numere ca text ("1.00")
 * sau booleeni ca 0/1, iar Gson nu aplică valorile implicite din Kotlin.
 * ------------------------------------------------------------------ */

data class User(
    val id: Long? = null,
    val name: String? = null,
    val firstName: String? = null,
    val lastName: String? = null,
    val email: String? = null,
    val phone: String? = null,
    val familyDoctor: String? = null,
)

data class AuthResponse(val token: String? = null, val user: User? = null)
data class UserResponse(val user: User? = null)

/** Ce poate modifica pacientul (aparținătorul poate orice). */
data class Perms(
    val meds: Boolean? = false, val alarms: Boolean? = false, val stock: Boolean? = false,
    /** meniul și butoanele cutiei; false = pe cutie merge doar OK (null = permis) */
    val boxMenu: Boolean? = true,
    /** cu cutie: alarma sună și pe telefon; false = pe telefon doar notificare simplă (null = sună) */
    val phoneAlarm: Boolean? = true,
)

/** Setările cutiei fizice (null = valoarea implicită). */
data class BoxSettings(
    /** lumina ecranului noaptea, în % (100 = ca ziua) */
    val night: Int? = 10,
    /** volumul soneriei, în % */
    val volume: Int? = 100,
    /** false = la alarmă doar luminițele sertarului, fără sonerie */
    val sound: Boolean? = true,
    val vibration: Boolean? = true,
    /** beculețul albastru de pe ESP (starea conexiunii) */
    val led: Boolean? = true,
)

/**
 * Profil de pacient, văzut de utilizatorul curent:
 *  role = "owner"   -> eu sunt aparținătorul (sau e profilul meu „Pentru mine”)
 *  role = "patient" -> eu sunt pacientul, profilul e administrat de aparținător
 */
data class Profile(
    val id: Long? = null,
    val name: String? = null,
    val relationship: String? = null,
    val role: String? = null,
    val permissions: Perms? = null,
    val patientLinked: Boolean? = null,
    val patientName: String? = null,
    val caregiverName: String? = null,
    val patientPhone: String? = null,
    val boxId: String? = null,
    val boxSettings: BoxSettings? = null,
    val inviteCode: String? = null,
) {
    val isOwner: Boolean get() = role != "patient"
    val isSelf: Boolean get() = relationship.equals("Self", ignoreCase = true)
    /** aparținător al unui pacient cu cont propriu -> primește notificări de la el */
    val isCaregiverOfLinked: Boolean get() = isOwner && patientLinked == true
    /** alarmele acestui profil sună pe telefonul ăsta (nu la aparținătorul unui pacient cu cont) */
    val ringsHere: Boolean get() = !isOwner || patientLinked != true
    fun can(perm: String): Boolean = isOwner || when (perm) {
        "meds" -> permissions?.meds == true
        "alarms" -> permissions?.alarms == true
        "stock" -> permissions?.stock == true || permissions?.meds == true
        else -> false
    }
}

/** O mișcare de stoc (istoric). type: initial | pharmacy | drawer | dose | adjust */
data class StockMove(
    val id: Long? = null,
    val type: String? = null,
    val deltaHome: Double? = null,
    val deltaDrawer: Double? = null,
    val homeAfter: Double? = null,
    val drawerAfter: Double? = null,
    val note: String? = null,
    val userName: String? = null,
    val createdAt: String? = null,
)

data class PinAccountResponse(val phone: String? = null, val pin: String? = null)
data class InviteResponse(val code: String? = null, val expiresInDays: Int? = null)
data class JoinResponse(val profile: Profile? = null)

data class Schedule(
    val id: Long? = null,
    val frequencyType: String? = null,
    val times: JsonElement? = null,
    val daysOfWeek: JsonElement? = null,
)

data class Medication(
    val id: Long? = null,
    val patientProfileId: Long? = null,
    val name: String? = null,
    val form: String? = null,
    val strength: String? = null,
    val quantityPerDose: Double? = null,
    val unit: String? = null,
    val stockCurrent: Double? = null,
    val stockMinThreshold: Double? = null,
    val drawerStock: Double? = null,
    val drawerMinThreshold: Double? = null,
    val compartment: Int? = null,
    /** sertarele în care e pus medicamentul (ora vine de la sertar) */
    val slots: List<Int>? = null,
    val notes: String? = null,
    val schedule: Schedule? = null,
) {
    /** toate sertarele medicamentului */
    val slotList: List<Int>
        get() = slots?.filter { it in 1..3 }?.takeIf { it.isNotEmpty() }
            ?: listOfNotNull(compartment?.takeIf { it in 1..3 }).ifEmpty { listOf(1) }

    /** primul sertar (pentru afișări scurte) */
    val slot: Int get() = slotList.first()

    /** ACASĂ (cutia de la farmacie) */
    val home: Double get() = stockCurrent ?: 0.0
    /** ÎN CUTIA MedTrack (sertare) */
    val box: Double get() = drawerStock ?: 0.0
    val perDose: Double get() = quantityPerDose ?: 1.0
    val doseLabel: String get() = "${perDose.fmt()} ${unit ?: "buc"}"
    val cleanNotes: String
        get() = notes.orEmpty().replace(Regex("""^Sertar\s*[1-3]\s*(\([^)]*\))?\s*[-•|]?\s*""", RegexOption.IGNORE_CASE), "").trim()
}

/** Sertarul = una din cele 3 alarme ale zilei: nume, oră, zile, pornit/oprit. */
data class Drawer(
    val slot: Int = 1,
    val name: String? = null,
    val defaultTime: String? = null,
    val enabled: JsonElement? = null,
    val daysOfWeek: JsonElement? = null,
) {
    val isOn: Boolean
        get() = enabled?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive?.let {
            if (it.isBoolean) it.asBoolean else it.asString != "0" && it.asString != "false"
        } ?: true
    val time: String get() = defaultTime?.take(5) ?: "08:00"
    /** sună azi? (zile goale = zilnic) */
    fun ringsOn(dayOfWeek: Int) = isOn && dayOfWeek in days
    val days: List<Int>
        get() = daysOfWeek.asStringList().mapNotNull { it.toDoubleOrNull()?.toInt() }.ifEmpty { ALL_DAYS }
    val label: String get() = name ?: "Sertar $slot"
}

data class DayStat(val date: String? = null, val taken: Int? = null, val total: Int? = null, val percent: Int? = null)
data class DoseRec(
    val id: Long? = null, val medicationId: Long? = null, val status: String? = null,
    val actionTime: String? = null, val slot: Int? = null, val doseDate: String? = null,
)

/** Rețetă ridicată: perioada (days / until) e calculată de server din doza zilnică. */
data class Prescription(
    val id: Long? = null,
    val pickedAt: String? = null,
    val quantity: Double? = null,
    val days: Int? = null,
    val until: String? = null,
    val note: String? = null,
    val userName: String? = null,
)
data class TakenSlot(val slot: Int = 0, val time: String? = null)

data class History(
    val days: List<DayStat>? = null,
    val todayTakenMedicationIds: List<Long>? = null,
    val todayTakenSlots: List<Int>? = null,
    val todayTaken: List<TakenSlot>? = null, // sertar + ora alarmei confirmate (null = oră necunoscută)
    val recent: List<DoseRec>? = null,
)

val ALL_DAYS = listOf(1, 2, 3, 4, 5, 6, 7)

/** Alarmă suplimentară: sună DOAR pe telefon, fără cutie și fără stoc (ex. un tratament scurt cât ești răcit). */
data class ExtraAlarm(
    val id: Long? = null,
    val label: String? = null,
    val time: String? = null,
    val daysOfWeek: List<Int>? = null,
    val until: String? = null,
    val enabled: Boolean? = null,
) {
    val isOn: Boolean get() = enabled != false
    val hhmm: String get() = time?.take(5) ?: "08:00"
    /** zile goale = zilnic */
    val days: List<Int> get() = daysOfWeek.orEmpty().filter { it in 1..7 }.ifEmpty { ALL_DAYS }
    val untilDate: java.time.LocalDate? get() = until?.take(10)?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
    /** a trecut ultima zi: nu mai sună */
    val expired: Boolean get() = untilDate?.isBefore(java.time.LocalDate.now()) == true
}
val DEFAULT_DRAWERS = listOf(
    Drawer(1, "Dimineață", "08:00"),
    Drawer(2, "Prânz", "13:00"),
    Drawer(3, "Seară", "20:00"),
)

fun Double.fmt(): String = if (this % 1.0 == 0.0) toLong().toString() else toString()

/** Acceptă atât un array JSON, cât și un string care conține un array JSON ("[1,2]"). */
fun JsonElement?.asStringList(): List<String> {
    if (this == null || isJsonNull) return emptyList()
    val arr = when {
        isJsonArray -> asJsonArray
        isJsonPrimitive && asString.trim().startsWith("[") ->
            runCatching { JsonParser.parseString(asString).asJsonArray }.getOrNull()
        else -> null
    } ?: return emptyList()
    return arr.filter { !it.isJsonNull }.map { it.asString }
}

/* ------------------------------------------------------------------
 * Retrofit – API-ul https://medtrackapp.aitdigital.ro/api
 * ------------------------------------------------------------------ */

typealias Json = Map<String, Any?>

@JvmSuppressWildcards
interface MedTrackApi {
    @POST("login") suspend fun login(@Body body: Json): AuthResponse
    @POST("register") suspend fun register(@Body body: Json): AuthResponse
    @POST("login-pin") suspend fun loginPin(@Body body: Json): AuthResponse
    @POST("logout") suspend fun logout(): JsonElement
    @GET("user") suspend fun me(): User
    @PUT("user") suspend fun updateUser(@Body body: Json): UserResponse
    @POST("user/password") suspend fun changePassword(@Body body: Json): JsonElement

    @GET("profiles") suspend fun profiles(): List<Profile>
    @POST("profiles") suspend fun createProfile(@Body body: Json): JsonElement
    @PUT("profiles/{id}") suspend fun updateProfile(@Path("id") id: Long, @Body body: Json): JsonElement
    @DELETE("profiles/{id}") suspend fun deleteProfile(@Path("id") id: Long): JsonElement
    @POST("profiles/{id}/invite") suspend fun invite(@Path("id") id: Long): InviteResponse
    @POST("profiles/join") suspend fun joinProfile(@Body body: Json): JoinResponse
    @PUT("profiles/{id}/permissions") suspend fun setPermissions(@Path("id") id: Long, @Body body: Json): JsonElement
    @PUT("profiles/{id}/box-settings") suspend fun setBoxSettings(@Path("id") id: Long, @Body body: Json): JsonElement
    @DELETE("profiles/{id}/patient") suspend fun unlinkPatient(@Path("id") id: Long): JsonElement
    @POST("profiles/{id}/patient-account") suspend fun patientAccount(@Path("id") id: Long, @Body body: Json): PinAccountResponse

    @GET("medications") suspend fun medications(@Query("profile_id") profileId: Long? = null): List<Medication>
    @POST("medications") suspend fun createMedication(@Body body: Json): JsonElement
    @PUT("medications/{id}") suspend fun updateMedication(@Path("id") id: Long, @Body body: Json): JsonElement
    @DELETE("medications/{id}") suspend fun deleteMedication(@Path("id") id: Long): JsonElement
    @POST("medications/{id}/transfer") suspend fun transferMedication(@Path("id") id: Long, @Body body: Json): JsonElement
    @POST("medications/{id}/refill") suspend fun refill(@Path("id") id: Long, @Body body: Json): JsonElement
    @POST("medications/{id}/stock-adjust") suspend fun stockAdjust(@Path("id") id: Long, @Body body: Json): JsonElement
    @POST("medications/{id}/prescription") suspend fun prescription(@Path("id") id: Long, @Body body: Json): JsonElement
    @GET("medications/{id}/prescriptions") suspend fun prescriptions(@Path("id") id: Long): List<Prescription>
    @POST("medications/{id}/load-box") suspend fun loadBox(@Path("id") id: Long, @Body body: Json): JsonElement
    @GET("medications/{id}/stock-history") suspend fun stockHistory(@Path("id") id: Long): List<StockMove>

    @POST("doses/action") suspend fun doseAction(@Body body: Json): JsonElement
    @GET("doses/history") suspend fun history(@Query("profile_id") profileId: Long? = null): History

    @GET("drawers") suspend fun drawers(@Query("profile_id") profileId: Long? = null): List<Drawer>
    @PUT("drawers/{slot}") suspend fun updateDrawer(@Path("slot") slot: Int, @Query("profile_id") profileId: Long?, @Body body: Json): JsonElement
    /** comenzi spre cutie: serverul verifică accesul și le publică pe MQTT */
    @POST("box/publish") suspend fun boxPublish(@Body body: Json): JsonElement
    @POST("box/pair") suspend fun boxPair(@Body body: Json): JsonElement

    @GET("extra-alarms") suspend fun extraAlarms(@Query("profile_id") profileId: Long? = null): List<ExtraAlarm>
    @POST("extra-alarms") suspend fun createExtraAlarm(@Body body: Json): JsonElement
    @PUT("extra-alarms/{id}") suspend fun updateExtraAlarm(@Path("id") id: Long, @Body body: Json): JsonElement
    @DELETE("extra-alarms/{id}") suspend fun deleteExtraAlarm(@Path("id") id: Long): JsonElement

    companion object {
        const val BASE_URL = "https://medtrackapp.aitdigital.ro/api/"

        val gson: Gson = GsonBuilder()
            .setFieldNamingPolicy(FieldNamingPolicy.LOWER_CASE_WITH_UNDERSCORES)
            .serializeNulls()
            .create()

        fun create(token: () -> String?): MedTrackApi {
            val client = OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .addInterceptor { chain ->
                    val req = chain.request().newBuilder()
                        .header("Accept", "application/json")
                        .apply { token()?.let { header("Authorization", "Bearer $it") } }
                        .build()
                    chain.proceed(req)
                }
                .build()
            return Retrofit.Builder()
                .baseUrl(BASE_URL)
                .client(client)
                .addConverterFactory(GsonConverterFactory.create(gson))
                .build()
                .create(MedTrackApi::class.java)
        }
    }
}

/** Mesajul de eroare trimis de Laravel ({"message": "..."}), sau unul generic. */
fun Throwable.userMessage(fallback: String): String {
    if (this is HttpException) {
        val raw = response()?.errorBody()?.string()
        val obj = runCatching { JsonParser.parseString(raw).asJsonObject }.getOrNull()
        val msg = obj?.get("message")?.takeIf { it.isJsonPrimitive }?.asString
        val detail = obj?.get("error")?.takeIf { it.isJsonPrimitive }?.asString
        if (!msg.isNullOrBlank()) return if (detail.isNullOrBlank()) msg else "$msg\n\n$detail"
    }
    return fallback
}
