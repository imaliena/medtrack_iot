// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.

package ro.aitdigital.medtrack.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Phone
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ro.aitdigital.medtrack.AppViewModel
import ro.aitdigital.medtrack.data.Profile

/* ============== Comutator de pacient (sus, când ai mai mulți) ============== */
@Composable
fun PatientSwitcher(vm: AppViewModel) {
    val cur = vm.profile ?: return
    if (vm.profiles.size < 2 && cur.isOwner) return
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        if (!cur.isOwner) Text(
            "Tratament administrat de ${cur.caregiverName ?: "aparținător"}",
            color = P.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp, start = 4.dp),
        )
        if (vm.profiles.size > 1) Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            vm.profiles.forEach { p ->
                Chip(
                    if (p.isOwner && p.isSelf) "Eu" else p.name ?: "Pacient",
                    active = p.id == cur.id,
                    icon = if (p.isCaregiverOfLinked) Icons.Outlined.People else null,
                ) { p.id?.let(vm::selectProfile) }
            }
        }
    }
}

/* ============== Cont → Pacienți (aparținător) / Aparținătorul meu (pacient) ============== */
@Composable
fun CareSection(vm: AppViewModel) {
    var adding by remember { mutableStateOf(false) }
    var joining by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Profile?>(null) }
    var accountFor by remember { mutableStateOf<Profile?>(null) } // creează cont / PIN nou
    val owned = vm.profiles.filter { it.isOwner && !it.isSelf }
    val caredBy = vm.profiles.filter { !it.isOwner }

    SectionLabel("Pacienți și aparținători")

    caredBy.forEach { p ->
        MCard(Modifier.padding(bottom = 10.dp)) {
            Text("Ești îngrijit de ${p.caregiverName ?: "aparținător"}", color = P.text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text("Profil: ${p.name}", color = P.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp, bottom = 8.dp))
            PermRow("Poți modifica medicamentele", p.can("meds"), null)
            PermRow("Poți modifica orele alarmelor", p.can("alarms"), null)
            PermRow("Poți actualiza stocul", p.can("stock"), null)
            Text("Confirmarea dozelor e mereu permisă.", color = P.textSecondary, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
        }
    }

    owned.forEach { p ->
        MCard(Modifier.padding(bottom = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(38.dp).background(P.primary.copy(alpha = 0.13f), CircleShape), contentAlignment = Alignment.Center) {
                    Text((p.name ?: "P").take(1).uppercase(), color = P.primary, fontWeight = FontWeight.Bold)
                }
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text("${p.name}${p.relationship?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""}", color = P.text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                        Dot(if (p.patientLinked == true) P.success else P.textSecondary)
                        Text(
                            when {
                                p.patientPhone != null -> " Intră cu telefonul ${p.patientPhone} + PIN"
                                p.patientLinked == true -> " Cont legat: ${p.patientName ?: ""}"
                                else -> " Fără cont (alarmele sună la tine)"
                            },
                            color = P.textSecondary, fontSize = 12.sp,
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            if (p.patientLinked == true) {
                Text("Ce poate modifica ${p.name}:", color = P.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 4.dp))
                PermRow("Medicamentele", p.permissions?.meds == true) { vm.setPermission(p, "meds", it) }
                PermRow("Orele alarmelor", p.permissions?.alarms == true) { vm.setPermission(p, "alarms", it) }
                PermRow("Stocul", p.permissions?.stock == true) { vm.setPermission(p, "stock", it) }
                PermRow("Meniul și butoanele cutiei", p.permissions?.boxMenu != false) { vm.setPermission(p, "box_menu", it) }
                if (p.permissions?.boxMenu == false) Text(
                    "Pe cutie merge doar OK (oprește alarma și confirmă doza). Pentru Wi-Fi sau meniu pe loc: ține apăsat SET și − 5 secunde (se deblochează 10 minute).",
                    color = P.textSecondary, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(top = 2.dp, bottom = 6.dp),
                )
                Text("Pe telefonul lui ${p.name}:", color = P.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
                PermRow("Alarma sună și pe telefon", p.permissions?.phoneAlarm != false) { vm.setPermission(p, "phone_alarm", it) }
                Text(
                    if (p.permissions?.phoneAlarm == false) "Cu cutia conectată sună doar cutia; pe telefon primește o notificare simplă. Fără cutie, telefonul sună în continuare."
                    else "Sună cutia și telefonul, cu alarmă pe tot ecranul.",
                    color = P.textSecondary, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(top = 2.dp),
                )
                Text("Primești notificare când ia sau NU ia o doză.", color = P.textSecondary, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp, bottom = 8.dp))
                if (p.patientPhone != null)
                    PillButton("PIN nou / alt telefon", { accountFor = p }, Modifier.fillMaxWidth().padding(bottom = 8.dp), icon = Icons.Outlined.Key)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("Deconectează", { vm.unlinkPatient(p) }, Modifier.weight(1f), primary = false, textColor = P.error)
                    PillButton("Șterge", { deleting = p }, Modifier.weight(1f), primary = false, textColor = P.error)
                }
            } else {
                // varianta principală: îi creezi tu contul (telefon + PIN), fără email și fără SMS
                PillButton("Creează cont pacient (telefon + PIN)", { accountFor = p }, Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    icon = Icons.Outlined.Phone, vertical = 12.dp)
                p.inviteCode?.let {
                    Text("Cod activ: ${it.chunked(3).joinToString(" ")}", color = P.primary, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 8.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("Are email: cod", { vm.invite(p) }, Modifier.weight(1.4f), primary = false, icon = Icons.Outlined.Key, loading = vm.busy)
                    PillButton("Șterge", { deleting = p }, Modifier.weight(1f), primary = false, textColor = P.error)
                }
            }
        }
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 14.dp)) {
        PillButton("Adaugă pacient", { adding = true }, Modifier.weight(1f), icon = Icons.Filled.Add, vertical = 12.dp)
        PillButton("Am un cod", { joining = true }, Modifier.weight(1f), primary = false, icon = Icons.Outlined.Key, vertical = 12.dp)
    }

    if (adding) {
        var name by remember { mutableStateOf("") }
        var rel by remember { mutableStateOf("") }
        AppDialog("Pacient nou", "Îi administrezi tratamentul și primești notificări despre el.", onDismiss = { adding = false },
            confirmText = "Adaugă", loading = vm.busy, onConfirm = { vm.addPatient(name, rel) { adding = false } }) {
            SmallInput(name, { name = it }, "Nume", Modifier.padding(bottom = 10.dp), placeholder = "Ex: Maria Popescu")
            SmallInput(rel, { rel = it }, "Relația", Modifier.padding(bottom = 16.dp), placeholder = "Ex: Mama")
        }
    }
    if (joining) {
        var code by remember { mutableStateOf("") }
        AppDialog("Cod de la aparținător", "Leagă-ți contul de profilul administrat de un membru al familiei.", onDismiss = { joining = false },
            confirmText = "Leagă", loading = vm.busy, onConfirm = { vm.joinWithCode(code) { joining = false } }) {
            SmallInput(code, { code = it.filter(Char::isDigit).take(6) }, "Cod din 6 cifre", Modifier.padding(bottom = 16.dp), placeholder = "123456", number = true)
        }
    }
    accountFor?.let { p ->
        var phone by remember(p) { mutableStateOf(p.patientPhone.orEmpty()) }
        AppDialog(
            if (p.patientPhone == null) "Cont pentru ${p.name}" else "PIN nou pentru ${p.name}",
            "Pune numărul de telefon al pacientului. Aplicația generează un PIN de 4 cifre cu care intră el.",
            onDismiss = { accountFor = null }, confirmText = "Generează PIN", loading = vm.busy,
            onConfirm = { vm.createPatientAccount(p, phone) { accountFor = null } },
        ) {
            SmallInput(phone, { phone = it }, "Telefonul pacientului", Modifier.padding(bottom = 16.dp), placeholder = "07xx xxx xxx", number = true)
        }
    }
    deleting?.let { p ->
        AppDialog("Șterge pacientul", "Ștergi profilul ${p.name} cu toate medicamentele lui? Nu se poate anula.",
            onDismiss = { deleting = null }, confirmText = "Șterge", danger = true, onConfirm = { vm.deletePatient(p); deleting = null })
    }
}

@Composable
private fun PermRow(label: String, on: Boolean, onChange: ((Boolean) -> Unit)?) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = P.text, fontSize = 14.sp)
        if (onChange != null) MiniSwitch(on) { onChange(!on) }
        else Text(if (on) "Da" else "Nu", color = if (on) P.success else P.textSecondary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
    }
}

/* ============== Telefon + PIN generat, de dat pacientului ============== */
@Composable
fun PinDialog(vm: AppViewModel) {
    val (name, phone, pin) = vm.pinShown ?: return
    AppDialog("Contul lui $name e gata", "Pe telefonul lui: MedTrack → „Sunt pacient” → telefonul și PIN-ul de mai jos. Notează PIN-ul: nu-l mai poți vedea după ce închizi.",
        onDismiss = { vm.pinShown = null }, cancelText = null, confirmText = "Am notat", onConfirm = { vm.pinShown = null }) {
        val shape = RoundedCornerShape(18.dp)
        Column(
            Modifier.fillMaxWidth().padding(bottom = 16.dp).clip(shape).background(P.surfaceAlt).border(1.dp, P.border, shape).padding(vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Telefon", color = P.textSecondary, fontSize = 12.sp)
            Text(phone, color = P.text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            Text("PIN", color = P.textSecondary, fontSize = 12.sp)
            Text(pin.toList().joinToString(" "), color = P.primary, fontSize = 40.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 4.sp)
        }
    }
}

/* ============== Codul de invitație, mare, ca să-l poți dicta / arăta ============== */
@Composable
fun InviteDialog(vm: AppViewModel) {
    val (name, code) = vm.inviteShown ?: return
    AppDialog("Cod pentru $name", "Valabil 7 zile. $name îl introduce în aplicația lui la „Am un cod de la aparținătorul meu”.",
        onDismiss = { vm.inviteShown = null }, cancelText = null, confirmText = "Gata", onConfirm = { vm.inviteShown = null }) {
        val shape = RoundedCornerShape(18.dp)
        Text(
            code.chunked(3).joinToString(" "),
            Modifier.fillMaxWidth().padding(bottom = 16.dp).clip(shape).background(P.surfaceAlt).border(1.dp, P.border, shape).padding(vertical = 18.dp),
            color = P.primary, fontSize = 40.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 4.sp, textAlign = TextAlign.Center,
        )
    }
}
