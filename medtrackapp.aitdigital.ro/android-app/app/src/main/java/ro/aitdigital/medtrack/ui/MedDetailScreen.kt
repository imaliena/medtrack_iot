// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.

package ro.aitdigital.medtrack.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.LocalPharmacy
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ro.aitdigital.medtrack.AppViewModel
import ro.aitdigital.medtrack.data.Medication
import ro.aitdigital.medtrack.data.StockMove
import ro.aitdigital.medtrack.data.fmt
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private val RO_LOCALE = Locale.forLanguageTag("ro-RO")

private val DAY_FMT = DateTimeFormatter.ofPattern("d MMMM yyyy", RO_LOCALE)
private fun prettyDate(raw: String?): String =
    raw?.let { runCatching { LocalDate.parse(it.take(10)).format(DAY_FMT) }.getOrNull() ?: it } ?: "—"

/**
 * Pagina unui medicament: stoc ACASĂ + ÎN CUTIE, rețeta curentă (când, câte, până când),
 * acțiuni (rețetă, pune în cutie, corecție, editare, ștergere) și istoricul complet.
 */
@Composable
fun MedDetailScreen(vm: AppViewModel, id: Long, onBack: () -> Unit, onEdit: (Long) -> Unit) {
    val med = vm.meds.firstOrNull { it.id == id }
    LaunchedEffect(id) { vm.loadStockHistory(id) }
    var dialog by remember { mutableStateOf<String?>(null) } // pharmacy | box | adjust | delete

    FormLayout(med?.name ?: "Medicament", onBack) {
        if (med == null) {
            Text("Medicamentul nu mai există.", color = P.textSecondary)
            return@FormLayout
        }
        val unit = med.unit ?: "buc"
        val home = med.home
        val box = med.box
        val lowTotal = home + box <= (med.stockMinThreshold ?: 5.0)
        val lowBox = box <= (med.drawerMinThreshold ?: 2.0)
        val until = vm.lastsUntil(med)
        val daily = vm.dailyQty(med)
        val whenText = med.slotList.joinToString(" · ") { "${vm.drawer(it).label} ${vm.drawer(it).time}" }

        // ---- antet ----
        MCard(Modifier.padding(bottom = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(med.name.orEmpty(), color = P.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text("  ${med.strength.orEmpty()}", color = P.textSecondary, fontSize = 14.sp)
                    }
                    Text(
                        "${med.form ?: ""} · ${med.doseLabel} / doză · $whenText",
                        color = P.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp),
                    )
                }
                DrawerBadge(med.slot)
            }
        }

        // ---- stoc ----
        StepLabel("STOC", top = 2)
        MCard(Modifier.padding(bottom = 10.dp)) {
            Row {
                StockBig("Acasă", home, unit, lowTotal, Modifier.weight(1f))
                StockBig("În cutie", box, unit, lowBox, Modifier.weight(1f))
            }
            Spacer(Modifier.height(12.dp))
            Row {
                Column(Modifier.weight(1f)) {
                    Text("Ia pe zi", color = P.textSecondary, fontSize = 11.sp)
                    Text(if (daily > 0) "${daily.fmt()} $unit" else "—", color = P.text, fontWeight = FontWeight.Bold)
                }
                Column(Modifier.weight(1f)) {
                    Text("Ajunge până pe", color = P.textSecondary, fontSize = 11.sp)
                    Text(
                        until?.format(DateTimeFormatter.ofPattern("d MMMM", RO_LOCALE)) ?: "nu se ia acum",
                        color = if (lowTotal) P.error else P.text, fontWeight = FontWeight.Bold,
                    )
                }
            }
            Text(
                "Alertă rețetă sub ${(med.stockMinThreshold ?: 5.0).fmt()} $unit (total) · alertă cutie sub ${(med.drawerMinThreshold ?: 2.0).fmt()} $unit",
                color = P.textSecondary, fontSize = 11.sp, modifier = Modifier.padding(top = 10.dp),
            )
        }

        // ---- rețeta curentă ----
        val rx = vm.prescriptions.firstOrNull()
        StepLabel("REȚETA")
        MCard(Modifier.padding(bottom = 10.dp)) {
            if (rx == null) Text("Nu ai trecut încă nicio rețetă. Apasă „Am ridicat rețeta” când iei medicamentele de la farmacie.",
                color = P.textSecondary, fontSize = 13.sp)
            else {
                Text("Ridicată pe ${prettyDate(rx.pickedAt)}", color = P.text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(
                    "${(rx.quantity ?: 0.0).fmt()} $unit" +
                        (rx.days?.let { " · ajung $it ${if (it == 1) "zi" else "zile"}" } ?: "") +
                        (rx.until?.let { " · până pe ${prettyDate(it)}" } ?: ""),
                    color = P.textSecondary, fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp),
                )
                rx.note?.takeIf { it.isNotBlank() }?.let { Text(it, color = P.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp)) }
                if (vm.prescriptions.size > 1) {
                    Text("Rețete anterioare", color = P.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                    vm.prescriptions.drop(1).take(6).forEach { r ->
                        Text("${prettyDate(r.pickedAt)} · ${(r.quantity ?: 0.0).fmt()} $unit" + (r.days?.let { " · $it zile" } ?: ""),
                            color = P.textSecondary, fontSize = 12.sp)
                    }
                }
            }
        }

        // ---- acțiuni ----
        Row(Modifier.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("Am ridicat rețeta", { dialog = "pharmacy" }, Modifier.weight(1f), icon = Icons.Outlined.LocalPharmacy, vertical = 12.dp)
            PillButton("Pune în cutie", { dialog = "box" }, Modifier.weight(1f), icon = Icons.Outlined.Inventory2, vertical = 12.dp)
        }
        Row(Modifier.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("Corectează stocul", { dialog = "adjust" }, Modifier.weight(1f), primary = false, icon = Icons.Outlined.Tune, vertical = 12.dp)
            PillButton("Editează", { onEdit(id) }, Modifier.weight(1f), primary = false, icon = Icons.Outlined.Edit, vertical = 12.dp)
        }
        PillButton("Șterge medicamentul", { dialog = "delete" }, Modifier.fillMaxWidth(), primary = false,
            icon = Icons.Outlined.Delete, textColor = P.error, bg = P.error.copy(alpha = 0.09f), vertical = 12.dp)

        // ---- istoric ----
        StepLabel("ISTORIC STOC")
        when {
            vm.stockHistoryLoading && vm.stockHistory.isEmpty() ->
                Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(24.dp), color = P.primary, strokeWidth = 2.dp)
                }
            vm.stockHistory.isEmpty() -> MCard(padding = PaddingValues(vertical = 22.dp)) {
                Text("Nicio mișcare de stoc înregistrată încă.", Modifier.fillMaxWidth(), color = P.textSecondary, textAlign = TextAlign.Center)
            }
            else -> GroupedCard {
                vm.stockHistory.forEachIndexed { i, mv ->
                    HistoryRow(mv, unit)
                    if (i < vm.stockHistory.size - 1) RowDivider()
                }
            }
        }
    }

    // ---- dialoguri ----
    val m = med ?: return
    when (dialog) {
        "pharmacy" -> {
            var qty by remember { mutableStateOf("30") }
            var note by remember { mutableStateOf("") }
            AppDialog(
                "Rețetă ridicată · ${m.name}",
                "Se adaugă la stocul de ACASĂ. Perioada (câte zile ajunge) se calculează singură din doza zilnică.",
                onDismiss = { dialog = null }, loading = vm.busy,
                onConfirm = { vm.addPrescription(m, qty, note) { dialog = null } },
            ) {
                SmallInput(qty, { qty = it }, "Câte bucăți ai ridicat?", Modifier.padding(bottom = 12.dp), number = true)
                SmallInput(note, { note = it }, "Notă (opțional)", Modifier.padding(bottom = 16.dp), placeholder = "Ex: Dr. Popescu, compensat")
            }
        }
        "box" -> {
            val week = (vm.dailyQty(m) * 7).let { if (it > 0) kotlin.math.ceil(it) else 7.0 }
            var qty by remember { mutableStateOf(minOf(week, m.home).takeIf { it > 0 }?.fmt() ?: week.fmt()) }
            AppDialog(
                "Pune în cutie · ${m.name}",
                "Bucățile se mută de ACASĂ în cutia MedTrack (acasă ai ${m.home.fmt()}). Pentru o săptămână îți trebuie ${week.fmt()}.",
                onDismiss = { dialog = null }, loading = vm.busy,
                onConfirm = { vm.loadBox(m, qty) { dialog = null } },
            ) {
                SmallInput(qty, { qty = it }, "Câte bucăți pui în cutie?", Modifier.padding(bottom = 16.dp), number = true)
            }
        }
        "adjust" -> {
            var home by remember { mutableStateOf(m.home.fmt()) }
            var drawer by remember { mutableStateOf(m.box.fmt()) }
            var note by remember { mutableStateOf("") }
            AppDialog(
                "Corectează stocul", "Pune cifrele exacte (ex. după ce ai numărat pastilele). Diferența apare în istoric.",
                onDismiss = { dialog = null }, loading = vm.busy,
                onConfirm = { vm.adjustStock(m, home, drawer, note) { dialog = null } },
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(bottom = 12.dp)) {
                    SmallInput(home, { home = it }, "Acasă", Modifier.weight(1f), number = true)
                    SmallInput(drawer, { drawer = it }, "În cutie", Modifier.weight(1f), number = true)
                }
                SmallInput(note, { note = it }, "Motiv (opțional)", Modifier.padding(bottom = 16.dp), placeholder = "Ex: am numărat, s-a pierdut o pastilă")
            }
        }
        "delete" -> AppDialog(
            "Șterge medicamentul", "Ștergi ${m.name}, rețetele și istoricul lui de stoc? Nu se poate anula.",
            onDismiss = { dialog = null }, confirmText = "Șterge", danger = true,
            onConfirm = { dialog = null; vm.deleteMedication(m); onBack() },
        )
    }
}

@Composable
private fun StockBig(label: String, value: Double, unit: String, low: Boolean, modifier: Modifier) = Column(modifier) {
    Text(label, color = P.textSecondary, fontSize = 12.sp)
    Row(verticalAlignment = Alignment.Bottom) {
        Text(value.fmt(), color = if (low) P.error else P.text, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold)
        Text(" $unit", color = P.textSecondary, fontSize = 13.sp, modifier = Modifier.padding(bottom = 5.dp))
    }
    if (low) Text("stoc scăzut", color = P.error, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
}

/** O linie din istoric: ce s-a întâmplat, când, cine, cu cât s-a schimbat stocul. */
@Composable
private fun HistoryRow(mv: StockMove, unit: String) {
    val (icon, title) = when (mv.type) {
        "initial" -> Icons.Filled.Add to "Medicament adăugat"
        "pharmacy" -> Icons.Outlined.LocalPharmacy to "Rețetă ridicată"
        "box", "drawer" -> Icons.Outlined.Inventory2 to "Pus în cutie"
        "dose" -> Icons.Outlined.CheckCircle to "Doză luată"
        else -> Icons.Outlined.Tune to "Corecție stoc"
    }
    val dHome = mv.deltaHome ?: 0.0
    val dDrawer = mv.deltaDrawer ?: 0.0
    // la „pus în cutie” contează ce a intrat în cutie; la doză, ce a scăzut în total
    val toBox = mv.type == "box" || mv.type == "drawer"
    val delta = when {
        toBox -> dDrawer
        mv.type == "dose" -> dHome + dDrawer
        else -> dHome + if (mv.type == "adjust") dDrawer else 0.0
    }
    val color: Color = when {
        mv.type == "initial" -> P.primary
        delta > 0 -> P.success
        delta < 0 -> P.error
        else -> P.textSecondary
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(34.dp).background(color.copy(alpha = 0.12f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = color, modifier = Modifier.size(18.dp))
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(title, color = P.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(
                listOfNotNull(formatWhen(mv.createdAt), mv.userName, mv.note?.takeIf { it.isNotBlank() }).joinToString(" · "),
                color = P.textSecondary, fontSize = 11.sp, maxLines = 2,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                when {
                    mv.type == "initial" -> "${(mv.homeAfter ?: dHome).fmt()} $unit"
                    delta > 0 -> "+${delta.fmt()}"
                    else -> "−${(-delta).fmt()}"
                } + if (toBox) " cutie" else "",
                color = color, fontSize = 15.sp, fontWeight = FontWeight.Bold,
            )
            Text("→ ${(mv.homeAfter ?: 0.0).fmt()} acasă · ${(mv.drawerAfter ?: 0.0).fmt()} cutie", color = P.textSecondary, fontSize = 10.sp)
        }
    }
}

/** „3 dec, 08:04” din ora serverului (UTC) în ora telefonului. */
private fun formatWhen(raw: String?): String? {
    if (raw.isNullOrBlank()) return null
    val t = runCatching { LocalDateTime.parse(raw.replace(' ', 'T').take(19)) }.getOrNull() ?: return raw
    val local = t.atOffset(ZoneOffset.UTC).atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime()
    return local.format(DateTimeFormatter.ofPattern("d MMM, HH:mm", RO_LOCALE))
}
