// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.

package ro.aitdigital.medtrack.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ro.aitdigital.medtrack.AppViewModel
import ro.aitdigital.medtrack.data.ALL_DAYS
import ro.aitdigital.medtrack.data.ExtraAlarm
import ro.aitdigital.medtrack.data.Medication
import ro.aitdigital.medtrack.data.fmt
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class Tab(val label: String, val icon: ImageVector) {
    Today("Azi", Icons.Outlined.Schedule), Box("Cutie", Icons.Outlined.GridView),
    Stock("Stoc", Icons.Outlined.Layers), Alarms("Alarme", Icons.Outlined.Notifications),
    Account("Cont", Icons.Outlined.Person),
}

private val RO = Locale.forLanguageTag("ro-RO")
private fun hhmm() = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(vm: AppViewModel, onAddMed: (Int) -> Unit, onEditMed: (Long) -> Unit, onPair: () -> Unit, onOpenMed: (Long) -> Unit) {
    var tab by rememberSaveable { mutableStateOf(Tab.Today) }
    Box(Modifier.fillMaxSize().background(P.background)) {
        PullToRefreshBox(vm.refreshing, { vm.refresh() }, Modifier.fillMaxSize()) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding()
                    .padding(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 112.dp),
            ) {
                PatientSwitcher(vm)
                when (tab) {
                    Tab.Today -> TodayTab(vm) { tab = Tab.Box }
                    Tab.Box -> BoxTab(vm, onEditMed, onAddMed, onPair)
                    Tab.Stock -> StockTab(vm, onAddMed, onOpenMed)
                    Tab.Alarms -> AlarmsTab(vm)
                    Tab.Account -> AccountTab(vm)
                }
                Spacer(Modifier.navigationBarsPadding())
            }
        }
        FloatingNav(tab, Modifier.align(Alignment.BottomCenter)) { tab = it }
        InviteDialog(vm)
        PinDialog(vm)
    }
}

/* Bară de navigare plutitoare (5 tab-uri) */
@Composable
private fun FloatingNav(active: Tab, modifier: Modifier, onSelect: (Tab) -> Unit) {
    Row(
        modifier.navigationBarsPadding().padding(start = 22.dp, end = 22.dp, bottom = 18.dp).fillMaxWidth().height(62.dp)
            .shadow(10.dp, CircleShape).clip(CircleShape).background(P.surface).border(0.5.dp, P.border, CircleShape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Tab.entries.forEach { t ->
            val on = t == active
            Column(
                Modifier.weight(1f).fillMaxHeight().clickable { onSelect(t) },
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                Icon(t.icon, null, tint = if (on) P.primary else P.textSecondary, modifier = Modifier.size(20.dp))
                Text(t.label, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = if (on) P.primary else P.textSecondary, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}

/* Cutie nouă / mutată: al cărui pacient e (fiecare pacient are cutia lui) */
@Composable
fun BoxOwnerDialog(vm: AppViewModel) {
    val id = vm.boxAssign ?: return
    AppDialog("Al cui e cutia $id?", "Cutia primește doar programul și setările pacientului ales", onDismiss = { vm.boxAssign = null }) {
        vm.boxCandidates.forEach { p ->
            val other = p.boxId?.takeIf { it != id }
            Row(
                Modifier.fillMaxWidth().padding(bottom = 6.dp).clip(RoundedCornerShape(12.dp))
                    .background(if (p.boxId == id) P.primary.copy(alpha = 0.12f) else P.surfaceAlt)
                    .clickable { vm.assignBox(id, p) }.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(if (p.isSelf) "${p.name} (eu)" else p.name.orEmpty(), color = P.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    if (other != null) Text("Are deja cutia $other (o înlocuiește)", color = P.textSecondary, fontSize = 11.sp)
                    else if (p.boxId == id) Text("Cutia e acum a lui", color = P.primary, fontSize = 11.sp)
                }
                Icon(Icons.Outlined.ChevronRight, null, tint = P.textSecondary, modifier = Modifier.size(16.dp))
            }
        }
        Spacer(Modifier.height(10.dp))
    }
}

/* Banner activ când sună cutia: fix sus, peste orice pagină a aplicației (nu se derulează) */
@Composable
fun RingingBanner(vm: AppViewModel, modifier: Modifier = Modifier) {
    val slot = vm.ringingSlot ?: return
    Column(
        modifier.statusBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp).fillMaxWidth()
            .shadow(12.dp, RoundedCornerShape(22.dp)).clip(RoundedCornerShape(22.dp)).background(P.surface)
            .border(1.dp, P.primary.copy(alpha = 0.35f), RoundedCornerShape(22.dp)).padding(16.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Notifications, null, tint = P.primary, modifier = Modifier.size(20.dp))
            Text((if (vm.ringingTest) "  Test · " else "  Sună alarma · ") + vm.drawer(slot).label, Modifier.weight(1f), color = P.text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text("Sertar $slot", color = P.primary, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BannerBtn("Am luat", P.primary, P.onPrimary, Modifier.weight(1.2f)) { vm.confirmDrawer(slot, "taken") }
            BannerBtn("Amână 5m", P.surfaceAlt, P.text, Modifier.weight(1f)) { vm.confirmDrawer(slot, "postponed") }
            BannerBtn("Oprește", P.surfaceAlt, P.error, Modifier.weight(0.9f)) { vm.confirmDrawer(slot, "skipped") }
        }
    }
}

@Composable
private fun BannerBtn(text: String, bg: Color, fg: Color, modifier: Modifier, onClick: () -> Unit) =
    Box(modifier.clip(RoundedCornerShape(12.dp)).background(bg).clickable(onClick = onClick).padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
        Text(text, color = fg, fontWeight = FontWeight.Bold, fontSize = 13.sp)
    }

/* ============================ TAB 1: AZI ============================ */

@Composable
private fun TodayTab(vm: AppViewModel, openBox: () -> Unit) {
    val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
    val ctx = LocalContext.current
    val hour = LocalTime.now().hour
    val hello = when { hour < 5 -> "Noapte bună"; hour < 12 -> "Bună dimineața"; hour < 18 -> "Bună ziua"; else -> "Bună seara" }
    val first = vm.user?.firstName ?: vm.user?.name?.substringBefore(' ').orEmpty()
    val date = LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE, d MMMM", RO)).replaceFirstChar { it.uppercase() }

    // Header
    Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(date, color = P.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Text("$hello, $first", color = P.text, fontSize = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp, modifier = Modifier.padding(top = 2.dp))
        }
        Row(Modifier.clip(CircleShape).background(P.surface).padding(horizontal = 10.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            if (vm.hasPhysicalBox) {
                Dot(if (vm.boxOnlineNow()) P.success else if (vm.box.brokerConnected) P.warning else P.error)
                Text(" " + if (vm.boxOnlineNow()) "Online" else if (vm.box.brokerConnected) "Cutie" else "Offline", color = P.text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            } else Text("Virtual", color = P.primary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.width(8.dp))
        Box(Modifier.size(34.dp).clip(CircleShape).background(P.surface).clickable { vm.toggleTheme(systemDark) }, contentAlignment = Alignment.Center) {
            Icon(if (P.dark) Icons.Outlined.LightMode else Icons.Outlined.DarkMode, "Temă", tint = P.text, modifier = Modifier.size(18.dp))
        }
    }

    // Banda săptămânii
    Row(Modifier.fillMaxWidth().padding(bottom = 18.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        for (i in 0..6) {
            val d = LocalDate.now().minusDays((6 - i).toLong())
            val today = i == 6
            val ok = vm.week.getOrElse(i) { 0 } >= 80
            Column(
                Modifier.width(42.dp).clip(RoundedCornerShape(16.dp)).background(if (today) P.primary else Color.Transparent).padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(DAY_LABELS[d.dayOfWeek.value - 1], fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = if (today) P.onPrimary.copy(alpha = 0.85f) else P.textSecondary)
                Text("${d.dayOfMonth}", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = if (today) P.onPrimary else P.text, modifier = Modifier.padding(top = 2.dp))
                Box(Modifier.padding(top = 4.dp).size(4.dp).background(if (today) P.onPrimary else if (ok) P.primary else Color.Transparent, CircleShape))
            }
        }
    }

    // întrebare de siguranță înainte de confirmarea prin atingere
    var askConfirm by remember { mutableStateOf<Int?>(null) }
    askConfirm?.let { slot ->
        AppDialog(
            "Ai luat ${vm.drawer(slot).label.lowercase()}?",
            vm.medsIn(slot).joinToString(" · ") { "${it.name} (${it.doseLabel})" } + "\nAlarma de la ${vm.slotTime(slot)} nu mai sună azi.",
            onDismiss = { askConfirm = null }, confirmText = "Da, am luat", cancelText = "Nu încă",
            onConfirm = { askConfirm = null; vm.confirmDrawer(slot, "taken") },
        )
    }

    // Card principal: inel de progres + capsule
    val (taken, total) = vm.todayProgress()
    val pct = if (total > 0) taken * 100 / total else 0
    val remaining = maxOf(0, total - taken)
    MCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ProgressRing(pct, taken, total)
            Spacer(Modifier.width(18.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    when { total == 0 -> "Nicio pastilă azi"; remaining == 0 -> "Zi completă"; else -> "Mai ai $remaining ${if (remaining == 1) "pastilă" else "pastile"} de luat" },
                    color = P.text, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                )
                Text("Se confirmă din cutie sau din alarmă", color = P.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
                Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    vm.drawers.forEach { d ->
                        val done = vm.isSlotTaken(d.slot)
                        Column(
                            Modifier.clip(RoundedCornerShape(8.dp)).clickable { tapPill(vm, d.slot, done) { askConfirm = it } },
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            PillIcon(done, 34.dp)
                            Text(vm.slotTime(d.slot), fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = if (done) P.primary else P.textSecondary)
                        }
                    }
                }
            }
        }
    }

    // Programul tău
    SectionLabel("Programul tău")
    GroupedCard {
        vm.drawers.forEachIndexed { idx, d ->
            val meds = vm.medsIn(d.slot)
            val done = vm.isSlotTaken(d.slot)
            Row(
                Modifier.fillMaxWidth().clickable { tapPill(vm, d.slot, done) { askConfirm = it } }.padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(vm.slotTime(d.slot), Modifier.width(50.dp), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = if (done) P.textSecondary else P.text)
                Column(Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(d.label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = if (done) P.textSecondary else P.text,
                        textDecoration = if (done) TextDecoration.LineThrough else null)
                    Text(
                        if (meds.isEmpty()) "Niciun medicament în acest sertar" else meds.joinToString(" · ") { "${it.name} (${it.doseLabel})" },
                        fontSize = 12.sp, color = P.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp),
                    )
                }
                Box(Modifier.clip(CircleShape).clickable { tapPill(vm, d.slot, done) { askConfirm = it } }.padding(4.dp)) { PillIcon(done, 28.dp) }
            }
            if (idx < vm.drawers.size - 1) RowDivider()
        }
    }

    // Dispozitivul tău
    SectionLabel("Dispozitivul tău")
    MCard(padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp), onClick = openBox) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PillboxIllustration(vm.boxOnlineNow(), !vm.hasPhysicalBox, vm.ringingSlot, (1..3).map { vm.isSlotTaken(it) }, hhmm())
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (vm.hasPhysicalBox) "Smart Pillbox" else "Cutie Virtuală", Modifier.weight(1f), color = P.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Icon(Icons.Outlined.ChevronRight, null, tint = P.textSecondary, modifier = Modifier.size(16.dp))
                }
                BoxStatusLine(vm)
                Text(
                    when {
                        !vm.hasPhysicalBox -> "Fără cutie fizică · alarme pe telefon"
                        vm.ringingSlot != null -> "Alarmă activă · Sertarul ${vm.ringingSlot}"
                        vm.boxOnlineNow() -> "Sincronizat cu succes la ${hhmm()}"
                        else -> "Neconectată · verifică Wi-Fi-ul"
                    },
                    color = P.textSecondary, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 2, modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }

    // Ultimele 7 zile
    val week = vm.week.toMutableList().also { if (it.size == 7) it[6] = maxOf(it[6], pct) }
    val labels = (0..6).map { i -> if (i == 6) "Azi" else DAY_LABELS[LocalDate.now().minusDays((6 - i).toLong()).dayOfWeek.value - 1] }
    MCard(Modifier.padding(top = 22.dp)) {
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text("Ultimele 7 zile", color = P.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Text("Ritmul tratamentului", color = P.text, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 2.dp))
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("${week.sum() / 7}%", color = P.primary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text("medie", color = P.textSecondary, fontSize = 11.sp)
            }
        }
        WeekChart(week, labels)
    }

    vm.lastEvent?.let { Text(it, Modifier.fillMaxWidth().padding(top = 14.dp), color = P.textSecondary, fontSize = 11.sp, textAlign = TextAlign.Center) }
}

/** Atingerea unei pastile: doar cu cel mult 15 minute înainte de oră, și cu întrebare de siguranță. */
private fun tapPill(vm: AppViewModel, slot: Int, done: Boolean, ask: (Int) -> Unit) {
    if (done) vm.message = vm.drawer(slot).label to "Ai confirmat deja acest sertar azi."
    else if (vm.medsIn(slot).isEmpty()) vm.message = vm.drawer(slot).label to "Sertarul e gol: nu ai nimic de luat la această oră."
    else vm.unlockTime(slot)?.let {
        vm.message = "Încă nu e ora" to "Doza de la ${vm.slotTime(slot)} se confirmă singură când deschizi sertarul, apeși OK pe cutie sau „Am luat” la alarmă.\n\nDe aici o poți confirma începând cu $it (cu cel mult 15 minute înainte)."
    } ?: ask(slot)
}

@Composable
private fun BoxStatusLine(vm: AppViewModel) {
    val c = when { !vm.hasPhysicalBox -> P.textSecondary; vm.boxOnlineNow() -> Color(0xFF10B981); else -> P.error }
    Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Dot(c); Spacer(Modifier.width(6.dp))
        Text(when { !vm.hasPhysicalBox -> "Mod virtual"; vm.boxOnlineNow() -> "Conectată"; else -> "Deconectată" }, color = c, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

/* ============================ TAB 2: CUTIA MEA ============================ */

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BoxTab(vm: AppViewModel, onEditMed: (Long) -> Unit, onAddMed: (Int) -> Unit, onPair: () -> Unit) {
    var rename by remember { mutableStateOf<Int?>(null) }
    var editTime by remember { mutableStateOf<Int?>(null) }
    var load by remember { mutableStateOf<Int?>(null) }
    var delete by remember { mutableStateOf<Medication?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    var askUnpair by remember { mutableStateOf(false) }
    if (showSettings) BoxSettingsDialog(vm) { showSettings = false }
    if (askUnpair) AppDialog(
        "Dezasociază cutia", "Cutia ${vm.profile?.boxId} nu mai primește programul lui ${vm.profile?.name}. O poți asocia din nou oricând.",
        onDismiss = { askUnpair = false }, confirmText = "Dezasociază", danger = true,
        onConfirm = { askUnpair = false; vm.unpairBox() },
    )

    ScreenHeader(
        if (vm.hasPhysicalBox) "Cutia mea" else "Organizator",
        if (vm.hasPhysicalBox) "Gestionează dispozitivul și cele 3 sertare" else "Mod organizator virtual · funcționează fără cutie fizică",
    )

    MCard(Modifier.padding(bottom = 16.dp), padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PillboxIllustration(vm.boxOnlineNow(), !vm.hasPhysicalBox, vm.ringingSlot, (1..3).map { vm.isSlotTaken(it) }, hhmm())
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (vm.hasPhysicalBox) "Smart Pillbox" else "Cutie Virtuală", Modifier.weight(1f), color = P.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    // setările cutiei (lumină noaptea, sonerie, volum, beculeț) într-un pop-up
                    val pr = vm.profile
                    if (vm.hasPhysicalBox && pr != null && pr.boxId != null && (pr.isOwner || pr.permissions?.boxMenu != false)) {
                        Box(Modifier.padding(end = 8.dp).size(32.dp).clip(CircleShape).background(P.primary.copy(alpha = 0.11f))
                            .clickable { showSettings = true }, contentAlignment = Alignment.Center) {
                            Icon(Icons.Outlined.Settings, "Setări cutie", tint = P.primary, modifier = Modifier.size(18.dp))
                        }
                    }
                    MiniSwitch(vm.hasPhysicalBox) { vm.toggleBoxMode() }
                }
                BoxStatusLine(vm)
                Text(
                    when {
                        !vm.hasPhysicalBox -> "Activează comutatorul dacă ai cutia fizică"
                        vm.boxOnlineNow() -> "Sincronizat cu succes la ${hhmm()}"
                        !vm.box.brokerConnected && vm.box.error != null -> "Aplicația nu ajunge la server: ${vm.box.error}"
                        !vm.box.brokerConnected -> "Aplicația se conectează la server…"
                        else -> "Verifică alimentarea sau Wi-Fi-ul cutiei"
                    },
                    color = if (vm.hasPhysicalBox && vm.box.error != null && !vm.box.brokerConnected) P.error else P.textSecondary,
                    fontSize = 11.sp, lineHeight = 15.sp, maxLines = 5, modifier = Modifier.padding(top = 4.dp),
                )
                if (vm.hasPhysicalBox && vm.boxId != null) Row(
                    Modifier.padding(top = 10.dp).clip(CircleShape).background(P.primary.copy(alpha = 0.11f)).clickable { vm.syncClock() }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.Sync, null, tint = P.primary, modifier = Modifier.size(14.dp))
                    Text(" Sincronizează", color = P.primary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        // Asocierea cutiei cu aplicația (QR / Bluetooth / Wi-Fi)
        if (vm.hasPhysicalBox) {
            Spacer(Modifier.height(12.dp))
            RowDivider()
            val owner = vm.profile
            val ownBox = owner?.boxId
            val admin = owner?.isOwner != false
            Row(
                Modifier.fillMaxWidth()
                    // asociază: oricine, dacă nu are cutie; schimbă: doar aparținătorul (de pe telefonul care o ascultă)
                    .then(if ((ownBox == null || admin) && owner?.ringsHere != false) Modifier.clickable(onClick = onPair) else Modifier)
                    .padding(top = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.Link, null, tint = if (ownBox == null) P.warning else P.primary, modifier = Modifier.size(18.dp))
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    Text(
                        when {
                            ownBox == null -> "${owner?.name ?: "Pacientul"} nu are cutie asociată"
                            !admin || owner?.isSelf == true -> "Cutia ta: $ownBox"
                            else -> "Cutia lui ${owner?.name}: $ownBox"
                        },
                        color = if (ownBox == null) P.warning else P.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    )
                    if (ownBox != null) Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        val on = vm.boxOnlineNow()
                        Dot(if (on) P.success else P.textSecondary, 7.dp)
                        Text(if (on) " Online" else " Offline", color = if (on) P.success else P.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        if (owner?.ringsHere == false) Text(" · asociată de pe telefonul lui", color = P.textSecondary, fontSize = 11.sp)
                    }
                    if (!admin && ownBox != null) Text("Doar ${owner?.caregiverName ?: "aparținătorul"} o poate dezasocia", color = P.textSecondary, fontSize = 11.sp)
                    if (admin && ownBox != null) Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        if (owner?.ringsHere != false && vm.boxCandidates.size > 1)
                            Text("Mută la alt pacient", Modifier.clickable { vm.boxAssign = ownBox }, color = P.primary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        Text("Dezasociază", Modifier.clickable { askUnpair = true }, color = P.error, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                if (owner?.ringsHere != false && (ownBox == null || admin))
                    Text(if (ownBox == null) "Asociază" else "Schimbă", color = P.primary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            // alarma: doar pe cutie sau și pe telefon
            val cur = vm.profile
            // și la aparținător, pentru pacientul cu telefonul lui (se aplică pe telefonul pacientului)
            if (cur?.boxId != null) {
                val phone = cur.permissions?.phoneAlarm != false
                Spacer(Modifier.height(12.dp))
                RowDivider()
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.NotificationsActive, null, tint = P.primary, modifier = Modifier.size(18.dp))
                    Column(Modifier.weight(1f).padding(start = 8.dp)) {
                        Text("Alarma sună și pe telefon", color = P.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            when {
                                !cur.isOwner -> if (phone) "Setat de aparținător: sună cutia și telefonul" else "Setat de aparținător: sună doar cutia"
                                !cur.ringsHere -> if (phone) "Sună cutia și telefonul lui ${cur.name}" else "Sună doar cutia; ${cur.name} primește o notificare"
                                phone -> "Sună cutia și telefonul"
                                else -> "Sună doar cutia; pe telefon primești o notificare"
                            },
                            color = P.textSecondary, fontSize = 11.sp,
                        )
                    }
                    if (cur.isOwner) MiniSwitch(phone) { vm.setPermission(cur, "phone_alarm", !phone) }
                }
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        vm.drawers.forEach { d ->
            val meds = vm.medsIn(d.slot)
            MCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(34.dp).clip(RoundedCornerShape(12.dp)).background(P.primary.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
                        Text("S${d.slot}", color = P.primary, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
                    }
                    Column(Modifier.weight(1f).padding(start = 10.dp)) {
                        Text(d.label, color = P.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        // atinge ora ca s-o schimbi (același editor ca în tab-ul Alarme)
                        Row(Modifier.clickable { editTime = d.slot }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Ora ${vm.slotTime(d.slot)}", color = P.primary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Icon(Icons.Outlined.Edit, null, tint = P.primary, modifier = Modifier.padding(start = 4.dp).size(12.dp))
                        }
                    }
                    PillButton("Redenumește", { rename = d.slot }, primary = false, vertical = 6.dp)
                }
                Spacer(Modifier.height(12.dp))
                if (meds.isNotEmpty()) {
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(P.surfaceAlt)) {
                        meds.forEachIndexed { i, m ->
                            Row(
                                Modifier.fillMaxWidth().combinedClickable(onClick = { m.id?.let(onEditMed) }, onLongClick = { delete = m })
                                    .padding(horizontal = 14.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Row {
                                        Text("${m.name} ", color = P.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                        Text(m.strength.orEmpty(), color = P.textSecondary, fontSize = 14.sp)
                                    }
                                    Text("${m.perDose.fmt()} ${m.unit}/doză · ${m.box.fmt()} în cutie", color = P.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(top = 1.dp))
                                }
                                Icon(Icons.Outlined.ChevronRight, null, tint = P.textSecondary, modifier = Modifier.size(16.dp))
                            }
                            if (i < meds.size - 1) RowDivider()
                        }
                    }
                } else Text("Sertarul este gol. Apasă „+ Pune în sertar” ca să adaugi.", color = P.textSecondary, fontSize = 13.sp)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (vm.hasPhysicalBox) PillButton("Sună acum", { vm.testBox(d.slot) }, Modifier.weight(1f), primary = false, icon = Icons.Outlined.NotificationsActive)
                    else PillButton("Am luat acum", { vm.confirmDrawer(d.slot, "taken") }, Modifier.weight(1f), primary = false)
                    PillButton("+ Pune în cutie", { if (vm.medsIn(d.slot).isEmpty()) onAddMed(d.slot) else load = d.slot }, Modifier.weight(1f))
                }
            }
        }
    }

    editTime?.let { slot -> QuickAlarmDialog(vm, slot) { editTime = null } }

    rename?.let { slot ->
        var text by remember(slot) { mutableStateOf(vm.drawer(slot).label) }
        AppDialog("Nume pentru Sertarul $slot", onDismiss = { rename = null }, loading = vm.busy,
            onConfirm = { vm.renameDrawer(slot, text) { rename = null } }) {
            SmallInput(text, { text = it }, placeholder = "Ex: Dimineață, Vitamine, Inimă", modifier = Modifier.padding(bottom = 16.dp))
        }
    }

    load?.let { slot ->
        var ids by remember(slot) { mutableStateOf(vm.medsIn(slot).mapNotNull { it.id }.toSet()) }
        var qty by remember(slot) { mutableStateOf("7") }
        AppDialog(
            "Pune în cutie · ${vm.drawer(slot).label}", "Pastilele se mută din stocul de acasă în cutie (${ids.size} selectate)",
            onDismiss = { load = null }, confirmText = "Pune în cutie", loading = vm.busy,
            onConfirm = { vm.loadDrawer(slot, ids, qty) { load = null } },
        ) {
            Column(Modifier.heightIn(max = 170.dp).verticalScroll(rememberScrollState()).padding(bottom = 12.dp)) {
                vm.medsIn(slot).forEach { m ->
                    val id = m.id ?: return@forEach
                    val sel = id in ids
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 6.dp).clip(RoundedCornerShape(12.dp))
                            .background(if (sel) P.primary.copy(alpha = 0.12f) else P.surfaceAlt)
                            .clickable { ids = if (sel) ids - id else ids + id }.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("${m.name} ${m.strength.orEmpty()}", color = if (sel) P.primary else P.text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text("Acasă: ${m.home.fmt()} · în cutie: ${m.box.fmt()} ${m.unit}", color = P.textSecondary, fontSize = 11.sp)
                        }
                        Icon(if (sel) Icons.Filled.CheckBox else Icons.Outlined.CheckBoxOutlineBlank, null, tint = if (sel) P.primary else P.textSecondary, modifier = Modifier.size(20.dp))
                    }
                }
            }
            SmallInput(qty, { qty = it }, "Câte bucăți din fiecare pui în cutie?", Modifier.padding(bottom = 14.dp), number = true)
            Text("+ Medicamentul nu e în listă? Creează unul nou", Modifier.fillMaxWidth().clickable { load = null; onAddMed(slot) }.padding(bottom = 12.dp),
                color = P.primary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        }
    }

    delete?.let { m ->
        AppDialog("Șterge medicamentul", "Sigur vrei să ștergi ${m.name}?", onDismiss = { delete = null },
            confirmText = "Șterge", danger = true, onConfirm = { vm.deleteMedication(m); delete = null })
    }
}

/* Setări cutie (pop-up din rotița de lângă „Smart Pillbox”): lumina de noapte, sonerie + volum, beculețul de pe placă */
@Composable
private fun BoxSettingsDialog(vm: AppViewModel, onClose: () -> Unit) {
    val cur = vm.profile ?: return onClose()
    val bs = cur.boxSettings ?: ro.aitdigital.medtrack.data.BoxSettings()
    val sound = bs.sound != false
    // valorile se trimit când ridici degetul de pe glisor (cutia arată / sună imediat ca probă)
    var night by remember(bs.night) { mutableStateOf((bs.night ?: 10).toFloat()) }
    var volume by remember(bs.volume) { mutableStateOf((bs.volume ?: 100).toFloat()) }

    AppDialog("Setări cutie", cur.boxId?.let { "Cutia $it · ${cur.name}" }, onDismiss = onClose, confirmText = "Gata", cancelText = null, onConfirm = onClose) {
        SettingTitle(Icons.Outlined.DarkMode, "Lumina ecranului noaptea", "22:00 – 06:00 · ${night.toInt()}%")
        Slider(
            night, { night = it }, valueRange = 1f..100f,
            onValueChangeFinished = { vm.setBoxSetting("night", night.toInt()) },
            colors = SliderDefaults.colors(thumbColor = P.primary, activeTrackColor = P.primary, inactiveTrackColor = P.surfaceAlt),
        )
        Text("Ecranul cutiei arată 4 secunde lumina aleasă", color = P.textSecondary, fontSize = 11.sp, modifier = Modifier.padding(bottom = 12.dp))

        RowDivider(); Spacer(Modifier.height(12.dp))
        SettingSwitch(Icons.Outlined.VolumeUp, "Soneria la alarmă",
            if (sound) "Sună și se aprinde luminița sertarului" else "Doar luminița sertarului, fără sunet", sound, true) {
            vm.setBoxSetting("sound", !sound)
        }
        if (sound) {
            Text("Volum · ${volume.toInt()}%", color = P.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 10.dp))
            Slider(
                volume, { volume = it }, valueRange = 1f..100f,
                onValueChangeFinished = { vm.setBoxSetting("volume", volume.toInt()) },
                colors = SliderDefaults.colors(thumbColor = P.primary, activeTrackColor = P.primary, inactiveTrackColor = P.surfaceAlt),
            )
            Text("Cutia face un bip la volumul ales", color = P.textSecondary, fontSize = 11.sp, modifier = Modifier.padding(bottom = 12.dp))
        } else Spacer(Modifier.height(12.dp))

        if (cur.isOwner) {
            RowDivider(); Spacer(Modifier.height(12.dp))
            val led = bs.led != false
            SettingSwitch(Icons.Outlined.Lightbulb, "Beculețul albastru de pe placă",
                if (led) "Arată starea conexiunii" else "Stins (cel roșu, de alimentare, nu se poate stinge)", led, true) {
                vm.setBoxSetting("led", !led)
            }
            Spacer(Modifier.height(14.dp))
        }
    }
}

@Composable
private fun SettingTitle(icon: ImageVector, title: String, sub: String) {
    Row(Modifier.padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = P.primary, modifier = Modifier.size(18.dp))
        Column(Modifier.padding(start = 8.dp)) {
            Text(title, color = P.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(sub, color = P.textSecondary, fontSize = 11.sp)
        }
    }
}

@Composable
private fun SettingSwitch(icon: ImageVector, title: String, sub: String, on: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = P.primary, modifier = Modifier.size(18.dp))
        Column(Modifier.weight(1f).padding(start = 8.dp, end = 8.dp)) {
            Text(title, color = P.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(sub, color = P.textSecondary, fontSize = 11.sp)
        }
        if (enabled) MiniSwitch(on, onToggle)
        else Text(if (on) "Pornit" else "Oprit", color = P.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

/* ============================ TAB 3: STOC ============================ */

@Composable
private fun StockTab(vm: AppViewModel, onAddMed: (Int) -> Unit, onOpenMed: (Long) -> Unit) {
    val fmtDate = DateTimeFormatter.ofPattern("d MMM", RO)
    val others = vm.profiles.filter { it.id != vm.profile?.id && it.can("meds") }
    var importFrom by remember { mutableStateOf<ro.aitdigital.medtrack.data.Profile?>(null) }
    var pickSource by remember { mutableStateOf(false) }
    ScreenHeader("Rețete & Stoc", "Acasă, în cutie și până când ajung") {
        if (others.isNotEmpty() && vm.can("meds")) {
            PillButton("Importă", { if (others.size == 1) { importFrom = others[0]; vm.loadImportSource(others[0].id!!) } else pickSource = true },
                primary = false, icon = Icons.Outlined.Download, vertical = 8.dp, bg = P.surface)
            Spacer(Modifier.width(8.dp))
        }
        PillButton("Nou", { onAddMed(1) }, icon = Icons.Filled.Add, vertical = 8.dp)
    }
    if (pickSource) AppDialog("Importă de la", "Alege pacientul de la care aduci medicamentele", onDismiss = { pickSource = false }) {
        others.forEach { p ->
            Text(p.name.orEmpty(), Modifier.fillMaxWidth().padding(bottom = 6.dp).clip(RoundedCornerShape(12.dp)).background(P.surfaceAlt)
                .clickable { pickSource = false; importFrom = p; vm.loadImportSource(p.id!!) }.padding(horizontal = 14.dp, vertical = 12.dp),
                color = P.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(10.dp))
    }
    importFrom?.let { src -> ImportMedsDialog(vm, src) { importFrom = null } }

    // alertă: medicamentul care se termină primul (în mai puțin de 7 zile)
    vm.meds.mapNotNull { m -> vm.lastsUntil(m)?.let { m to it } }
        .filter { (_, until) -> until.isBefore(LocalDate.now().plusDays(7)) }
        .minByOrNull { it.second }?.let { (m, until) ->
            MCard(Modifier.padding(bottom = 18.dp), padding = PaddingValues(horizontal = 18.dp, vertical = 14.dp), onClick = { m.id?.let(onOpenMed) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Dot(P.error, 9.dp); Spacer(Modifier.width(10.dp))
                    Text(
                        androidx.compose.ui.text.buildAnnotatedString {
                            pushStyle(androidx.compose.ui.text.SpanStyle(color = P.text, fontWeight = FontWeight.Bold)); append(m.name.orEmpty()); pop()
                            append(" se termină pe ${until.format(fmtDate)} — pregătește rețeta")
                        },
                        Modifier.weight(1f), color = P.textSecondary, fontSize = 13.sp, maxLines = 2,
                    )
                    Icon(Icons.Outlined.ChevronRight, null, tint = P.textSecondary, modifier = Modifier.size(16.dp))
                }
            }
        }

    SectionLabel("Medicamentele tale", Modifier.padding(top = 0.dp))
    if (vm.meds.isEmpty()) MCard(padding = PaddingValues(vertical = 28.dp)) {
        Text("Nu ai adăugat încă niciun medicament.", Modifier.fillMaxWidth(), color = P.textSecondary, fontSize = 14.sp, textAlign = TextAlign.Center)
    } else GroupedCard {
        vm.meds.forEachIndexed { idx, m ->
            val until = vm.lastsUntil(m)
            val low = until != null && until.isBefore(LocalDate.now().plusDays(7))
            Row(Modifier.fillMaxWidth().clickable { m.id?.let(onOpenMed) }.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 10.dp)) {
                    Row {
                        Text("${m.name} ", color = P.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text(m.strength.orEmpty(), color = P.textSecondary, fontSize = 13.sp)
                    }
                    Text("Acasă ${m.home.fmt()} · în cutie ${m.box.fmt()} ${m.unit}", color = P.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
                }
                if (low) { Dot(P.error, 8.dp); Spacer(Modifier.width(8.dp)) }
                Text(until?.let { "până pe ${it.format(fmtDate)}" } ?: "nu se ia", fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                    color = if (low) P.error else P.textSecondary)
                Icon(Icons.Outlined.ChevronRight, null, tint = P.textSecondary, modifier = Modifier.padding(start = 8.dp).size(16.dp))
            }
            if (idx < vm.meds.size - 1) RowDivider()
        }
    }
}

/* Aduce medicamente de la alt pacient (ex. puse din greșeală la profilul propriu): mută sau copiază */
@Composable
private fun ImportMedsDialog(vm: AppViewModel, src: ro.aitdigital.medtrack.data.Profile, onClose: () -> Unit) {
    var ids by remember(src.id) { mutableStateOf(emptySet<Long>()) }
    var move by remember(src.id) { mutableStateOf(true) }
    val list = vm.importSource
    AppDialog(
        "Importă de la ${src.name}", "La ${vm.profile?.name ?: "pacientul curent"} · ${ids.size} selectate",
        onDismiss = onClose, confirmText = if (move) "Mută" else "Copiază", loading = vm.busy,
        onConfirm = { vm.importMeds(ids, move, onClose) },
    ) {
        Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(true to "Mută", false to "Copiază").forEach { (m, txt) ->
                val on = move == m
                Box(Modifier.weight(1f).clip(CircleShape).background(if (on) P.primary else P.surfaceAlt).clickable { move = m }.padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center) {
                    Text(txt, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (on) P.onPrimary else P.text)
                }
            }
        }
        Text(
            if (move) "Dispar de la ${src.name} și trec aici cu tot cu stoc, rețete și istoric. Potrivit dacă le-ai pus din greșeală acolo."
            else "Rămân și la ${src.name}; aici se creează o copie (nume, doză, sertare) cu stocul 0.",
            color = P.textSecondary, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(bottom = 12.dp),
        )
        when {
            list == null -> Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp)) }
            list.isEmpty() -> Text("${src.name} nu are medicamente.", color = P.textSecondary, fontSize = 13.sp, modifier = Modifier.padding(bottom = 14.dp))
            else -> Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState()).padding(bottom = 12.dp)) {
                list.forEach { m ->
                    val id = m.id ?: return@forEach
                    val sel = id in ids
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 6.dp).clip(RoundedCornerShape(12.dp))
                            .background(if (sel) P.primary.copy(alpha = 0.12f) else P.surfaceAlt)
                            .clickable { ids = if (sel) ids - id else ids + id }.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("${m.name} ${m.strength.orEmpty()}", color = if (sel) P.primary else P.text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text("${m.doseLabel}/doză · sertar ${m.slotList.joinToString(", ")}", color = P.textSecondary, fontSize = 11.sp)
                        }
                        Icon(if (sel) Icons.Filled.CheckBox else Icons.Outlined.CheckBoxOutlineBlank, null, tint = if (sel) P.primary else P.textSecondary, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}

/* ============================ TAB 4: ALARME = SERTARELE ============================ */

@Composable
private fun AlarmsTab(vm: AppViewModel) {
    var editSlot by remember { mutableStateOf<Int?>(null) }
    ScreenHeader("Alarme") {
        PillButton("Test sunet", { vm.testPhoneAlarm() }, primary = false, icon = Icons.Outlined.VolumeUp, vertical = 8.dp, bg = P.surface)
    }
    GroupedCard {
        vm.drawers.forEachIndexed { idx, d ->
            val meds = vm.medsIn(d.slot)
            Row(Modifier.fillMaxWidth().clickable { editSlot = d.slot }.padding(horizontal = 18.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(d.time, color = if (d.isOn) P.text else P.textSecondary, fontSize = 32.sp, fontWeight = FontWeight.Light, letterSpacing = (-0.5).sp)
                    Text("${d.label} · ${formatDays(d.days)}", color = if (d.isOn) P.primary else P.textSecondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 2.dp))
                    Text(if (meds.isEmpty()) "Sertar gol – nu sună" else meds.joinToString { it.name.orEmpty() }, color = P.textSecondary, fontSize = 12.sp, maxLines = 1, modifier = Modifier.padding(top = 2.dp))
                }
                MiniSwitch(d.isOn) { vm.toggleDrawer(d.slot, !d.isOn) }
            }
            if (idx < vm.drawers.size - 1) RowDivider()
        }
    }
    Text(
        "Medicamentele se pun în sertare din pagina lor (Stoc → medicament → Editează). Un medicament luat de 2 ori pe zi stă în 2 sertare.",
        color = P.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(top = 12.dp, start = 4.dp, end = 4.dp),
    )
    editSlot?.let { slot -> QuickAlarmDialog(vm, slot) { editSlot = null } }

    // ---- Alarme suplimentare: doar pe telefon (ex. un tratament scurt cât ești răcit) ----
    var editExtra by remember { mutableStateOf<ExtraAlarm?>(null) }
    var addExtra by remember { mutableStateOf(false) }
    val fmtDay = DateTimeFormatter.ofPattern("d MMM", RO)
    Row(Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(start = 4.dp)) {
            Text("Alarme suplimentare", color = P.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text("Sună doar pe telefon, nu pe cutie", color = P.textSecondary, fontSize = 12.sp)
        }
        PillButton("Adaugă", { addExtra = true }, icon = Icons.Filled.Add, vertical = 8.dp)
    }
    val extras = vm.extraAlarms.orEmpty()
    if (extras.isEmpty()) MCard(padding = PaddingValues(horizontal = 18.dp, vertical = 16.dp)) {
        Text(
            "Ex.: ești răcit și trebuie să iei ceva în plus, la alte ore decât sertarele. Adaugă o alarmă, alege până când sună, și se oprește singură.",
            color = P.textSecondary, fontSize = 13.sp, lineHeight = 18.sp,
        )
    } else GroupedCard {
        extras.forEachIndexed { idx, a ->
            val active = a.isOn && !a.expired
            Row(Modifier.fillMaxWidth().clickable { editExtra = a }.padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(a.hhmm, color = if (active) P.text else P.textSecondary, fontSize = 26.sp, fontWeight = FontWeight.Light)
                    Text(a.label.orEmpty(), color = if (active) P.primary else P.textSecondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Text(
                        when {
                            a.expired -> "Terminată pe ${a.untilDate?.format(fmtDay)}"
                            a.untilDate != null -> "${formatDays(a.days)} · până pe ${a.untilDate?.format(fmtDay)}"
                            else -> formatDays(a.days)
                        },
                        color = P.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(top = 1.dp),
                    )
                }
                if (!a.expired) MiniSwitch(a.isOn) { vm.toggleExtraAlarm(a) }
            }
            if (idx < extras.size - 1) RowDivider()
        }
    }
    if (addExtra) ExtraAlarmDialog(vm, null) { addExtra = false }
    editExtra?.let { a -> ExtraAlarmDialog(vm, a) { editExtra = null } }
}

/* Alarmă suplimentară: ce iei, ora, zilele și până când (se oprește singură) */
@Composable
private fun ExtraAlarmDialog(vm: AppViewModel, a: ExtraAlarm?, onClose: () -> Unit) {
    val t = (a?.hhmm ?: "16:00").split(":")
    var hh by remember { mutableStateOf(t.getOrElse(0) { "16" }) }
    var mm by remember { mutableStateOf(t.getOrElse(1) { "00" }) }
    var label by remember { mutableStateOf(a?.label.orEmpty()) }
    var days by remember { mutableStateOf(a?.days ?: ALL_DAYS) }
    var until by remember { mutableStateOf(a?.untilDate ?: if (a == null) LocalDate.now().plusDays(4) else null) }
    var askDelete by remember { mutableStateOf(false) }
    val fmt = DateTimeFormatter.ofPattern("d MMM", RO)

    AppDialog(
        if (a == null) "Alarmă suplimentară" else "Editează alarma", "Sună doar pe telefon, nu pe cutie",
        onDismiss = onClose, loading = vm.busy,
        onConfirm = { vm.saveExtraAlarm(a?.id, label, "$hh:$mm", if (days.size == 7) emptyList() else days, until?.toString(), onClose) },
    ) {
        SmallInput(label, { label = it }, "Ce iei", Modifier.padding(bottom = 14.dp), placeholder = "Ex: Nurofen 1 pastilă, sirop tuse")
        TimeWheelPicker(hh.toIntOrNull() ?: 16, mm.toIntOrNull() ?: 0, { h, m -> hh = "%02d".format(h); mm = "%02d".format(m) }, big = false)
        Text("Zilele", color = P.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 14.dp, bottom = 8.dp))
        DaysPicker(days, square = true) { day -> days = if (day in days) (days - day).ifEmpty { days } else (days + day).sorted() }
        Text("Până când sună", color = P.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 14.dp, bottom = 8.dp))
        // 3 / 5 / 7 / 10 zile de azi (inclusiv azi) sau fără sfârșit
        val options = listOf(3, 5, 7, 10).map { "$it zile" to LocalDate.now().plusDays(it - 1L) } + ("Mereu" to null)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEach { (txt, date) ->
                val on = until == date
                Box(Modifier.weight(1f).clip(CircleShape).background(if (on) P.primary else P.surfaceAlt)
                    .clickable { until = date }.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                    Text(txt, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = if (on) P.onPrimary else P.text, maxLines = 1)
                }
            }
        }
        Text(
            until?.let { "Ultima zi: ${it.format(fmt)}, apoi se oprește singură" } ?: "Sună până o oprești tu",
            color = P.textSecondary, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp, bottom = 14.dp),
        )
        if (a != null) Text(
            "Șterge alarma", Modifier.fillMaxWidth().clickable { askDelete = true }.padding(bottom = 14.dp),
            color = P.error, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
        )
    }
    if (askDelete && a != null) AppDialog(
        "Șterge alarma", "Ștergi alarma „${a.label}” de la ${a.hhmm}?", onDismiss = { askDelete = false },
        confirmText = "Șterge", danger = true, onConfirm = { askDelete = false; vm.deleteExtraAlarm(a, onClose) },
    )
}

/* Ora și zilele unui sertar */
@Composable
private fun QuickAlarmDialog(vm: AppViewModel, slot: Int, onClose: () -> Unit) {
    val d = vm.drawer(slot)
    val t = d.time.split(":")
    var hh by remember { mutableStateOf(t.getOrElse(0) { "08" }.padStart(2, '0')) }
    var mm by remember { mutableStateOf(t.getOrElse(1) { "00" }.padStart(2, '0')) }
    var days by remember { mutableStateOf(d.days) }

    AppDialog("Ora · ${d.label}", "Glisează cifrele sau atinge-le ca să scrii ora", onDismiss = onClose, loading = vm.busy, onConfirm = {
        val h = hh.toIntOrNull(); val m = mm.toIntOrNull()
        if (h == null || m == null || h !in 0..23 || m !in 0..59) vm.message = "Oră invalidă" to "Introdu o oră între 00–23 și minute între 00–59."
        else vm.saveDrawerAlarm(slot, "%02d:%02d".format(h, m), if (days.size == 7) emptyList() else days, onClose)
    }) {
        TimeWheelPicker(hh.toIntOrNull() ?: 8, mm.toIntOrNull() ?: 0, { h, m -> hh = "%02d".format(h); mm = "%02d".format(m) }, big = false)
        Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("08:00", "13:00", "19:00", "21:00").forEach { p ->
                val on = "$hh:$mm" == p
                Box(Modifier.weight(1f).clip(CircleShape).background(if (on) P.primary else P.surfaceAlt)
                    .clickable { hh = p.take(2); mm = p.takeLast(2) }.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                    Text(p, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (on) P.onPrimary else P.text)
                }
            }
        }
        Text("Zilele", color = P.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 8.dp))
        DaysPicker(days, square = true) { day -> days = if (day in days) (days - day).ifEmpty { days } else (days + day).sorted() }
        Row(Modifier.padding(top = 8.dp, bottom = 18.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Toate zilele", Modifier.clickable { days = ALL_DAYS }, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = P.primary)
            Text("Doar L – V", Modifier.clickable { days = listOf(1, 2, 3, 4, 5) }, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = P.textSecondary)
        }
    }
}

/* ============================ TAB 5: CONT ============================ */

@Composable
private fun AccountTab(vm: AppViewModel) {
    val u = vm.user
    val parts = u?.name.orEmpty().trim().split(Regex("\\s+"))
    var first by remember(u) { mutableStateOf(u?.firstName ?: parts.firstOrNull().orEmpty()) }
    var last by remember(u) { mutableStateOf(u?.lastName ?: parts.drop(1).joinToString(" ")) }
    var email by remember(u) { mutableStateOf(u?.email.orEmpty()) }
    var phone by remember(u) { mutableStateOf(u?.phone.orEmpty()) }
    var doctor by remember(u) { mutableStateOf(u?.familyDoctor.orEmpty()) }
    var showPwd by remember { mutableStateOf(false) }
    var cur by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var askLogout by remember { mutableStateOf(false) }

    Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).background(P.primary.copy(alpha = 0.13f), CircleShape), contentAlignment = Alignment.Center) {
            Text((first.ifBlank { u?.name ?: "U" }.take(1) + last.take(1)).uppercase(), color = P.primary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.padding(start = 12.dp)) {
            Text("Contul meu", color = P.text, fontSize = 24.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp)
            Text(email.ifBlank { u?.email.orEmpty() }, color = P.textSecondary, fontSize = 12.sp)
        }
    }

    MCard(Modifier.padding(bottom = 14.dp)) {
        Row(Modifier.padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SmallInput(first, { first = it }, "Prenume", Modifier.weight(1f), placeholder = "Ex: Alex")
            SmallInput(last, { last = it }, "Nume", Modifier.weight(1f), placeholder = "Ex: Popescu")
        }
        SmallInput(email, { email = it }, "Adresă de email asociată", Modifier.padding(bottom = 12.dp), placeholder = "nume@email.ro", email = true)
        SmallInput(phone, { phone = it }, "Telefon (opțional)", Modifier.padding(bottom = 12.dp), placeholder = "07xx xxx xxx")
        SmallInput(doctor, { doctor = it }, "Medic de familie (opțional)", Modifier.padding(bottom = 16.dp), placeholder = "Ex: Dr. Ionescu Maria")
        PillButton("Salvează datele", { vm.saveAccount(first, last, email, phone, doctor) }, Modifier.fillMaxWidth(), loading = vm.busy, vertical = 13.dp)
    }

    MCard(Modifier.padding(bottom = 14.dp), padding = PaddingValues(14.dp)) {
        Row(Modifier.fillMaxWidth().clickable { showPwd = !showPwd }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Lock, null, tint = P.text, modifier = Modifier.size(17.dp))
            Text("  Resetare parolă", Modifier.weight(1f), color = P.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Icon(if (showPwd) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown, null, tint = P.textSecondary)
        }
        if (showPwd) Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SmallInput(cur, { cur = it }, placeholder = "Parola actuală", password = true)
            SmallInput(new, { new = it }, placeholder = "Parola nouă (minim 6 caractere)", password = true)
            SmallInput(confirm, { confirm = it }, placeholder = "Confirmă parola nouă", password = true)
            PillButton("Actualizează parola", { vm.changePassword(cur, new, confirm) { cur = ""; new = ""; confirm = ""; showPwd = false } },
                Modifier.fillMaxWidth(), primary = false, textColor = P.primary, loading = vm.busy)
        }
    }

    CareSection(vm)

    PillButton("Deconectare", { askLogout = true }, Modifier.fillMaxWidth(), icon = Icons.AutoMirrored.Outlined.Logout,
        bg = P.error.copy(alpha = 0.09f), textColor = P.error, vertical = 14.dp)

    if (askLogout) AppDialog("Deconectare", "Vrei să te deconectezi din cont?", onDismiss = { askLogout = false },
        cancelText = "Nu", confirmText = "Deconectează-mă", danger = true, onConfirm = { askLogout = false; vm.logout() })
}
