// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.

package ro.aitdigital.medtrack

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import ro.aitdigital.medtrack.alarm.AlarmScheduler
import ro.aitdigital.medtrack.alarm.Notifs
import ro.aitdigital.medtrack.data.Repo
import ro.aitdigital.medtrack.ui.*

class MedTrackApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Repo.init(this)
        Notifs.ensureChannels(this)
        ro.aitdigital.medtrack.care.Care.ensureChannel(this)
    }
}

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)

        setContent {
            val dark = vm.darkMode ?: isSystemInDarkTheme()
            SideEffect { // iconițe status bar deschise/închise după temă
                androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark
                }
            }
            MedTrackTheme(dark) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.fillMaxSize()) {
                        AppNav(vm)
                        // alarma cutiei: mereu vizibilă sus, pe orice pagină și oricât derulezi
                        if (vm.user != null && !vm.booting) RingingBanner(vm, Modifier.align(Alignment.TopCenter))
                    }
                    PermissionPrompt()
                    BoxOwnerDialog(vm)
                    vm.message?.let { (title, text) ->
                        AppDialog(title, onDismiss = { vm.message = null }, confirmText = "OK", cancelText = null, onConfirm = { vm.message = null }) {
                            Text(text, color = P.text, fontSize = 14.sp, modifier = Modifier.padding(bottom = 16.dp))
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (vm.user != null) vm.refresh()
    }

    /** Alarmele trebuie să sune exact la oră și peste lockscreen → cerem permisiunile speciale. */
    @Composable
    private fun PermissionPrompt() {
        var dismissed by remember { mutableStateOf(false) }
        val needExact = !AlarmScheduler.canScheduleExact(this)
        val needFullScreen = Build.VERSION.SDK_INT >= 34 &&
            !getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
        if (dismissed || vm.user == null || (!needExact && !needFullScreen)) return
        AppDialog(
            "Permisiune necesară", onDismiss = { dismissed = true },
            cancelText = "Mai târziu", confirmText = "Deschide setări",
            onConfirm = {
                dismissed = true
                val uri = Uri.parse("package:$packageName")
                val action = when {
                    needExact && Build.VERSION.SDK_INT >= 31 -> Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM
                    Build.VERSION.SDK_INT >= 34 -> Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT
                    else -> Settings.ACTION_APPLICATION_DETAILS_SETTINGS
                }
                runCatching { startActivity(Intent(action, uri)) }
            },
        ) {
            Text(
                "Ca alarmele să sune exact la oră și peste ecranul blocat, activează „Alarme și mementouri” și „Notificări pe tot ecranul” pentru MedTrack.",
                color = P.text, fontSize = 14.sp, modifier = Modifier.padding(bottom = 16.dp),
            )
        }
    }
}

@Composable
private fun AppNav(vm: AppViewModel) {
    if (vm.booting) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    val nav = rememberNavController()
    val start = when {
        vm.user == null -> "login"
        vm.needsProfile -> "profile"
        else -> "home"
    }
    // la login / logout / profil nou schimbăm „rădăcina” navigării
    LaunchedEffect(start) {
        if (nav.currentDestination?.route != start) nav.navigate(start) { popUpTo(nav.graph.id) { inclusive = true } }
    }

    val initial = remember { start }
    NavHost(nav, startDestination = initial) {
        composable("login") { LoginScreen(vm, onRegister = { nav.navigate("register") }) }
        composable("register") { RegisterScreen(vm, onBack = { nav.popBackStack() }) }
        composable("profile") { ProfileScreen(vm) }
        composable("home") {
            HomeScreen(
                vm,
                onAddMed = { slot -> nav.navigate("med?slot=$slot") },
                onEditMed = { id -> nav.navigate("med?id=$id") },
                onPair = { nav.navigate("pair") },
                onOpenMed = { id -> nav.navigate("medinfo/$id") },
            )
        }
        composable(
            "med?id={id}&slot={slot}",
            arguments = listOf(
                navArgument("id") { type = NavType.LongType; defaultValue = -1L },
                navArgument("slot") { type = NavType.IntType; defaultValue = 1 },
            ),
        ) { e ->
            MedicationScreen(
                vm,
                id = e.arguments?.getLong("id")?.takeIf { it > 0 },
                presetSlot = e.arguments?.getInt("slot") ?: 1,
                onBack = { nav.popBackStack() },
            )
        }
        composable("pair") { PairScreen(vm, onBack = { nav.popBackStack() }) }
        composable("medinfo/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { e ->
            MedDetailScreen(
                vm, id = e.arguments?.getLong("id") ?: -1L,
                onBack = { nav.popBackStack() },
                onEdit = { id -> nav.navigate("med?id=$id") },
            )
        }
    }
}
