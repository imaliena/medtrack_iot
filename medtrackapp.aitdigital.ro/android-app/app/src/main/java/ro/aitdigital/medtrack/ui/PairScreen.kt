// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.

package ro.aitdigital.medtrack.ui

import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.delay
import ro.aitdigital.medtrack.AppViewModel
import ro.aitdigital.medtrack.iot.BoxBle
import ro.aitdigital.medtrack.iot.Pillbox

private enum class PairMode(val label: String, val icon: ImageVector) {
    Qr("Cod QR", Icons.Outlined.QrCodeScanner), Ble("Bluetooth", Icons.Outlined.Bluetooth), Wifi("Wi-Fi", Icons.Outlined.Wifi)
}

/** Conținutul codului QR afișat de cutie: medtrack:<ID>:<cod> */
private fun parseQr(text: String?): Pair<String, String>? {
    val p = text?.trim()?.split(":") ?: return null
    if (p.size < 2 || p[0] != "medtrack" || !p[1].startsWith("PB-")) return null
    return p[1] to p.getOrElse(2) { "" }
}

/** Asociază aplicația cu cutia Smart Pillbox: prin cod QR, Bluetooth sau Wi-Fi. */
@Composable
fun PairScreen(vm: AppViewModel, onBack: () -> Unit) {
    var mode by remember { mutableStateOf(PairMode.Qr) }
    val done: (String) -> Unit = { id ->
        vm.pairBox(id) // cu mai mulți pacienți, întreabă al cui e cutia
        onBack()
    }

    FormLayout("Asociază cutia", onBack) {
        vm.boxId?.let { id ->
            FormCard(Modifier.padding(bottom = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Dot(if (vm.box.boxOnline) P.success else P.textSecondary, 9.dp)
                    Column(Modifier.weight(1f).padding(start = 10.dp)) {
                        Text("Cutia asociată", color = P.textSecondary, fontSize = 12.sp)
                        Text(id, color = P.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    }
                    // doar aparținătorul poate dezasocia cutia
                    if (vm.profile?.isOwner != false) PillButton("Dezasociază", { vm.unpairBox() }, primary = false, textColor = P.error, vertical = 8.dp)
                }
            }
        }

        StepLabel("ALEGE MODUL DE ASOCIERE", top = 10)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PairMode.entries.forEach { m ->
                val on = m == mode
                val shape = RoundedCornerShape(16.dp)
                Column(
                    Modifier.weight(1f).clip(shape).background(if (on) P.primary.copy(alpha = 0.1f) else P.surface)
                        .border(if (on) 2.dp else 1.dp, if (on) P.primary else P.border, shape)
                        .clickable { mode = m }.padding(vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(m.icon, null, tint = if (on) P.primary else P.textSecondary, modifier = Modifier.size(26.dp))
                    Text(m.label, color = if (on) P.primary else P.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
                }
            }
        }
        Spacer(Modifier.height(14.dp))

        when (mode) {
            PairMode.Qr -> QrPairing(vm, done)
            PairMode.Ble -> BlePairing(done)
            PairMode.Wifi -> WifiPairing(vm, done)
        }
    }
}

@Composable
private fun Hint(text: String) = Text(text, color = P.textSecondary, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(bottom = 12.dp))

@Composable
private fun StatusLine(text: String, error: Boolean = false, busy: Boolean = false) = Row(
    Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
) {
    if (busy) { CircularProgressIndicator(Modifier.size(16.dp), color = P.primary, strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)) }
    Text(text, color = if (error) P.error else P.textSecondary, fontSize = 13.sp)
}

/* ============================ 1. COD QR ============================ */

@Composable
private fun QrPairing(vm: AppViewModel, done: (String) -> Unit) {
    var error by remember { mutableStateOf<String?>(null) }
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        val parsed = parseQr(result.contents)
        when {
            result.contents == null -> Unit // anulat
            parsed == null -> error = "Codul scanat nu este al unei cutii MedTrack."
            else -> {
                val (id, code) = parsed
                // dacă cutia e online, îi confirmăm codul (afișează „asociat” și iese din modul de asociere)
                if (code.isNotBlank()) Pillbox.verifyCode(id, code)
                done(id)
            }
        }
    }
    FormCard {
        Hint("1. Pe cutie, ține apăsat butonul OK 3 secunde.\n2. Pe ecran apare un cod QR.\n3. Apasă butonul de mai jos și scanează-l.")
        AppButton("Scanează codul QR", {
            error = null
            scanner.launch(ScanOptions().apply {
                setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                setPrompt("Îndreaptă camera spre codul QR de pe cutie")
                setBeepEnabled(false)
                setOrientationLocked(false)
            })
        }, icon = Icons.Outlined.QrCodeScanner, large = true)
        error?.let { StatusLine(it, error = true) }
    }
}

/* ============================ 2. BLUETOOTH ============================ */

@Composable
private fun BlePairing(done: (String) -> Unit) {
    val ctx = LocalContext.current
    val found by BoxBle.found.collectAsState()
    val state by BoxBle.state.collectAsState()
    var selected by remember { mutableStateOf<BoxBle.Found?>(null) }
    var ssid by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var permError by remember { mutableStateOf(false) }

    fun hasPerms() = BoxBle.permissions.all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        permError = !res.values.all { it }
        if (!permError) BoxBle.scan(ctx)
    }

    DisposableEffect(Unit) { onDispose { BoxBle.stopScan(ctx); BoxBle.reset() } }
    LaunchedEffect(state) { (state as? BoxBle.State.Done)?.let { if (it.boxId.isNotBlank()) done(it.boxId) } }

    FormCard {
        Hint("Telefonul găsește cutia prin Bluetooth și îi trimite rețeaua Wi-Fi de acasă. Cutia o ține minte, deci nu mai trebuie scrisă în cod.")
        AppButton(if (state == BoxBle.State.Scanning) "Caut cutii…" else "Caută cutii în apropiere", {
            selected = null
            if (!BoxBle.isEnabled(ctx)) { BoxBle.scan(ctx); return@AppButton }
            if (hasPerms()) BoxBle.scan(ctx) else permLauncher.launch(BoxBle.permissions)
        }, icon = Icons.Outlined.Bluetooth, loading = state == BoxBle.State.Scanning)
        if (permError) StatusLine("Fără permisiunea Bluetooth nu pot căuta cutia.", error = true)

        found.forEach { f ->
            val on = selected?.address == f.address
            DeviceRow(f.name, "Semnal ${f.rssi} dBm", on) { selected = f }
        }
        if (state == BoxBle.State.Idle && found.isEmpty()) Text("Nicio cutie găsită încă. Verifică dacă e pornită și aproape.", color = P.textSecondary, fontSize = 12.sp)
    }

    selected?.let { dev ->
        StepLabel("REȚEAUA WI-FI PENTRU CUTIE")
        FormCard {
            Input(ssid, { ssid = it }, "Nume rețea (Wi-Fi)", placeholder = "Ex: Acasa-WiFi", icon = Icons.Outlined.Wifi)
            Input(pass, { pass = it }, "Parolă Wi-Fi", password = true)
            Text("Lasă numele gol dacă vrei doar să asociezi cutia, fără să-i schimbi Wi-Fi-ul.", color = P.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp))
            AppButton(
                if (ssid.isBlank()) "Asociază cutia" else "Trimite Wi-Fi și asociază",
                { BoxBle.provision(ctx, dev.address, ssid.trim(), pass) },
                loading = state is BoxBle.State.Working,
            )
            when (val s = state) {
                is BoxBle.State.Working -> StatusLine(s.text, busy = true)
                is BoxBle.State.Error -> StatusLine(s.text, error = true)
                else -> Unit
            }
        }
    }
}

/* ============================ 3. WI-FI (aceeași rețea / internet) ============================ */

@Composable
private fun WifiPairing(vm: AppViewModel, done: (String) -> Unit) {
    val found by Pillbox.discovered.collectAsState()
    var searching by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<String?>(null) }
    var code by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<Pair<String, Boolean>?>(null) } // (text, eroare?)

    LaunchedEffect(searching) { if (searching) { delay(5000); searching = false } }
    LaunchedEffect(Unit) {
        Pillbox.pairResult.collect { (id, ok) ->
            if (id != selected) return@collect
            if (ok) done(id) else status = "Cod greșit. Verifică cifrele de pe ecranul cutiei." to true
        }
    }

    FormCard {
        Hint("Cutia trebuie să fie pornită și conectată la internet. Alege-o din listă, apoi scrie codul din 4 cifre afișat pe ecranul ei.")
        AppButton(if (searching) "Caut cutii…" else "Caută cutii conectate", {
            selected = null; code = ""; status = null
            if (Pillbox.discover()) searching = true
            else status = "Nu sunt conectat la serverul MQTT. ${Pillbox.status.value.error ?: "Mai încearcă în câteva secunde."}" to true
        }, icon = Icons.Outlined.Wifi, loading = searching)

        found.forEach { (id, name) ->
            DeviceRow(id, name, selected == id) {
                selected = id; code = ""
                status = if (Pillbox.startPairing(id)) "Pe ecranul cutiei a apărut un cod din 4 cifre." to false
                else "Nu am putut contacta cutia." to true
            }
        }
        if (!searching && found.isEmpty() && selected == null) Text("Apasă „Caută” ca să găsești cutia.", color = P.textSecondary, fontSize = 12.sp)
    }

    selected?.let { id ->
        StepLabel("CODUL DE PE ECRANUL CUTIEI")
        FormCard {
            Input(code, { code = it.filter(Char::isDigit).take(4) }, "Cod din 4 cifre", placeholder = "1234", number = true)
            AppButton("Confirmă asocierea", {
                if (code.length != 4) status = "Codul are 4 cifre." to true
                else if (Pillbox.verifyCode(id, code)) status = "Verific codul…" to false
                else status = "Nu sunt conectat la serverul MQTT. ${Pillbox.status.value.error.orEmpty()}" to true
            })
            status?.let { (t, err) -> StatusLine(t, error = err, busy = t == "Verific codul…") }
        }
    } ?: status?.let { (t, err) -> StatusLine(t, error = err) }
}

@Composable
private fun DeviceRow(title: String, subtitle: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp).clip(shape)
            .background(if (selected) P.primary.copy(alpha = 0.1f) else P.surfaceAlt)
            .border(if (selected) 2.dp else 0.dp, if (selected) P.primary else P.surfaceAlt, shape)
            .clickable(onClick = onClick).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(P.primary.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
            Text("PB", color = P.primary, fontWeight = FontWeight.ExtraBold, fontSize = 12.sp, textAlign = TextAlign.Center)
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(title, color = P.text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text(subtitle, color = P.textSecondary, fontSize = 12.sp)
        }
        Icon(Icons.Outlined.ChevronRight, null, tint = P.textSecondary)
    }
}
