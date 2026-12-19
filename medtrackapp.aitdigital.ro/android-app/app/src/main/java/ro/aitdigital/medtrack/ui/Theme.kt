// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.

package ro.aitdigital.medtrack.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

/* ------------------------------------------------------------------
 * Paleta MedTrack (identică cu tokens.ts din aplicația inițială):
 * Teal + negru pur OLED (dark) / gri cald (light)
 * ------------------------------------------------------------------ */
data class Palette(
    val dark: Boolean,
    val primary: Color, val onPrimary: Color,
    val background: Color, val surface: Color, val surfaceAlt: Color,
    val text: Color, val textSecondary: Color, val border: Color,
    val error: Color, val success: Color, val warning: Color,
)

val LightPalette = Palette(
    dark = false,
    primary = Color(0xFF0D9488), onPrimary = Color.White,
    background = Color(0xFFF2F2F7), surface = Color.White, surfaceAlt = Color(0xFFEEF0F4),
    text = Color(0xFF111113), textSecondary = Color(0xFF767680), border = Color(0xFFE5E7EB),
    error = Color(0xFFEF4444), success = Color(0xFF10B981), warning = Color(0xFFF59E0B),
)
val DarkPalette = Palette(
    dark = true,
    primary = Color(0xFF2DD4BF), onPrimary = Color(0xFF022C22),
    background = Color.Black, surface = Color(0xFF131315), surfaceAlt = Color(0xFF1E1E21),
    text = Color.White, textSecondary = Color(0xFF8E8E93), border = Color(0xFF242428),
    error = Color(0xFFF87171), success = Color(0xFF34D399), warning = Color(0xFFFBBF24),
)

val LocalPalette = staticCompositionLocalOf { LightPalette }
val P: Palette @Composable get() = LocalPalette.current

@Composable
fun MedTrackTheme(dark: Boolean, content: @Composable () -> Unit) {
    val p = if (dark) DarkPalette else LightPalette
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = p.primary, onPrimary = p.onPrimary, background = p.background, onBackground = p.text,
        surface = p.surface, onSurface = p.text, surfaceVariant = p.surfaceAlt, onSurfaceVariant = p.textSecondary,
        outline = p.border, error = p.error, surfaceContainerHigh = p.surface,
    )
    CompositionLocalProvider(LocalPalette provides p) { MaterialTheme(colorScheme = scheme, content = content) }
}

/* ---------------- Card (radius 24, umbră discretă în light, chenar în dark) ---------------- */
@Composable
fun MCard(
    modifier: Modifier = Modifier,
    padding: PaddingValues = PaddingValues(18.dp),
    radius: Dp = 24.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(radius)
    Column(
        modifier
            .fillMaxWidth()
            .then(if (P.dark) Modifier.border(1.dp, P.border, shape) else Modifier.shadow(2.dp, shape, ambientColor = Color(0x14000000), spotColor = Color(0x14000000)))
            .clip(shape)
            .background(P.surface)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(padding),
        content = content,
    )
}

/** Card cu rânduri despărțite de linii fine (stil listă iOS) */
@Composable
fun GroupedCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    MCard(modifier, padding = PaddingValues(0.dp), content = content)

@Composable
fun RowDivider() = HorizontalDivider(thickness = 0.5.dp, color = P.border)

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier.padding(start = 4.dp, top = 22.dp, bottom = 8.dp), color = P.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)

/** Titlu mare de tab (26sp) + subtitlu */
@Composable
fun ScreenHeader(title: String, subtitle: String? = null, subtitleOnTop: Boolean = false, action: @Composable (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            if (subtitleOnTop && subtitle != null) Text(subtitle, color = P.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Text(title, color = P.text, fontSize = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp)
            if (!subtitleOnTop && subtitle != null) Text(subtitle, color = P.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
        }
        action?.invoke()
    }
}

/* ---------------- Butoane ---------------- */

/** Buton „pilulă” (rotund complet) – folosit în dashboard și dialoguri */
@Composable
fun PillButton(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    primary: Boolean = true, icon: ImageVector? = null, loading: Boolean = false,
    textColor: Color? = null, bg: Color? = null, vertical: Dp = 11.dp,
) {
    val fg = textColor ?: if (primary) P.onPrimary else P.text
    // textul stă mereu pe un singur rând: dacă nu încape (telefon îngust), se micșorează puțin
    var fontSize by remember(text) { mutableStateOf(13f) }
    Row(
        modifier.clip(CircleShape).background(bg ?: if (primary) P.primary else P.surfaceAlt)
            .clickable(enabled = !loading, onClick = onClick).padding(horizontal = 12.dp, vertical = vertical),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        if (loading) CircularProgressIndicator(Modifier.size(18.dp), color = fg, strokeWidth = 2.dp)
        else {
            icon?.let { Icon(it, null, tint = fg, modifier = Modifier.size(17.dp)); Spacer(Modifier.width(5.dp)) }
            Text(
                text, color = fg, fontSize = fontSize.sp, fontWeight = if (primary) FontWeight.Bold else FontWeight.SemiBold,
                maxLines = 1, softWrap = false,
                onTextLayout = { if (it.hasVisualOverflow && fontSize > 10f) fontSize -= 0.5f },
            )
        }
    }
}

enum class BtnVariant { Primary, Secondary, Outline, Ghost, Danger }

/** Butonul din ecranele de formular (radius 14), ca Button.tsx */
@Composable
fun AppButton(
    title: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    variant: BtnVariant = BtnVariant.Primary, large: Boolean = false,
    icon: ImageVector? = null, loading: Boolean = false,
) {
    val (bg, fg, border) = when (variant) {
        BtnVariant.Primary -> Triple(P.primary, P.onPrimary, P.primary)
        BtnVariant.Secondary -> Triple(P.surfaceAlt, P.text, P.surfaceAlt)
        BtnVariant.Outline -> Triple(Color.Transparent, P.primary, P.border)
        BtnVariant.Ghost -> Triple(Color.Transparent, P.textSecondary, Color.Transparent)
        BtnVariant.Danger -> Triple(P.error.copy(alpha = 0.08f), P.error, P.error.copy(alpha = 0.25f))
    }
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier.fillMaxWidth().padding(vertical = 6.dp).clip(shape).background(bg).border(1.dp, border, shape)
            .clickable(enabled = !loading, onClick = onClick).padding(vertical = if (large) 18.dp else 14.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        if (loading) CircularProgressIndicator(Modifier.size(20.dp), color = fg, strokeWidth = 2.dp)
        else {
            icon?.let { Icon(it, null, tint = fg, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)) }
            Text(title, color = fg, fontSize = if (large) 17.sp else 15.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/* ---------------- Câmpuri text ---------------- */

/** Input cu etichetă MAJUSCULE, fundal gri, chenar teal la focus (ca Input.tsx) */
@Composable
fun Input(
    value: String, onChange: (String) -> Unit, label: String? = null, modifier: Modifier = Modifier,
    placeholder: String? = null, icon: ImageVector? = null,
    password: Boolean = false, number: Boolean = false, email: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Column(modifier.padding(bottom = 14.dp)) {
        label?.let {
            Text(it.uppercase(), color = P.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.4.sp, modifier = Modifier.padding(bottom = 6.dp))
        }
        BasicTextField(
            value, onChange, singleLine = true, interactionSource = interaction,
            textStyle = TextStyle(color = P.text, fontSize = 16.sp), cursorBrush = SolidColor(P.primary),
            visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = when {
                password -> KeyboardType.Password; number -> KeyboardType.Decimal; email -> KeyboardType.Email; else -> KeyboardType.Text
            }),
            decorationBox = { inner ->
                val shape = RoundedCornerShape(14.dp)
                Row(
                    Modifier.fillMaxWidth().clip(shape).background(P.surfaceAlt)
                        .border(1.5.dp, if (focused) P.primary else Color.Transparent, shape)
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    icon?.let { Icon(it, null, tint = if (focused) P.primary else P.textSecondary, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(10.dp)) }
                    Box(Modifier.weight(1f)) {
                        if (value.isEmpty() && placeholder != null) Text(placeholder, color = P.textSecondary.copy(alpha = 0.67f), fontSize = 16.sp)
                        inner()
                    }
                }
            },
        )
    }
}

/** Input mic din ecranul Cont și din dialoguri (radius 12, etichetă mică deasupra) */
@Composable
fun SmallInput(
    value: String, onChange: (String) -> Unit, label: String? = null, modifier: Modifier = Modifier,
    placeholder: String? = null, password: Boolean = false, number: Boolean = false, email: Boolean = false,
) = Column(modifier) {
    label?.let { Text(it, color = P.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 4.dp)) }
    BasicTextField(
        value, onChange, singleLine = true,
        textStyle = TextStyle(color = P.text, fontSize = 14.sp), cursorBrush = SolidColor(P.primary),
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = when {
            password -> KeyboardType.Password; number -> KeyboardType.Decimal; email -> KeyboardType.Email; else -> KeyboardType.Text
        }),
        decorationBox = { inner ->
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(P.surfaceAlt).padding(horizontal = 12.dp, vertical = 11.dp)) {
                if (value.isEmpty() && placeholder != null) Text(placeholder, color = P.textSecondary, fontSize = 14.sp)
                inner()
            }
        },
    )
}

/* ---------------- Chip, badge, puncte ---------------- */

@Composable
fun Chip(label: String, active: Boolean, icon: ImageVector? = null, onClick: () -> Unit) {
    Row(
        Modifier.clip(CircleShape).background(if (active) P.primary else P.surfaceAlt)
            .border(1.dp, if (active) P.primary else P.border, CircleShape)
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let { Icon(it, null, tint = if (active) Color.White else P.textSecondary, modifier = Modifier.size(14.dp)); Spacer(Modifier.width(6.dp)) }
        Text(label, color = if (active) Color.White else P.text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
    }
}

@Composable
fun DrawerBadge(slot: Int, small: Boolean = false) {
    Row(
        Modifier.clip(CircleShape).background(P.primary.copy(alpha = 0.13f)).padding(horizontal = 8.dp, vertical = if (small) 2.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Dot(P.primary, 6.dp); Spacer(Modifier.width(5.dp))
        Text("SERTAR $slot", color = P.primary, fontWeight = FontWeight.ExtraBold, fontSize = if (small) 11.sp else 12.sp)
    }
}

@Composable
fun Dot(color: Color, size: Dp = 7.dp) = Box(Modifier.size(size).background(color, CircleShape))

/** Comutator mic ca în aplicația inițială (40x24) */
@Composable
fun MiniSwitch(on: Boolean, onToggle: () -> Unit) {
    Box(
        Modifier.size(40.dp, 24.dp).clip(CircleShape).background(if (on) P.primary else P.surfaceAlt).clickable(onClick = onToggle).padding(2.dp),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
    ) { Box(Modifier.size(20.dp).background(Color.White, CircleShape)) }
}

/* ---------------- Dialog (modal card radius 24, fundal întunecat) ---------------- */
@Composable
fun AppDialog(
    title: String, subtitle: String? = null, onDismiss: () -> Unit,
    confirmText: String = "Salvează", onConfirm: (() -> Unit)? = null, loading: Boolean = false,
    danger: Boolean = false, cancelText: String? = "Anulează",
    content: @Composable ColumnScope.() -> Unit = {},
) = Dialog(onDismissRequest = onDismiss) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(P.surface).verticalScroll(rememberScrollState()).padding(20.dp)) {
        Text(title, color = P.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        subtitle?.let { Text(it, color = P.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp)) }
        Spacer(Modifier.height(14.dp))
        content()
        if (onConfirm != null) Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (cancelText != null) PillButton(cancelText, onDismiss, Modifier.weight(1f), primary = false)
            PillButton(confirmText, onConfirm, Modifier.weight(1f), loading = loading, bg = if (danger) P.error else null, textColor = if (danger) Color.White else null)
        }
    }
}

/* ---------------- Utilitare ---------------- */

val DAY_LABELS = listOf("L", "Ma", "Mi", "J", "V", "S", "D")

fun formatDays(days: List<Int>, repeat: Boolean = true): String {
    if (!repeat) return "O singură dată"
    val s = days.distinct().sorted()
    return when {
        s.isEmpty() || s.size == 7 -> "Zilnic"
        s == listOf(1, 2, 3, 4, 5) -> "L – V"
        s == listOf(6, 7) -> "Weekend"
        else -> s.joinToString(", ") { DAY_LABELS[it - 1] }
    }
}

/** Selector de zile – cercuri (ecranul Alarmă nouă) */
@Composable
fun DaysPicker(selected: List<Int>, square: Boolean = false, onToggle: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (square) Arrangement.spacedBy(6.dp) else Arrangement.SpaceBetween) {
        DAY_LABELS.forEachIndexed { i, l ->
            val id = i + 1
            val on = id in selected
            val shape: Shape = if (square) RoundedCornerShape(12.dp) else CircleShape
            Box(
                (if (square) Modifier.weight(1f).height(36.dp) else Modifier.size(40.dp))
                    .clip(shape).background(if (on) P.primary else P.surfaceAlt).clickable { onToggle(id) },
                contentAlignment = Alignment.Center,
            ) {
                Text(l, color = if (on) P.onPrimary else if (square) P.textSecondary else P.text,
                    fontWeight = if (square) FontWeight.Bold else FontWeight.ExtraBold, fontSize = if (square) 12.sp else 13.sp, textAlign = TextAlign.Center)
            }
        }
    }
}
