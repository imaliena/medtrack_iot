// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.

package ro.aitdigital.medtrack

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import retrofit2.HttpException
import ro.aitdigital.medtrack.alarm.AlarmActivity
import ro.aitdigital.medtrack.alarm.AlarmInfo
import ro.aitdigital.medtrack.alarm.AlarmScheduler
import ro.aitdigital.medtrack.alarm.Notifs
import ro.aitdigital.medtrack.data.*
import ro.aitdigital.medtrack.iot.Pillbox
import java.time.LocalDate
import java.time.LocalTime

/** Starea și acțiunile întregii aplicații (un singur ViewModel, simplu). */
class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx get() = getApplication<Application>()
    private val api get() = Repo.api
    private val prefs get() = Repo.prefs

    // ---- stare ----
    var booting by mutableStateOf(true); private set
    var user by mutableStateOf<User?>(null); private set
    var needsProfile by mutableStateOf(false); private set
    /** toți pacienții la care am acces (ca aparținător sau ca pacient) */
    var profiles by mutableStateOf<List<Profile>>(emptyList()); private set
    /** pacientul afișat acum */
    var profile by mutableStateOf<Profile?>(null); private set
    /** cod de invitație afișat aparținătorului (nume pacient, cod) */
    var inviteShown by mutableStateOf<Pair<String, String>?>(null)
    /** contul de pacient creat / PIN nou: (nume, telefon, PIN) */
    var pinShown by mutableStateOf<Triple<String, String, String>?>(null)
    var meds by mutableStateOf<List<Medication>>(emptyList()); private set
    var drawers by mutableStateOf(DEFAULT_DRAWERS); private set
    /** alarme suplimentare (doar telefon) ale profilului curent; null = încă necitite de pe server */
    var extraAlarms by mutableStateOf<List<ro.aitdigital.medtrack.data.ExtraAlarm>?>(null); private set
    var takenMedIds by mutableStateOf<Set<Long>>(emptySet()); private set
    /** sertarele confirmate azi (de pe server: telefon sau cutie) */
    var takenSlots by mutableStateOf<Set<Int>>(emptySet()); private set
    var doneDrawers by mutableStateOf<Set<Int>>(emptySet()); private set
    var week by mutableStateOf(List(7) { 0 }); private set
    var refreshing by mutableStateOf(false); private set
    var busy by mutableStateOf(false); private set

    var box by mutableStateOf(Pillbox.Status()); private set
    var hasPhysicalBox by mutableStateOf(prefs.hasPhysicalBox); private set
    var darkMode by mutableStateOf(prefs.darkMode); private set
    var ringingSlot by mutableStateOf<Int?>(null); private set
    /** cutia pacientului ales (fiecare pacient are cutia lui, salvată pe server); null = fără cutie */
    var boxId by mutableStateOf(prefs.boxId); private set
    /** cutiile pacienților cu telefonul lor (urmărite de aparținător) care sunt online */
    var careOnline by mutableStateOf<Set<String>>(emptySet()); private set
    /** cutia pacientului afișat e online? (a mea: direct; a unui pacient cu telefonul lui: prin aparținător) */
    fun boxOnlineNow(): Boolean {
        val cur = profile ?: return box.boxOnline
        return box.boxOnline || (cur.boxId != null && cur.boxId in careOnline)
    }
    /** cutie tocmai asociată / mutată: se alege pacientul căruia îi aparține (dialog) */
    var boxAssign by mutableStateOf<String?>(null)
    var lastEvent by mutableStateOf<String?>(null); private set

    /** mesaj afișat într-un dialog (titlu, text) */
    var message by mutableStateOf<Pair<String, String>?>(null)

    init {
        viewModelScope.launch {
            if (prefs.token != null) {
                try {
                    user = api.me(); refresh()
                } catch (e: HttpException) {
                    if (e.code() == 401) prefs.clearSession() else refresh()
                } catch (e: Exception) {
                    refresh() // offline – afișăm din cache
                }
            }
            booting = false
        }
        Pillbox.setBox(prefs.boxId)
        Pillbox.connect()
        viewModelScope.launch { Pillbox.status.collect { box = it } }
        viewModelScope.launch { Pillbox.careOnline.collect { careOnline = it } }
        viewModelScope.launch { Pillbox.events.collect { onBoxEvent(it) } }
        viewModelScope.launch { Pillbox.boxSchedule.collect { onBoxSchedule(it) } }
        viewModelScope.launch { Pillbox.boxTaken.collect { onBoxTaken(it) } }
        viewModelScope.launch { Pillbox.sendErrors.collect { say("Comanda nu a ajuns la cutie", it) } }
        viewModelScope.launch { while (true) { delay(60_000); if (user != null) Repo.syncPending() } }
    }

    private fun say(title: String, text: String) { message = title to text }

    private fun run(errorText: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            busy = true
            try { block() } catch (e: Exception) { say("Eroare", e.userMessage(errorText)) }
            busy = false
        }
    }

    // ================= Cont =================
    fun login(email: String, password: String) {
        if (email.isBlank() || password.isBlank()) return say("Eroare", "Te rugăm să completezi toate câmpurile.")
        run("Autentificare eșuată") { onAuth(api.login(mapOf("email" to email.trim(), "password" to password))) }
    }

    /** Pacient: telefon + PIN primite de la aparținător. */
    fun loginPin(phone: String, pin: String) {
        if (phone.filter(Char::isDigit).length < 9 || pin.length != 4) return say("Date incomplete", "Scrie numărul de telefon și PIN-ul de 4 cifre.")
        run("Nu am putut intra.") { onAuth(api.loginPin(mapOf("phone" to phone, "pin" to pin))) }
    }

    fun register(name: String, email: String, password: String, confirm: String) {
        if (name.isBlank() || email.isBlank() || password.isBlank()) return say("Eroare", "Toate câmpurile sunt obligatorii.")
        if (password != confirm) return say("Eroare", "Parolele nu coincid.")
        run("Înregistrare eșuată") {
            onAuth(api.register(mapOf("name" to name.trim(), "email" to email.trim(), "password" to password, "password_confirmation" to confirm)))
        }
    }

    private suspend fun onAuth(r: AuthResponse) {
        prefs.token = r.token
        user = r.user
        refresh()
    }

    fun logout() = viewModelScope.launch {
        runCatching { api.logout() }
        AlarmScheduler.cancelAll(ctx)
        prefs.clearSession()
        ro.aitdigital.medtrack.care.Care.sync(ctx, emptyList())
        user = null; meds = emptyList(); needsProfile = false; profiles = emptyList(); profile = null; extraAlarms = null
    }

    fun createProfile(forSelf: Boolean, name: String, relationship: String) {
        if (!forSelf && (name.isBlank() || relationship.isBlank()))
            return say("Eroare", "Numele și relația sunt obligatorii pentru pacient.")
        run("Nu s-a putut crea profilul.") {
            api.createProfile(if (forSelf) mapOf("name" to "Eu", "relationship" to "Self") else mapOf("name" to name, "relationship" to relationship))
            refresh()
        }
    }

    /** Pacientul intră cu codul primit de la aparținător. */
    fun joinWithCode(code: String, onDone: () -> Unit = {}) {
        if (code.filter(Char::isDigit).length != 6) return say("Cod invalid", "Codul are 6 cifre. Îl găsești în aplicația aparținătorului.")
        run("Nu am putut folosi codul.") {
            val r = api.joinProfile(mapOf("code" to code.filter(Char::isDigit)))
            r.profile?.id?.let { prefs.currentProfileId = it }
            refresh().join()
            say("Cont legat ✓", "Ești acum legat de ${r.profile?.name ?: "profilul"} administrat de ${r.profile?.caregiverName ?: "aparținător"}.")
            onDone()
        }
    }

    // ================= Aparținător: pacienți, invitații, permisiuni =================
    fun selectProfile(id: Long) {
        prefs.currentProfileId = id
        profile = profiles.firstOrNull { it.id == id }
        applyActiveBox()
        extraAlarms = null // se citesc din nou pentru pacientul ales
        refresh()
    }

    fun addPatient(name: String, relationship: String, onDone: () -> Unit) {
        if (name.isBlank()) return say("Lipsește numele", "Scrie numele pacientului.")
        run("Nu s-a putut adăuga pacientul.") {
            api.createProfile(mapOf("name" to name.trim(), "relationship" to relationship.trim().ifBlank { "Pacient" }))
            refresh().join(); onDone()
        }
    }

    fun invite(p: Profile) = run("Nu s-a putut genera codul.") {
        val r = api.invite(p.id!!)
        inviteShown = (p.name ?: "Pacient") to (r.code ?: "")
        refresh()
    }

    /** Aparținătorul creează contul pacientului (telefon + PIN generat) sau îi dă un PIN nou. */
    fun createPatientAccount(p: Profile, phone: String, onDone: () -> Unit) {
        if (phone.filter(Char::isDigit).length < 9) return say("Telefon invalid", "Scrie numărul de telefon al pacientului, ex. 07xx xxx xxx.")
        run("Nu s-a putut crea contul pacientului.") {
            val r = api.patientAccount(p.id!!, mapOf("phone" to phone))
            pinShown = Triple(p.name ?: "Pacient", r.phone ?: phone, r.pin ?: "")
            onDone(); refresh()
        }
    }

    fun setPermission(p: Profile, perm: String, value: Boolean) = run("Nu s-a putut salva permisiunea.") {
        api.setPermissions(p.id!!, mapOf(perm to value))
        refresh()
    }

    /** Setările cutiei (lumină noaptea, volum, sonerie, vibrație, beculeț); se trimit apoi la cutie. */
    fun setBoxSetting(key: String, value: Any) {
        val cur = profile ?: return
        run("Nu s-a putut salva setarea cutiei.") {
            api.setBoxSettings(cur.id!!, mapOf(key to value))
            refresh()
        }
    }

    // ---- Import medicamente de la alt pacient (ex. adăugate din greșeală la profilul propriu) ----
    var importSource by mutableStateOf<List<Medication>?>(null); private set

    fun loadImportSource(fromProfileId: Long) {
        importSource = null
        run("Nu s-au putut citi medicamentele.") { importSource = api.medications(fromProfileId) }
    }

    fun importMeds(ids: Set<Long>, move: Boolean, onDone: () -> Unit) {
        val to = profile?.id ?: return
        if (ids.isEmpty()) return say("Nimic selectat", "Bifează medicamentele pe care vrei să le aduci.")
        if (!allowed("meds")) return
        run(if (move) "Nu s-au putut muta medicamentele." else "Nu s-au putut copia medicamentele.") {
            ids.forEach { api.transferMedication(it, mapOf("profile_id" to to, "mode" to if (move) "move" else "copy")) }
            refresh().join()
            onDone()
            say(
                if (move) "Medicamente mutate" else "Medicamente copiate",
                if (move) "Au trecut la ${profile?.name ?: "acest pacient"} cu tot cu stoc și istoric."
                else "Au fost adăugate la ${profile?.name ?: "acest pacient"} cu stocul 0. Adaugă rețeta din pagina fiecăruia.",
            )
        }
    }

    fun unlinkPatient(p: Profile) = run("Nu s-a putut deconecta pacientul.") {
        api.unlinkPatient(p.id!!); refresh()
    }

    fun deletePatient(p: Profile) = run("Nu s-a putut șterge pacientul.") {
        api.deleteProfile(p.id!!)
        if (prefs.currentProfileId == p.id) prefs.currentProfileId = null
        refresh()
    }

    /** Pacientul nu poate modifica decât ce i-a permis aparținătorul. */
    fun can(perm: String) = profile?.can(perm) ?: true

    private fun allowed(perm: String): Boolean {
        if (can(perm)) return true
        val what = mapOf("meds" to "medicamentele", "alarms" to "orele alarmelor", "stock" to "stocul")[perm] ?: perm
        say("Fără permisiune", "Doar ${profile?.caregiverName ?: "aparținătorul"} poate modifica $what. Îi poți cere permisiunea din aplicația lui (Cont → Pacienți).")
        return false
    }

    fun saveAccount(first: String, last: String, email: String, phone: String, doctor: String) {
        if (email.isBlank()) return say("Email necesar", "Te rugăm să introduci o adresă de email validă.")
        run("Nu s-au putut salva datele contului.") {
            val r = api.updateUser(mapOf(
                "first_name" to first.trim().ifBlank { null }, "last_name" to last.trim().ifBlank { null },
                "email" to email.trim(), "phone" to phone.trim().ifBlank { null }, "family_doctor" to doctor.trim().ifBlank { null },
            ))
            r.user?.let { user = it }
            say("Salvat", "Datele contului au fost actualizate.")
        }
    }

    fun changePassword(current: String, new: String, confirm: String, onDone: () -> Unit) {
        if (current.isBlank() || new.isBlank()) return say("Câmpuri lipsă", "Completează parola actuală și parola nouă.")
        if (new.length < 6) return say("Parolă prea scurtă", "Parola nouă trebuie să aibă cel puțin 6 caractere.")
        if (new != confirm) return say("Nu coincid", "Confirmarea parolei nu corespunde cu parola nouă.")
        run("Parola actuală nu este corectă.") {
            api.changePassword(mapOf("current_password" to current, "password" to new, "password_confirmation" to confirm))
            onDone(); say("Parolă actualizată", "Noua parolă a fost salvată cu succes.")
        }
    }

    fun toggleTheme(systemDark: Boolean) {
        val next = !(darkMode ?: systemDark)
        prefs.darkMode = next; darkMode = next
    }

    fun toggleBoxMode() {
        hasPhysicalBox = !hasPhysicalBox; prefs.hasPhysicalBox = hasPhysicalBox
    }

    // ================= Date =================
    fun refresh() = viewModelScope.launch {
        refreshing = true
        if (hasPhysicalBox) Pillbox.connect() // reîncearcă dacă prima conectare a eșuat
        try {
            Repo.syncPending()
            val list = runCatching { api.profiles() }
            if (list.getOrNull()?.isEmpty() == true) { needsProfile = true; return@launch }
            needsProfile = false
            list.getOrNull()?.let { all ->
                profiles = all
                val cur = all.firstOrNull { it.id == prefs.currentProfileId }
                    ?: all.firstOrNull { !it.isOwner } ?: all.first()
                profile = cur
                prefs.currentProfileId = cur.id
                ro.aitdigital.medtrack.care.Care.sync(ctx, all)
                // cutia asociată înainte doar pe telefon (versiunile vechi): trece la pacientul ales
                // (o singură dată; altfel o cutie dezasociată s-ar lega la loc singură)
                val legacy = prefs.boxId.takeIf { !prefs.boxMigrated }
                if (legacy != null && all.none { it.boxId == legacy } && cur.ringsHere && cur.boxId == null &&
                    runCatching { api.updateProfile(cur.id!!, mapOf("box_id" to legacy)) }.isSuccess
                ) profile = cur.copy(boxId = legacy).also { c -> profiles = all.map { if (it.id == c.id) c else it } }
                prefs.boxMigrated = true
                applyActiveBox()
            }
            val pid = profile?.id

            val m = async { Repo.medications(pid) }
            val d = async { runCatching { api.drawers(pid) }.getOrNull() }
            val h = async { runCatching { api.history(pid) }.getOrNull() }
            val x = async { runCatching { api.extraAlarms(pid) }.getOrNull() }
            meds = m.await()
            x.await()?.let { extraAlarms = it }
            d.await()?.takeIf { it.isNotEmpty() }?.let { drawers = it.sortedBy { x -> x.slot } }
            h.await()?.let { hist ->
                takenMedIds = hist.todayTakenMedicationIds.orEmpty().toSet()
                // dozele confirmate azi (pe alt telefon / cutie): nu mai sună azi la ora respectivă
                val listed = hist.todayTaken
                // confirmările vechi, fără oră (versiunea dinainte, teste), nu mai blochează alarmele
                if (listed != null) listed.filter { it.time != null }.forEach { prefs.markDrawerDone(pid, it.slot, it.time) }
                else hist.todayTakenSlots.orEmpty().forEach { prefs.markDrawerDone(pid, it, null) } // server vechi
                hist.days?.takeIf { it.size == 7 }?.let { days -> week = days.map { it.percent ?: 0 } }
            }
            doneDrawers = doneNow()
            takenSlots = doneDrawers
            rescheduleAlarms()
            publishScheduleToBox()
            // aparținător: verifică imediat dacă pacienții au luat/nu au luat dozele
            launch { runCatching { ro.aitdigital.medtrack.care.Care.check(ctx) } }
        } catch (e: HttpException) {
            if (e.code() == 401) { prefs.clearSession(); user = null }
        } catch (_: Exception) {
        } finally {
            refreshing = false
        }
    }

    /**
     * Alarmele telefonului = sertarele pornite cu medicamente, pentru profilurile „de pe telefonul ăsta”
     * (pacientul însuși / profilul propriu; nu la aparținătorul unui pacient cu cont).
     */
    private suspend fun rescheduleAlarms() {
        val ringing = profiles.filter { it.ringsHere }.mapNotNull { it.id }
        val plans = ringing.flatMap { pid ->
            val saved = AlarmScheduler.savedPlans().filter { it.profileId == pid }
            // are cutie și a ales „doar pe cutie”: telefonul arată doar o notificare simplă
            val pr = profiles.firstOrNull { it.id == pid }
            val hasBox = pr?.boxId != null
            val quiet = hasBox && pr?.permissions?.phoneAlarm == false
            val box = if (pid == profile?.id) AlarmScheduler.plansFor(pid, drawers, meds, quiet)
            else runCatching { AlarmScheduler.plansFor(pid, api.drawers(pid), api.medications(pid), quiet) }
                .getOrElse { saved.filter { it.extraId == null } }
            // alarmele suplimentare: dacă serverul nu răspunde, le păstrăm pe cele salvate
            val cur = extraAlarms
            val extra = if (pid == profile?.id && cur != null) AlarmScheduler.plansForExtras(pid, cur)
            else runCatching { AlarmScheduler.plansForExtras(pid, api.extraAlarms(pid)) }
                .getOrElse { saved.filter { it.extraId != null } }
            box + extra
        }
        Repo.alarmMedications(ringing) // cache pentru afișare offline
        AlarmScheduler.rescheduleAll(ctx, plans)
    }

    /** Cutia primește programul complet (sertare, ore, zile, medicamente) și sună singură la oră. */
    private fun publishScheduleToBox() {
        val cur = profile ?: return
        // cutia pacientului: a mea dacă sună aici, altfel cea raportată de pacient (aparținătorul o poate actualiza și el)
        val target = cur.boxId ?: return // cutia acestui pacient (nu a altuia de pe același telefon)
        val json = com.google.gson.JsonObject().apply {
            addProperty("v", System.currentTimeMillis() / 1000)
            addProperty("src", "app")
            addProperty("lock", if (cur.permissions?.boxMenu == false) 1 else 0) // doar OK pe cutie
            val bs = cur.boxSettings ?: ro.aitdigital.medtrack.data.BoxSettings()
            add("cfg", com.google.gson.JsonObject().apply {
                addProperty("night", bs.night ?: 10) // % (100 = ca ziua)
                addProperty("vol", bs.volume ?: 100) // %
                addProperty("sound", if (bs.sound != false) 1 else 0)
                addProperty("vib", 0) // modulul de vibrații nu mai e montat
                addProperty("led", if (bs.led != false) 1 else 0)
            })
            add("d", com.google.gson.JsonArray().apply {
                drawers.forEach { dr ->
                    add(com.google.gson.JsonObject().apply {
                        addProperty("s", dr.slot)
                        addProperty("n", dr.label.boxText().take(20))
                        addProperty("t", dr.time)
                        add("days", com.google.gson.JsonArray().apply { dr.days.forEach { add(it) } })
                        addProperty("on", if (dr.isOn) 1 else 0)
                        addProperty("m", medsIn(dr.slot).joinToString(", ") { it.name.orEmpty() }.boxText().take(60))
                    })
                }
            })
        }
        Pillbox.publishSchedule(json.toString(), target)
    }

    /** Programul schimbat din meniul cutiei (SET / + / −) ajunge pe server și în aplicație. */
    private fun onBoxSchedule(j: com.google.gson.JsonObject) {
        val v = j["v"]?.asLong ?: return
        if (j["src"]?.asString != "box" || v <= prefs.boxScheduleVersion) return
        prefs.boxScheduleVersion = v
        val cur = profile ?: return
        viewModelScope.launch {
            runCatching {
                j["d"]?.asJsonArray?.forEach { e ->
                    val o = e.asJsonObject
                    val slot = o["s"].asInt
                    val old = drawer(slot)
                    val time = o["t"]?.asString ?: return@forEach
                    val on = (o["on"]?.asInt ?: 1) == 1
                    if (time != old.time || on != old.isOn)
                        api.updateDrawer(slot, cur.id, mapOf("default_time" to time, "enabled" to on))
                }
                lastEvent = "Ora sertarelor actualizată din meniul cutiei"
                refresh()
            }
        }
    }

    /** Confirmare făcută pe cutie (eventual cât telefonul era offline): o salvăm pentru ziua ei. */
    private fun onBoxTaken(t: Pillbox.BoxTaken) {
        val today = LocalDate.now().toString()
        if (t.date < LocalDate.now().minusDays(2).toString()) return
        viewModelScope.launch {
            runCatching {
                api.doseAction(mapOf("compartment" to t.slot, "action" to "taken", "date" to t.date, "profile_id" to profile?.id,
                    "alarm_time" to (t.at ?: drawer(t.slot).time)))
            }
            if (t.date == today) prefs.markDrawerDone(profile?.id, t.slot, t.at ?: drawer(t.slot).time)
            refresh()
        }
    }

    fun medsIn(slot: Int) = meds.filter { slot in it.slotList }
    fun drawer(slot: Int) = drawers.firstOrNull { it.slot == slot } ?: DEFAULT_DRAWERS[slot - 1]
    fun slotTime(slot: Int) = drawer(slot).time
    fun isSlotTaken(slot: Int) = slot in takenSlots || slot in doneDrawers

    /** Sertarele pacientului afișat confirmate azi pentru ora lor actuală. */
    private fun doneNow(): Set<Int> = (1..3).filter { prefs.isDrawerDone(profile?.id, it, drawer(it).time) }.toSet()

    /** Sertarele care sună azi (pornite, cu medicamente, ziua potrivită). */
    fun todaySlots(): List<Int> {
        val dow = LocalDate.now().dayOfWeek.value
        return drawers.filter { it.ringsOn(dow) && medsIn(it.slot).isNotEmpty() }.map { it.slot }
    }

    /** progres azi: sertare confirmate / sertare de azi */
    fun todayProgress(): Pair<Int, Int> {
        val slots = todaySlots()
        return slots.count { isSlotTaken(it) } to slots.size
    }

    /** Câte bucăți ia pe zi, în medie (doza × sertarele pornite în care e pus, după zilele lor). */
    fun dailyQty(m: Medication): Double = m.perDose * drawers
        .filter { it.isOn && it.slot in m.slotList }
        .sumOf { it.days.size / 7.0 }

    /** Până când ajunge tot stocul (acasă + cutie); null = nu se ia (niciun sertar pornit). */
    fun lastsUntil(m: Medication): LocalDate? {
        val daily = dailyQty(m)
        if (daily <= 0) return null
        return LocalDate.now().plusDays(((m.home + m.box) / daily).toLong())
    }

    // ================= Medicamente =================
    fun saveMedication(
        id: Long?, name: String, form: String, strength: String, perDose: Double, unit: String,
        home: String, box: String, minStock: String, boxMin: String, slots: Set<Int>, notes: String,
        onSaved: (isNew: Boolean) -> Unit,
    ) {
        if (name.isBlank()) return say("Lipsește numele", "Scrie numele medicamentului.")
        if (slots.isEmpty()) return say("Alege sertarul", "Bifează cel puțin un sertar (momentul zilei) în care pui medicamentul.")
        if (!allowed("meds")) return
        run("A apărut o eroare la salvare.") {
            val profile = profile ?: return@run say("Eroare", "Nu ai niciun profil de pacient creat.")
            val body = mutableMapOf<String, Any?>(
                "patient_profile_id" to profile.id, "name" to name.trim(), "form" to form,
                "strength" to strength.trim().ifBlank { null }, "quantity_per_dose" to perDose, "unit" to unit,
                "stock_min_threshold" to minStock.toNumOr(5.0), "drawer_min_threshold" to boxMin.toNumOr(2.0),
                "slots" to slots.sorted(), "notes" to notes.trim().ifBlank { null },
            )
            if (id == null) { body["stock_home"] = home.toNumOr(0.0); body["stock_box"] = box.toNumOr(0.0) }
            if (id != null) api.updateMedication(id, body) else api.createMedication(body)
            refresh().join()
            onSaved(id == null)
        }
    }

    fun deleteMedication(m: Medication) = if (!allowed("meds")) Unit else run("Nu s-a putut șterge.") {
        api.deleteMedication(m.id ?: return@run); refresh()
    }

    // ================= Stoc: rețete, cutie, corecții =================
    var stockHistory by mutableStateOf<List<StockMove>>(emptyList()); private set
    var prescriptions by mutableStateOf<List<Prescription>>(emptyList()); private set
    var stockHistoryLoading by mutableStateOf(false); private set

    fun loadStockHistory(medId: Long) = viewModelScope.launch {
        stockHistoryLoading = true
        val a = async { runCatching { api.stockHistory(medId) }.getOrDefault(emptyList()) }
        val b = async { runCatching { api.prescriptions(medId) }.getOrDefault(emptyList()) }
        stockHistory = a.await(); prescriptions = b.await()
        stockHistoryLoading = false
    }

    /** Rețetă ridicată: se adaugă acasă; serverul calculează pe câte zile ajunge. */
    fun addPrescription(m: Medication, qty: String, note: String, onDone: () -> Unit) {
        val q = qty.toNum()?.takeIf { it > 0 } ?: return say("Cantitate invalidă", "Scrie câte bucăți ai ridicat.")
        if (!allowed("stock")) return
        run("Nu s-a putut salva rețeta.") {
            api.prescription(m.id!!, mapOf("quantity" to q, "note" to note.trim().ifBlank { null }))
            onDone(); refresh().join(); loadStockHistory(m.id).join()
            val until = prescriptions.firstOrNull()
            if (until?.days != null) say("Rețetă salvată", "${q.fmt()} ${m.unit} ajung pentru ${until.days} zile, până pe ${until.until}.")
        }
    }

    /** Pune în cutie: mută bucăți de acasă în cutia MedTrack. */
    fun loadBox(m: Medication, qty: String, onDone: () -> Unit) {
        val q = qty.toNum()?.takeIf { it > 0 } ?: return say("Cantitate invalidă", "Scrie câte bucăți pui în cutie.")
        if (!allowed("stock")) return
        run("Nu s-a putut actualiza cutia.") {
            api.loadBox(m.id!!, mapOf("quantity" to q))
            onDone(); refresh().join(); loadStockHistory(m.id)
        }
    }

    /** Corecție: cifrele exacte acasă / în cutie, cu motiv. */
    fun adjustStock(m: Medication, home: String, box: String, note: String, onDone: () -> Unit) {
        val h = home.toNum(); val b = box.toNum()
        if ((home.isNotBlank() && (h == null || h < 0)) || (box.isNotBlank() && (b == null || b < 0)))
            return say("Cantitate invalidă", "Introdu numere valide (0 sau mai mult).")
        if (!allowed("stock")) return
        run("Nu s-a putut corecta stocul.") {
            api.stockAdjust(m.id!!, mapOf("home" to h, "box" to b, "note" to note.trim().ifBlank { null }))
            refresh().join(); loadStockHistory(m.id); onDone()
        }
    }

    fun testPhoneAlarm() {
        AlarmScheduler.test(ctx)
        say("Test alarmă", "Blochează ecranul. Alarma va suna în 5 secunde, exact ca la ora unui medicament.")
    }

    // ================= Sertare = alarme =================
    fun renameDrawer(slot: Int, name: String, onDone: () -> Unit) {
        if (name.isBlank()) return
        if (!allowed("alarms")) return
        run("Nu s-a putut salva numele sertarului.") {
            api.updateDrawer(slot, profile?.id, mapOf("name" to name.trim()))
            refresh().join(); onDone()
        }
    }

    /** Ora și zilele sertarului (zile goale = zilnic). */
    fun saveDrawerAlarm(slot: Int, time: String, days: List<Int>, onDone: () -> Unit) =
        if (!allowed("alarms")) Unit else run("Nu s-a putut actualiza alarma.") {
            api.updateDrawer(slot, profile?.id, mapOf("default_time" to time, "days_of_week" to days.sorted(), "enabled" to true))
            refresh().join(); onDone()
        }

    fun toggleDrawer(slot: Int, on: Boolean) = if (!allowed("alarms")) Unit else run("Nu s-a putut schimba alarma.") {
        api.updateDrawer(slot, profile?.id, mapOf("enabled" to on))
        refresh()
    }

    // ================= Alarme suplimentare (doar telefon) =================
    /** Adaugă / modifică o alarmă suplimentară. until = ultima zi (yyyy-MM-dd) sau null = fără sfârșit. */
    fun saveExtraAlarm(id: Long?, label: String, time: String, days: List<Int>, until: String?, onDone: () -> Unit) {
        if (label.isBlank()) return say("Ce iei?", "Scrie ce trebuie luat, ex. „Nurofen 1 pastilă”.")
        if (!allowed("alarms")) return
        run("Nu s-a putut salva alarma.") {
            val body = mapOf(
                "profile_id" to profile?.id, "label" to label.trim().take(80), "time" to time,
                "days_of_week" to (if (days.size == 7) emptyList() else days.sorted()), "until" to until, "enabled" to true,
            )
            if (id == null) api.createExtraAlarm(body) else api.updateExtraAlarm(id, body)
            refresh().join(); onDone()
        }
    }

    fun toggleExtraAlarm(a: ro.aitdigital.medtrack.data.ExtraAlarm) = if (!allowed("alarms")) Unit else run("Nu s-a putut schimba alarma.") {
        api.updateExtraAlarm(a.id ?: return@run, mapOf("enabled" to !a.isOn))
        refresh()
    }

    fun deleteExtraAlarm(a: ro.aitdigital.medtrack.data.ExtraAlarm, onDone: () -> Unit) = if (!allowed("alarms")) Unit else run("Nu s-a putut șterge alarma.") {
        api.deleteExtraAlarm(a.id ?: return@run)
        refresh().join(); onDone()
    }

    /** Pune în cutie, pentru mai multe medicamente din același sertar. */
    fun loadDrawer(slot: Int, medIds: Set<Long>, qty: String, onDone: () -> Unit) {
        if (medIds.isEmpty()) return say("Alege medicamente", "Selectează cel puțin un medicament din listă.")
        val q = qty.toNum()?.takeIf { it > 0 } ?: return say("Cantitate invalidă", "Introdu un număr valid de bucăți.")
        if (!allowed("stock")) return
        run("Nu s-a putut încărca cutia.") {
            medIds.forEach { id -> api.loadBox(id, mapOf("quantity" to q)) }
            onDone(); refresh()
        }
    }

    /** Poți confirma doza cu cel mult 30 de minute înainte de oră (sau oricând dacă sună acum). */
    /** Prin atingere se poate confirma cu cel mult 15 minute înainte de ora sertarului (sau oricând după). null = se poate acum. */
    fun unlockTime(slot: Int): LocalTime? {
        val t = runCatching { LocalTime.parse(slotTime(slot)) }.getOrNull() ?: return null
        val unlock = if (t.toSecondOfDay() < 15 * 60) LocalTime.MIN else t.minusMinutes(15)
        return if (LocalTime.now() >= unlock || ringingSlot == slot) null else unlock
    }

    /** sună o alarmă de TEST: butoanele ei doar o opresc, nimic nu ajunge în baza de date */
    var ringingTest by mutableStateOf(false); private set

    fun confirmDrawer(slot: Int, action: String) {
        val label = drawer(slot).label
        if (ringingTest && ringingSlot == slot) {
            if (hasPhysicalBox) Pillbox.stopAlarm()
            ringingSlot = null; ringingTest = false
            lastEvent = "Test oprit: $label"
            return
        }
        if (action == "taken") unlockTime(slot)?.let {
            return say("Prea devreme", "Doza pentru $label este programată la ora ${slotTime(slot)}.\n" +
                "O poți confirma de aici începând cu ora $it (cu cel mult 15 minute înainte). Altfel se confirmă singură când deschizi sertarul, apeși OK pe cutie sau „Am luat” la alarmă.")
        }
        if (hasPhysicalBox) Pillbox.stopAlarm()
        ringingSlot = null
        if (action == "postponed") {
            AlarmScheduler.snooze(ctx, alarmInfo(slot))
            lastEvent = "Amânat 5 minute: $label"
        }
        val before = medsIn(slot)
        viewModelScope.launch {
            val synced = Repo.doseAction(slot, action, null, profile?.id, before.joinToString { it.name.orEmpty() }, alarmTime = drawer(slot).time)
            doneDrawers = doneNow()
            if (!synced && action == "taken") say("Notă", "Bifat local. Se va trimite la server când revine internetul.")
            if (action == "taken") checkStock(label, slot, before)
            refresh()
        }
    }

    /** Alerte după doză: reumple cutia / rețetă nouă la doctor */
    private fun checkStock(label: String, slot: Int, slotMeds: List<Medication>) {
        for (m in slotMeds) {
            val boxLeft = maxOf(0.0, m.box - m.perDose)
            val totalLeft = maxOf(0.0, m.home + m.box - m.perDose)
            if (boxLeft <= (m.drawerMinThreshold ?: 2.0))
                Notifs.stockAlert(ctx, "Reumple cutia · ${m.name}", "Mai sunt ${boxLeft.fmt()} ${m.unit} în cutie ($label). Pune din stocul de acasă.")
            if (totalLeft <= (m.stockMinThreshold ?: 5.0))
                Notifs.stockAlert(ctx, "Rețetă nouă · ${m.name}", "Mai ai în total ${totalLeft.fmt()} ${m.unit}. Programează vizita la doctor!")
        }
    }

    fun alarmInfo(slot: Int): AlarmInfo {
        val list = medsIn(slot)
        return AlarmInfo(
            slot = slot, time = slotTime(slot),
            medNames = list.joinToString(" + ") { it.name.orEmpty() }.ifBlank { drawer(slot).label },
            dose = when { list.size > 1 -> "${list.size} medicamente"; list.size == 1 -> list[0].doseLabel; else -> "1 doză" },
            scheduleId = list.firstOrNull()?.schedule?.id,
            profileId = profile?.id,
        )
    }

    fun openAlarmScreen(context: android.content.Context, slot: Int) = AlarmActivity.open(context, alarmInfo(slot))

    /**
     * Telefonul ascultă și comandă cutia pacientului afișat: „Sună acum”, oră, stare online, banner.
     * (și la aparținător, pentru pacientul cu telefonul lui)
     */
    private fun applyActiveBox() {
        val b = profile?.boxId
        boxId = b; prefs.boxId = b
        Pillbox.setBox(b)
    }

    /** Pacienții cărora le poate aparține o cutie asociată de pe telefonul ăsta. */
    val boxCandidates: List<Profile> get() = profiles.filter { it.ringsHere && it.id != null }

    /** Cutie găsită (QR / Bluetooth / Wi-Fi): cu mai mulți pacienți, întâi alegi al cui e. */
    fun pairBox(id: String) {
        val list = boxCandidates
        if (list.size > 1) boxAssign = id
        else (list.firstOrNull() ?: profile)?.let { assignBox(id, it) }
    }

    /** Cutia devine a pacientului ales (o cutie = un singur pacient). */
    fun assignBox(id: String, p: Profile) {
        boxAssign = null
        run("Nu s-a putut asocia cutia.") {
            profiles.filter { it.boxId == id && it.id != p.id }.forEach { api.updateProfile(it.id!!, mapOf("box_id" to null)) }
            api.updateProfile(p.id!!, mapOf("box_id" to id))
            if (!hasPhysicalBox) toggleBoxMode()
            if (p.id != profile?.id) { prefs.currentProfileId = p.id; extraAlarms = null }
            refresh().join()
            lastEvent = "Cutie asociată: $id"
            say("Cutie asociată ✓", "Cutia $id este acum a lui ${p.name ?: "pacientului"}. Primește doar programul și setările lui.")
        }
    }

    fun unpairBox() {
        val cur = profile ?: return
        run("Nu s-a putut dezasocia cutia.") {
            api.updateProfile(cur.id!!, mapOf("box_id" to null))
            refresh().join()
        }
    }

    fun testBox(slot: Int) {
        if (boxId == null) return say("Nicio cutie asociată", "Asociază întâi cutia din tab-ul Cutie → „Asociază cutia”.")
        val info = alarmInfo(slot)
        if (Pillbox.triggerAlarm(slot, info.medNames, info.dose, timeoutSec = 45, test = true)) {
            ringingSlot = slot; ringingTest = true; lastEvent = "Alarmă de test trimisă spre ${drawer(slot).label}"
        } else say("Se conectează…", "Conexiunea cu cutia se reface. Mai încearcă într-o secundă.")
    }

    fun syncClock() {
        val now = LocalTime.now().withSecond(0).withNano(0)
        if (Pillbox.syncTime()) {
            lastEvent = "Ora sincronizată pe cutie ($now)"
            say("Oră sincronizată", "Ora $now a fost trimisă pe ecranul cutiei.")
        } else say("Se conectează…", "Conexiunea cu cutia se reface.")
    }

    private fun onBoxEvent(ev: Pillbox.Event) {
        val label = "${drawer(ev.compartment).label} (Sertar ${ev.compartment})"
        when (ev.event) {
            "ALARM_STARTED" -> { ringingSlot = ev.compartment; ringingTest = ev.test; lastEvent = if (ev.test) "Test: sună pe $label" else "Sună pe $label" }
            "TAKEN", "MISSED" -> {
                ringingSlot = null; ringingTest = false
                val taken = ev.event == "TAKEN"
                if (ev.test) { // alarma de test nu e o doză: nu se salvează, nu scade din stoc
                    lastEvent = if (taken) "Test reușit: $label" else "Test încheiat: $label"
                    return
                }
                lastEvent = if (taken) "Confirmat pe cutie: $label (${ev.reactionTimeSec ?: 0}s)" else "Nepreluat la timp: $label"
                if (AlarmActivity.showing || user == null) return // ecranul de alarmă salvează singur
                viewModelScope.launch {
                    Repo.doseAction(ev.compartment, if (taken) "taken" else "unconfirmed", null, profile?.id,
                        medsIn(ev.compartment).joinToString { it.name.orEmpty() }, alarmTime = drawer(ev.compartment).time)
                    refresh()
                }
            }
        }
    }

    /** Ecranul cutiei știe doar litere fără diacritice: „Prânz” -> „Pranz”, „Seară” -> „Seara”. */
    private fun String.boxText(): String =
        java.text.Normalizer.normalize(this, java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "").filter { it.code in 32..126 }

    private fun String.toNumOr(d: Double) = replace(',', '.').trim().toDoubleOrNull() ?: d
    private fun String.toNum() = replace(',', '.').trim().toDoubleOrNull()
}
