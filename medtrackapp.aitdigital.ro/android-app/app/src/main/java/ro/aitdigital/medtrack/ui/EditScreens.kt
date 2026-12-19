// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.

package ro.aitdigital.medtrack.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ro.aitdigital.medtrack.AppViewModel
import ro.aitdigital.medtrack.data.fmt
import java.time.LocalTime

/** Ecran de formular cu bară de titlu (ca header-ul din stack-ul inițial) */
@Composable
internal fun FormLayout(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().background(P.background)) {
        Row(
            Modifier.fillMaxWidth().background(P.surface).statusBarsPadding().height(56.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Înapoi", tint = P.text) }
            Text(title, color = P.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        }
        Column(
            Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 40.dp).navigationBarsPadding(),
            content = content,
        )
    }
}

@Composable
internal fun StepLabel(text: String, top: Int = 18) = Text(
    text, Modifier.padding(start = 4.dp, top = top.dp, bottom = 8.dp),
    color = P.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.2.sp,
)

@Composable
internal fun FormCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    MCard(modifier, padding = PaddingValues(16.dp), radius = 22.dp, content = content)

@Composable
private fun FieldLabel(text: String) =
    Text(text, color = P.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.4.sp, modifier = Modifier.padding(bottom = 8.dp))

/* ============================ Medicament nou / editare ============================ */

private val FORMS = listOf("comprimat", "capsulă", "sirop", "picături", "plic", "injecție")
private val UNITS = listOf("buc", "ml", "mg", "picături")
private val POSITIONS = listOf("Sus", "Mijloc", "Jos")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MedicationScreen(vm: AppViewModel, id: Long?, presetSlot: Int, onBack: () -> Unit) {
    val med = remember(id) { vm.meds.firstOrNull { it.id != null && it.id == id } }
    var name by remember { mutableStateOf(med?.name.orEmpty()) }
    var strength by remember { mutableStateOf(med?.strength.orEmpty()) }
    var form by remember { mutableStateOf(med?.form ?: "comprimat") }
    var perDose by remember { mutableDoubleStateOf(med?.perDose ?: 1.0) }
    var unit by remember { mutableStateOf(med?.unit ?: "buc") }
    // stocul se pune doar la adăugare; după aceea se schimbă din pagina medicamentului (rețetă / cutie / corecție)
    var home by remember { mutableStateOf("30") }
    var box by remember { mutableStateOf("0") }
    var minStock by remember { mutableStateOf((med?.stockMinThreshold ?: 5.0).fmt()) }
    var boxMin by remember { mutableStateOf((med?.drawerMinThreshold ?: 2.0).fmt()) }
    var slots by remember { mutableStateOf(med?.slotList?.toSet() ?: setOf(presetSlot.coerceIn(1, 3))) }
    var notes by remember { mutableStateOf(med?.cleanNotes.orEmpty()) }
    var saved by remember { mutableStateOf(false) }

    FormLayout(if (med != null) "Editează medicament" else "Medicament nou", onBack) {
        StepLabel("1 · INFORMAȚII", top = 2)
        FormCard {
            Input(name, { name = it }, "Nume medicament", placeholder = "Ex: Paracetamol", icon = Icons.Outlined.MedicalServices)
            Input(strength, { strength = it }, "Concentrație", placeholder = "Ex: 500 mg", icon = Icons.Outlined.Science)
            FieldLabel("FORMĂ")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FORMS.forEach { f -> Chip(f, form == f) { form = f } }
            }
        }

        StepLabel("2 · DOZĂ ȘI STOC")
        FormCard {
            FieldLabel("CANTITATE PER DOZĂ")
            Row(verticalAlignment = Alignment.CenterVertically) {
                SquareBtn(Icons.Filled.Remove, primary = false) { perDose = maxOf(0.5, perDose - 0.5) }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(perDose.fmt(), color = P.text, fontSize = 32.sp, fontWeight = FontWeight.ExtraBold)
                    Text(unit, color = P.textSecondary, fontWeight = FontWeight.SemiBold)
                }
                SquareBtn(Icons.Filled.Add, primary = true) { perDose += 0.5 }
            }
            FlowRow(Modifier.padding(top = 14.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                UNITS.forEach { u -> Chip(u, unit == u) { unit = u } }
            }
            if (med == null) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Input(home, { home = it }, "Ai acasă", Modifier.weight(1f), icon = Icons.Outlined.Layers, number = true)
                Input(box, { box = it }, "Pui acum în cutie", Modifier.weight(1f), icon = Icons.Outlined.ViewInAr, number = true)
            } else Text(
                "Stocul (acasă / în cutie) se schimbă din pagina medicamentului: Am ridicat rețeta, Pune în cutie, Corectează.",
                color = P.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(bottom = 12.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Input(minStock, { minStock = it }, "Alertă rețetă sub", Modifier.weight(1f), icon = Icons.Outlined.MedicalServices, number = true)
                Input(boxMin, { boxMin = it }, "Alertă cutie sub", Modifier.weight(1f), icon = Icons.Outlined.Notifications, number = true)
            }
        }

        StepLabel("3 · CÂND SE IA? (SERTARELE)")
        FormCard {
            (1..3).forEach { s ->
                val active = s in slots
                val others = vm.medsIn(s).filter { it.id != med?.id }
                val shape = RoundedCornerShape(14.dp)
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(shape)
                        .background(if (active) P.primary.copy(alpha = 0.09f) else P.surfaceAlt)
                        .border(if (active) 2.dp else 1.dp, if (active) P.primary else P.border, shape)
                        .clickable { slots = if (active) slots - s else slots + s }.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(6.dp, 34.dp).clip(RoundedCornerShape(3.dp)).background(if (active) P.primary else P.border))
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text("${vm.drawer(s).label} · ${vm.drawer(s).time} · Sertar $s", color = if (active) P.primary else P.text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text(if (others.isEmpty()) "Gol" else "Conține: ${others.joinToString { it.name.orEmpty() }}",
                            color = P.textSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                    }
                    Icon(if (active) Icons.Filled.CheckBox else Icons.Outlined.CheckBoxOutlineBlank, null,
                        tint = if (active) P.primary else P.textSecondary, modifier = Modifier.size(24.dp))
                }
            }
            Text("Bifează toate momentele în care se ia (ex. Dimineață și Seară). La ora sertarului sună telefonul și cutia, iar deschiderea sertarului confirmă doza.",
                color = P.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
        }

        StepLabel("4 · INSTRUCȚIUNI (OPȚIONAL)")
        FormCard { Input(notes, { notes = it }, placeholder = "Ex: după masă, cu apă", icon = Icons.Outlined.Description, modifier = Modifier.padding(top = 0.dp)) }

        Spacer(Modifier.height(14.dp))
        AppButton(if (med != null) "Salvează modificările" else "Adaugă medicamentul", {
            vm.saveMedication(med?.id, name, form, strength, perDose, unit, home, box, minStock, boxMin, slots, notes) { isNew ->
                if (isNew) saved = true else onBack()
            }
        }, large = true, icon = Icons.Filled.Check, loading = vm.busy)
    }

    if (saved) AppDialog(
        "Adăugat", "${name.trim()} sună la: " + slots.sorted().joinToString { "${vm.drawer(it).label} ${vm.drawer(it).time}" } + ".",
        onDismiss = onBack, cancelText = null, confirmText = "OK", onConfirm = onBack,
    )
}

@Composable
private fun SquareBtn(icon: ImageVector, primary: Boolean, onClick: () -> Unit) =
    Box(Modifier.size(52.dp).clip(RoundedCornerShape(16.dp)).background(if (primary) P.primary else P.surfaceAlt).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = if (primary) P.onPrimary else P.text, modifier = Modifier.size(22.dp))
    }
