// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.

package ro.aitdigital.medtrack.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Selector de oră prietenos: derulezi orele și minutele în sus/jos (ca la ceasul deșteptător),
 * sau atingi cifra din mijloc și o scrii de la tastatură.
 */
@Composable
fun TimeWheelPicker(hour: Int, minute: Int, onChange: (Int, Int) -> Unit, big: Boolean = true) {
    val itemH = if (big) 56.dp else 48.dp
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        // banda care evidențiază valoarea selectată
        Box(Modifier.fillMaxWidth(0.8f).height(itemH).clip(RoundedCornerShape(18.dp)).background(P.surfaceAlt))
        Row(verticalAlignment = Alignment.CenterVertically) {
            NumberWheel(hour, 24, itemH, big) { onChange(it, minute) }
            Text(":", color = P.text, fontSize = if (big) 40.sp else 32.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 10.dp))
            NumberWheel(minute, 60, itemH, big) { onChange(hour, it) }
        }
    }
    Text(
        "Glisează cifrele în sus/jos sau atinge-le ca să scrii ora",
        Modifier.fillMaxWidth().padding(top = 8.dp), color = P.textSecondary, fontSize = 11.sp, textAlign = TextAlign.Center,
    )
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun NumberWheel(value: Int, count: Int, itemH: Dp, big: Boolean, onChange: (Int) -> Unit) {
    val base = count * 500 // listă „infinită”: după 59 urmează 00
    val state = rememberLazyListState(initialFirstVisibleItemIndex = base + value - 1)
    val fling = rememberSnapFlingBehavior(state, SnapPosition.Start)
    val haptic = LocalHapticFeedback.current
    var editing by remember { mutableStateOf(false) }
    val currentValue by rememberUpdatedState(value)
    val currentOnChange by rememberUpdatedState(onChange)
    val center by remember { derivedStateOf { (state.firstVisibleItemIndex + 1) % count } }

    // derularea schimbă valoarea
    LaunchedEffect(state) {
        snapshotFlow { state.firstVisibleItemIndex }.distinctUntilChanged().collect {
            val v = (it + 1) % count
            if (v != currentValue) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); currentOnChange(v) }
        }
    }
    // valoare schimbată din afară (presetări / tastatură) -> derulăm roata
    LaunchedEffect(value) {
        if (center != value && !state.isScrollInProgress) {
            val cur = state.firstVisibleItemIndex + 1
            val diff = ((value - cur % count) + count) % count
            val target = if (diff <= count / 2) cur + diff else cur + diff - count
            state.scrollToItem(target - 1) // instant, ca să nu treacă prin valori intermediare
        }
    }

    Box(Modifier.width(if (big) 96.dp else 84.dp).height(itemH * 3), contentAlignment = Alignment.Center) {
        LazyColumn(Modifier.fillMaxSize(), state = state, flingBehavior = fling, horizontalAlignment = Alignment.CenterHorizontally) {
            items(count * 1000) { i ->
                val v = i % count
                val selected = i == state.firstVisibleItemIndex + 1
                Box(
                    Modifier.height(itemH).fillMaxWidth().clickable(enabled = selected) { editing = true },
                    contentAlignment = Alignment.Center,
                ) {
                    if (!(selected && editing)) Text(
                        "%02d".format(v),
                        color = if (selected) P.text else P.textSecondary.copy(alpha = 0.55f),
                        fontSize = if (selected) (if (big) 40.sp else 32.sp) else (if (big) 24.sp else 20.sp),
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    )
                }
            }
        }
        if (editing) TypeField(itemH, big, onDone = { typed ->
            editing = false
            typed?.let { if (it in 0 until count) onChange(it) }
        })
    }
}

/** Câmp peste cifra din mijloc: scrii 2 cifre și se aplică singur */
@Composable
private fun TypeField(itemH: Dp, big: Boolean, onDone: (Int?) -> Unit) {
    val focus = remember { FocusRequester() }
    var text by remember { mutableStateOf(TextFieldValue("", TextRange(0))) }
    var hadFocus by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    BasicTextField(
        text,
        { v ->
            val digits = v.text.filter(Char::isDigit).take(2)
            text = TextFieldValue(digits, TextRange(digits.length))
            if (digits.length == 2) onDone(digits.toInt())
        },
        Modifier.width(80.dp).height(itemH).focusRequester(focus).onFocusChanged {
            if (it.isFocused) hadFocus = true else if (hadFocus) onDone(text.text.toIntOrNull())
        },
        singleLine = true,
        textStyle = TextStyle(color = P.primary, fontSize = if (big) 40.sp else 32.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center),
        cursorBrush = SolidColor(P.primary),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone(text.text.toIntOrNull()) }),
        decorationBox = { inner ->
            Box(Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp)).background(P.primary.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
                if (text.text.isEmpty()) Text("__", color = P.primary.copy(alpha = 0.5f), fontSize = if (big) 40.sp else 32.sp, fontWeight = FontWeight.Bold)
                inner()
            }
        },
    )
}
