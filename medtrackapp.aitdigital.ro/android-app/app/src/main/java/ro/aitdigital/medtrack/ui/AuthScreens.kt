// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.

package ro.aitdigital.medtrack.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Phone
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ro.aitdigital.medtrack.AppViewModel
import ro.aitdigital.medtrack.R

@Composable
private fun AuthLayout(content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxSize().background(P.background).systemBarsPadding().imePadding()
        .verticalScroll(rememberScrollState()).padding(24.dp),
    verticalArrangement = Arrangement.Center,
    content = content,
)

@Composable
private fun H2(text: String, center: Boolean = false) = Text(
    text, Modifier.fillMaxWidth().padding(bottom = 32.dp), color = P.text, fontSize = 22.sp,
    fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp, textAlign = if (center) TextAlign.Center else TextAlign.Start,
)

@Composable
fun LoginScreen(vm: AppViewModel, onRegister: () -> Unit) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var patient by remember { mutableStateOf(false) } // pacient: telefon + PIN
    var phone by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    AuthLayout {
        Image(
            painterResource(if (P.dark) R.drawable.medtrack_logo_white else R.drawable.medtrack_logo), "MedTrack",
            Modifier.size(170.dp).align(Alignment.CenterHorizontally).padding(bottom = 12.dp),
            contentScale = ContentScale.Fit,
        )
        H2("Bine ai revenit", center = true)
        // comutator: cont cu email (aparținător / pentru mine) sau pacient cu telefon + PIN
        Row(Modifier.fillMaxWidth().padding(bottom = 18.dp).clip(RoundedCornerShape(14.dp)).background(P.surfaceAlt).padding(4.dp)) {
            listOf(false to "Cu email", true to "Sunt pacient").forEach { (v, label) ->
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(11.dp)).background(if (patient == v) P.surface else P.surfaceAlt)
                        .clickable { patient = v }.padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(label, color = if (patient == v) P.primary else P.textSecondary, fontWeight = FontWeight.Bold, fontSize = 14.sp) }
            }
        }
        if (patient) {
            Text("Telefonul și PIN-ul le primești de la aparținătorul tău.", color = P.textSecondary, fontSize = 13.sp, modifier = Modifier.padding(bottom = 14.dp))
            Input(phone, { phone = it }, "Număr de telefon", placeholder = "07xx xxx xxx", icon = Icons.Outlined.Phone, number = true)
            Input(pin, { pin = it.filter(Char::isDigit).take(4) }, "PIN (4 cifre)", placeholder = "••••", icon = Icons.Outlined.Lock, password = true)
            AppButton("Intră", { vm.loginPin(phone, pin) }, loading = vm.busy)
        } else {
            Input(email, { email = it }, "E-mail", placeholder = "nume@exemplu.ro", icon = Icons.Outlined.Email, email = true)
            Input(password, { password = it }, "Parolă", placeholder = "********", icon = Icons.Outlined.Lock, password = true)
            AppButton("Autentificare", { vm.login(email, password) }, loading = vm.busy)
            AppButton("Nu ai cont? Creează unul", onRegister, variant = BtnVariant.Outline)
        }
    }
}

@Composable
fun RegisterScreen(vm: AppViewModel, onBack: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    AuthLayout {
        H2("Creare Cont")
        Input(name, { name = it }, "Nume complet", placeholder = "Ion Popescu", icon = Icons.Outlined.Person)
        Input(email, { email = it }, "E-mail", placeholder = "nume@exemplu.ro", icon = Icons.Outlined.Email, email = true)
        Input(password, { password = it }, "Parolă", placeholder = "Minim 8 caractere", icon = Icons.Outlined.Lock, password = true)
        Input(confirm, { confirm = it }, "Confirmare Parolă", placeholder = "Reintrodu parola", icon = Icons.Outlined.Lock, password = true)
        AppButton("Înregistrare", { vm.register(name, email, password, confirm) }, loading = vm.busy)
        AppButton("Ai deja cont? Autentifică-te", onBack, variant = BtnVariant.Outline)
    }
}

/** Primul pas după înregistrare: pentru cine administrezi medicamentele. */
@Composable
fun ProfileScreen(vm: AppViewModel) {
    // null = alegere, "self" = pentru mine, "other" = aparținător, "code" = pacient cu cod
    var mode by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf("") }
    var relation by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    AuthLayout {
        when (mode) {
            null -> {
                H2("Pentru cine administrezi medicamentele?", center = true)
                OptionCard("Pentru mine", "Voi gestiona propriile tratamente și alarme.") { mode = "self" }
                OptionCard("Pentru altcineva (aparținător)", "Administrez tratamentul unui părinte, bunic, copil. Primesc notificări când ia sau nu ia medicamentele.") { mode = "other" }
                OptionCard("Am un cod de la aparținătorul meu", "Cineva din familie îmi administrează tratamentul și mi-a dat un cod de 6 cifre.") { mode = "code" }
            }
            "code" -> {
                H2("Codul de la aparținător")
                Text(
                    "Aparținătorul găsește codul în aplicația lui: Cont → Pacienți → Cod de invitație.",
                    color = P.textSecondary, fontSize = 14.sp, modifier = Modifier.padding(bottom = 16.dp),
                )
                Input(code, { code = it.filter(Char::isDigit).take(6) }, "Cod din 6 cifre", placeholder = "123456", number = true)
                AppButton("Leagă contul", { vm.joinWithCode(code) }, loading = vm.busy)
                AppButton("Înapoi", { mode = null }, variant = BtnVariant.Outline)
            }
            else -> {
                val self = mode == "self"
                H2(if (self) "Confirmare Profil" else "Detalii Pacient")
                if (!self) {
                    Input(name, { name = it }, "Numele persoanei", placeholder = "Ex: Maria Popescu")
                    Input(relation, { relation = it }, "Relația", placeholder = "Ex: Mama")
                    Text(
                        "După ce creezi profilul, din Cont → Pacienți generezi un cod de invitație pentru ca persoana să-și lege contul.",
                        color = P.textSecondary, fontSize = 13.sp, modifier = Modifier.padding(bottom = 16.dp),
                    )
                } else Text(
                    "Se va crea un profil pentru tine, cu care vei putea administra tratamentele proprii.",
                    color = P.text, fontSize = 15.sp, modifier = Modifier.padding(bottom = 24.dp),
                )
                AppButton("Finalizează", { vm.createProfile(self, name, relation) }, loading = vm.busy)
                AppButton("Înapoi", { mode = null }, variant = BtnVariant.Outline)
            }
        }
    }
}

@Composable
private fun OptionCard(title: String, text: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier.fillMaxWidth().padding(bottom = 16.dp).clip(shape).background(P.surface).border(1.dp, P.border, shape)
            .clickable(onClick = onClick).padding(24.dp),
    ) {
        Text(title, color = P.primary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Text(text, color = P.textSecondary, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
    }
}
