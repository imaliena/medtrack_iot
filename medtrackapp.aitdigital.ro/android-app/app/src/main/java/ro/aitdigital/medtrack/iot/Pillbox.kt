// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.

package ro.aitdigital.medtrack.iot

import com.google.gson.JsonParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import ro.aitdigital.medtrack.data.userMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import org.eclipse.paho.client.mqttv3.IMqttActionListener
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.IMqttToken
import org.eclipse.paho.client.mqttv3.MqttException
import org.eclipse.paho.client.mqttv3.MqttAsyncClient
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import java.time.LocalDateTime
import kotlin.random.Random

/**
 * Legătura IoT cu cutia Smart Pillbox (ESP32) prin MQTT.
 * Fiecare cutie are un ID unic (ex. PB-A1B2C3) și topicuri proprii: upt/iot/pillbox/<ID>/...
 *   App  -> ESP32 : cmd/alarm, cmd/stop, cmd/time, cmd/pair_start, cmd/pair_verify
 *   ESP32 -> App  : events (ALARM_STARTED / TAKEN / MISSED), status (online/offline), pair (rezultat cod)
 * Topicuri comune pentru găsirea cutiilor din rețea: upt/iot/pillbox/discover/req|resp
 *
 * Aplicația doar ASCULTĂ pe MQTT. Comenzile (alarmă, program, asociere…) le trimite serverul
 * (POST /box/publish, /box/pair), după ce verifică dacă utilizatorul are acces la cutie.
 */
object Pillbox {
    // Broker MQTT privat EMQX Serverless (TLS + utilizator/parolă), același ca în sketch.ino
    private const val BROKER = "ssl://fa2012dd.ala.asia-southeast1.emqxsl.com:8883"
    private val MQTT_USER = ro.aitdigital.medtrack.BuildConfig.MQTT_USER // din local.properties / secrete GitHub
    private val MQTT_PASS = ro.aitdigital.medtrack.BuildConfig.MQTT_PASS
    private const val BASE = "upt/iot/pillbox"
    private const val DISCOVER_REQ = "$BASE/discover/req"
    private const val DISCOVER_RESP = "$BASE/discover/resp"
    /** confirmările pacientului, pentru aparținător: medtrack/profile/<id>/dose */
    private const val CARE_BASE = "medtrack/profile"

    /** Trimite o cerere la server (setat de Repo la pornire). Aruncă excepție dacă nu a reușit. */
    @Volatile var sender: (suspend (Map<String, Any?>) -> Unit)? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** erorile la trimiterea comenzilor (ex. fără internet), afișate de aplicație */
    private val _sendErrors = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val sendErrors: SharedFlow<String> = _sendErrors

    /**
     * Cererea pleacă în fundal, cu până la [tries] încercări. false = aplicația nu e pregătită.
     * [onFinal] rulează când s-a terminat definitiv (trimis sau refuzat de server, fără rost de reîncercat).
     */
    private fun send(body: Map<String, Any?>, tries: Int = 1, quiet: Boolean = false, onFinal: (() -> Unit)? = null): Boolean {
        val s = sender ?: return false
        scope.launch {
            var last: Throwable? = null
            for (i in 0 until tries) {
                try {
                    s(body); onFinal?.invoke(); return@launch
                } catch (e: Throwable) {
                    last = e
                    if (e is retrofit2.HttpException && e.code() in 400..499) { onFinal?.invoke(); break }
                    if (i < tries - 1) delay(1500L * (i + 1))
                }
            }
            if (!quiet || last is retrofit2.HttpException)
                last?.let { _sendErrors.tryEmit(it.userMessage("Comanda nu a ajuns la cutie. Verifică internetul.")) }
        }
        return true
    }

    /** error = motivul pentru care aplicația nu se poate conecta la serverul MQTT (null = fără eroare) */
    data class Status(val brokerConnected: Boolean = false, val boxOnline: Boolean = false, val error: String? = null)
    data class Event(val event: String, val compartment: Int, val medName: String?, val reactionTimeSec: Int?, val test: Boolean = false)

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status

    private val _events = MutableSharedFlow<Event>(extraBufferCapacity = 16)
    val events: SharedFlow<Event> = _events

    /** cutiile găsite în rețea (modul Wi-Fi): ID -> nume */
    private val _discovered = MutableStateFlow<Map<String, String>>(emptyMap())
    val discovered: StateFlow<Map<String, String>> = _discovered

    /** rezultatul verificării codului de asociere: (ID cutie, corect?) */
    private val _pairResult = MutableSharedFlow<Pair<String, Boolean>>(extraBufferCapacity = 4)
    val pairResult: SharedFlow<Pair<String, Boolean>> = _pairResult

    /** Mesaj pentru aparținător: o confirmare a pacientului (profileId) sau un eveniment al cutiei lui (boxId). */
    data class CareMsg(val profileId: Long?, val boxId: String?, val json: com.google.gson.JsonObject)

    private val _care = MutableSharedFlow<CareMsg>(extraBufferCapacity = 32)
    val careMessages: SharedFlow<CareMsg> = _care

    /** topicurile pacienților urmăriți de aparținător */
    @Volatile private var careTopics: List<String> = emptyList()
    @Volatile private var careBoxes: Set<String> = emptySet()

    /** Aparținătorul se abonează la pacienții lui (confirmări + evenimentele cutiilor lor). */
    @Synchronized
    fun setCareTargets(profileIds: List<Long>, boxIds: List<String>) {
        val new = profileIds.map { "$CARE_BASE/$it/dose" } + boxIds.flatMap { listOf("$BASE/$it/events", "$BASE/$it/status") }
        val old = careTopics
        careTopics = new
        careBoxes = boxIds.toSet()
        val c = client ?: return
        if (!c.isConnected) return
        (old - new.toSet()).takeIf { it.isNotEmpty() }?.let { runCatching { c.unsubscribe(it.toTypedArray()) } }
        (new - old.toSet()).takeIf { it.isNotEmpty() }?.let { runCatching { c.subscribe(it.toTypedArray(), IntArray(it.size) { 1 }) } }
    }

    /** Pacientul anunță aparținătorul instant: a luat / a amânat / a omis o doză. */
    fun publishDose(profileId: Long, action: String, medNames: String?, compartment: Int?): Boolean {
        val payload = com.google.gson.JsonObject().apply {
            addProperty("action", action)
            addProperty("meds", medNames ?: "")
            compartment?.let { addProperty("compartment", it) }
            addProperty("time", java.time.LocalTime.now().withNano(0).toString().take(5))
            addProperty("at", System.currentTimeMillis())
        }
        return send(mapOf("type" to "dose", "profile_id" to profileId, "payload" to payload.toString()), tries = 3, quiet = true)
    }

    /** cutiile pacienților urmăriți (aparținător) care sunt online acum */
    private val _careOnline = MutableStateFlow<Set<String>>(emptySet())
    val careOnline: StateFlow<Set<String>> = _careOnline
    private val careSeen = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private fun markCare(id: String, online: Boolean) {
        if (online) careSeen[id] = System.currentTimeMillis() else careSeen.remove(id)
        _careOnline.value = careSeen.keys.toSet()
    }

    /** cutia asociată cu aplicația (null = neasociată) */
    @Volatile var boxId: String? = null
        private set

    private var client: MqttAsyncClient? = null

    /** ultima dată când am auzit de cutie (status / heartbeat / eveniment) */
    @Volatile private var lastSeen = 0L
    private const val OFFLINE_AFTER_MS = 75_000L // cutia trimite heartbeat la 30 s

    private fun seen() {
        lastSeen = System.currentTimeMillis()
        if (!_status.value.boxOnline) _status.value = _status.value.copy(boxOnline = true)
    }

    init {
        // dacă nu mai primim heartbeat, considerăm cutia deconectată
        java.util.Timer("pillbox-watchdog", true).schedule(object : java.util.TimerTask() {
            override fun run() {
                if (_status.value.boxOnline && System.currentTimeMillis() - lastSeen > OFFLINE_AFTER_MS)
                    _status.value = _status.value.copy(boxOnline = false)
                val now = System.currentTimeMillis()
                if (careSeen.entries.removeIf { now - it.value > OFFLINE_AFTER_MS }) _careOnline.value = careSeen.keys.toSet()
                // reîncercăm conectarea la server dacă prima încercare a eșuat
                if (client?.isConnected != true) connect()
                // programul / confirmările care n-au plecat încă (ex. fără internet)
                if (pendingSchedule.isNotEmpty()) flushSchedule()
                if (pendingTaken.isNotEmpty()) flushTaken()
            }
        }, 15_000L, 15_000L)
    }

    private fun boxTopics(id: String) = arrayOf(
        "$BASE/$id/events", "$BASE/$id/status", "$BASE/$id/pair",
        "$BASE/$id/schedule/box", // programul schimbat din meniul cutiei
        "$BASE/$id/taken/+",      // confirmări făcute pe cutie (păstrate până le preia aplicația)
    )

    /** programul trimis de cutie (meniul SET / + / −) */
    private val _boxSchedule = MutableSharedFlow<com.google.gson.JsonObject>(extraBufferCapacity = 4)
    val boxSchedule: SharedFlow<com.google.gson.JsonObject> = _boxSchedule

    /** confirmare de pe cutie: (sertar, data yyyy-MM-dd, ora HH:mm) */
    data class BoxTaken(val slot: Int, val date: String, val time: String, val at: String? = null)
    private val _boxTaken = MutableSharedFlow<BoxTaken>(extraBufferCapacity = 8)
    val boxTaken: SharedFlow<BoxTaken> = _boxTaken

    /** Trimite cutiei programul complet (păstrat de broker, ca s-o găsească și când se reconectează). */
    /** program care n-a plecat încă (cutie -> json); se trimite la reconectare */
    private val pendingSchedule = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun publishSchedule(json: String, target: String? = boxId): Boolean {
        val id = target ?: return false
        pendingSchedule[id] = json
        return flushSchedule()
    }

    private fun flushSchedule(): Boolean {
        if (sender == null) return false
        for ((id, json) in pendingSchedule.toMap())
            send(mapOf("type" to "schedule", "box_id" to id, "payload" to json), quiet = true) { pendingSchedule.remove(id, json) }
        return true
    }

    /** confirmări de pe telefon care n-au plecat încă spre cutie (slot -> data) */
    private val pendingTaken = java.util.concurrent.ConcurrentHashMap<Int, String>()

    /**
     * Doza unui sertar a fost confirmată pe telefon: cutia nu mai sună azi pentru el.
     * Mesaj păstrat de broker (retained), ca să-l primească și dacă e offline acum.
     */
    fun publishTakenToBox(slot: Int, date: String, at: String? = null) {
        pendingTaken[slot] = if (at != null) """{"date":"$date","at":"$at"}""" else """{"date":"$date"}"""
        flushTaken()
    }

    private fun flushTaken() {
        val id = boxId ?: return
        for ((slot, body) in pendingTaken.toMap())
            send(mapOf("type" to "taken", "box_id" to id, "slot" to slot, "payload" to body), quiet = true) { pendingTaken.remove(slot, body) }
    }

    /** Schimbă cutia asociată: ne dezabonăm de la cea veche și ne abonăm la cea nouă. */
    @Synchronized
    fun setBox(id: String?) {
        val old = boxId
        if (old == id) return
        boxId = id
        _status.value = _status.value.copy(boxOnline = false)
        val c = client ?: return
        if (!c.isConnected) return
        runCatching { if (old != null) c.unsubscribe(boxTopics(old)) }
        runCatching { if (id != null) boxTopics(id).let { c.subscribe(it, IntArray(it.size)) } }
    }

    @Volatile private var connecting = false

    @Synchronized
    fun connect() {
        if (MQTT_USER.isBlank() || MQTT_PASS.isBlank()) {
            _status.value = _status.value.copy(
                error = "Aplicația a fost compilată fără utilizatorul/parola MQTT. Adaugă secretele MQTT_USER și MQTT_PASS pe GitHub și compilează din nou APK-ul.",
            )
            return
        }
        val c = client ?: MqttAsyncClient(BROKER, "MedTrackApp_" + Random.nextInt(100_000), MemoryPersistence())
            .also { client = it; it.setCallback(callback) }
        if (c.isConnected || connecting) return
        connecting = true
        runCatching {
            c.connect(MqttConnectOptions().apply {
                isCleanSession = true
                userName = MQTT_USER
                password = MQTT_PASS.toCharArray()
                isAutomaticReconnect = true
                keepAliveInterval = 60
                connectionTimeout = 15
            }, null, object : IMqttActionListener {
                override fun onSuccess(token: IMqttToken?) {
                    connecting = false
                    _status.value = _status.value.copy(error = null)
                }
                override fun onFailure(token: IMqttToken?, e: Throwable?) {
                    connecting = false
                    _status.value = _status.value.copy(brokerConnected = false, error = describe(e))
                }
            })
        }.onFailure { connecting = false; _status.value = _status.value.copy(error = describe(it)) }
    }

    /** Explicație pe înțeles a erorii de conectare */
    private fun describe(e: Throwable?): String {
        if (e == null) return "Eroare necunoscută la conectare."
        val root = generateSequence(e) { it.cause }.last()
        val code = (e as? MqttException)?.reasonCode
        return when {
            code == MqttException.REASON_CODE_FAILED_AUTHENTICATION.toInt() ->
                "Utilizator sau parolă MQTT greșite (cod 4)."
            code == MqttException.REASON_CODE_NOT_AUTHORIZED.toInt() ->
                "Brokerul refuză accesul (cod 5). Verifică utilizatorul în EMQX → Access Control."
            root is javax.net.ssl.SSLException || root is java.security.cert.CertificateException ->
                "Eroare TLS: ${root.message}"
            root is java.net.UnknownHostException -> "Fără internet sau adresa brokerului e greșită."
            root is java.net.SocketTimeoutException || root is java.net.ConnectException ->
                "Nu pot ajunge la broker pe portul 8883 (rețeaua blochează portul?)."
            else -> "Cod ${code ?: "-"}: ${root.message ?: root.javaClass.simpleName}"
        }
    }

    private val callback = object : MqttCallbackExtended {
        override fun connectComplete(reconnect: Boolean, serverURI: String?) {
            connecting = false
            _status.value = _status.value.copy(brokerConnected = true, error = null)
            val topics = arrayOf(DISCOVER_RESP) + (boxId?.let { boxTopics(it) } ?: emptyArray())
            runCatching { client?.subscribe(topics, IntArray(topics.size)) }
            careTopics.takeIf { it.isNotEmpty() }?.let { runCatching { client?.subscribe(it.toTypedArray(), IntArray(it.size) { 1 }) } }
            if (pendingTaken.isNotEmpty()) runCatching { flushTaken() }
            if (pendingSchedule.isNotEmpty()) runCatching { flushSchedule() }
        }

        override fun connectionLost(cause: Throwable?) {
            _status.value = _status.value.copy(brokerConnected = false, error = cause?.let { describe(it) })
        }

        override fun messageArrived(topic: String, message: MqttMessage) {
            runCatching { handle(topic, String(message.payload)) } // ignorăm mesajele invalide
        }

        private fun handle(topic: String, payload: String) {
            val json = JsonParser.parseString(payload).asJsonObject
            if (topic == DISCOVER_RESP) {
                val id = json["id"]?.asString ?: return
                _discovered.value = _discovered.value + (id to (json["name"]?.asString ?: "Smart Pillbox"))
                return
            }
            // medtrack/profile/<id>/dose -> aparținătorul
            if (topic.startsWith("$CARE_BASE/")) {
                val pid = topic.removePrefix("$CARE_BASE/").substringBefore("/").toLongOrNull() ?: return
                _care.tryEmit(CareMsg(pid, null, json))
                return
            }
            // upt/iot/pillbox/<ID>/<tip>
            val parts = topic.removePrefix("$BASE/").split("/")
            val id = parts.getOrNull(0) ?: return
            when (parts.getOrNull(1)) {
                "schedule" -> if (id == boxId && parts.getOrNull(2) == "box") _boxSchedule.tryEmit(json)
                "taken" -> if (id == boxId) parts.getOrNull(2)?.toIntOrNull()?.let { slot ->
                    _boxTaken.tryEmit(BoxTaken(slot, json["date"]?.asString ?: return, json["time"]?.asString ?: "", json["at"]?.asString))
                }
                "pair" -> _pairResult.tryEmit(id to (json["ok"]?.asBoolean == true))
                "status" -> if (id == boxId) when (json["status"]?.asString) {
                    "online" -> seen()
                    "offline" -> _status.value = _status.value.copy(boxOnline = false)
                } else if (id in careBoxes) markCare(id, json["status"]?.asString == "online")
                "events" -> if (id != boxId && id in careBoxes) {
                    markCare(id, true)
                    _care.tryEmit(CareMsg(null, id, json)) // cutia unui pacient urmărit
                } else if (id == boxId) {
                    seen()
                    val ev = json["event"]?.asString ?: return
                    _events.tryEmit(
                        Event(
                            event = ev,
                            compartment = json["compartment"]?.asInt ?: 1,
                            medName = json["medName"]?.asString,
                            reactionTimeSec = json["reactionTimeSec"]?.asInt,
                            test = json["test"]?.asBoolean == true,
                        )
                    )
                }
            }
        }

        override fun deliveryComplete(token: IMqttDeliveryToken?) {}
    }

    /** Comandă către cutia asociată, prin server (false dacă nu e asociată). */
    private fun command(cmd: String, payload: String? = null): Boolean {
        val id = boxId ?: return false
        return send(mapOf("type" to cmd, "box_id" to id, "payload" to payload), tries = 3)
    }

    /** Aprinde LED-ul sertarului și pornește buzzerul pe cutie. */
    fun triggerAlarm(compartment: Int, medName: String, dosage: String, timeoutSec: Int = 60, test: Boolean = false): Boolean {
        val payload = com.google.gson.JsonObject().apply {
            addProperty("compartment", compartment)
            addProperty("medName", medName)
            addProperty("dosage", dosage)
            addProperty("timeoutSec", timeoutSec)
            if (test) addProperty("test", true) // probă: cutia nu o socotește alarma zilei
        }
        return command("alarm", payload.toString())
    }

    fun stopAlarm(): Boolean = command("stop")

    fun syncTime(now: LocalDateTime = LocalDateTime.now()): Boolean = command(
        "time",
        """{"hour":${now.hour},"minute":${now.minute},"second":${now.second},"day":${now.dayOfMonth},"month":${now.monthValue},"year":${now.year}}""",
    )

    /* ---------------- Asociere prin Wi-Fi (MQTT) ---------------- */

    /** Caută cutiile pornite din rețea: fiecare răspunde cu ID-ul ei. */
    fun discover(): Boolean {
        _discovered.value = emptyMap()
        return send(mapOf("type" to "discover"))
    }

    /** Cere cutiei să afișeze codul de asociere (și codul QR) pe ecran. */
    fun startPairing(id: String): Boolean {
        runCatching { client?.subscribe("$BASE/$id/pair", 0) }
        return send(mapOf("type" to "pair_start", "box_id" to id))
    }

    /** Trimite codul tastat; răspunsul vine pe [pairResult]. */
    fun verifyCode(id: String, code: String): Boolean =
        send(mapOf("type" to "pair_verify", "box_id" to id, "code" to code.filter(Char::isDigit)))
}
