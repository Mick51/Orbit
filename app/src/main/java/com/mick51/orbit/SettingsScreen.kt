@file:OptIn(ExperimentalLayoutApi::class)

package com.mick51.orbit

import androidx.compose.runtime.mutableIntStateOf
import androidx.core.net.toUri
import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.net.NetworkInterface
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.random.Random
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.delay

// ---------------- Settings screen (long-press the eyes to open) ----------------
//
// Layout: a side list of every section on the left (all visible at once, no hunting), and the
// chosen section on the right, under its title and a big Back button.

// Settings colors: deep near-black, soft holographic cyan, quiet gray text
val Accent = Color(0xFF5CE1FF)
val AccentSoft = Color(0xFFB794FF)  // the violet half of the holographic sheen
val Muted = Color(0xFF8A93A3)
val Ink = Color(0xFFF2F4F7)
val Backdrop = Color(0xFF08090C)
val Panel = Color(0xFF111319)
val Hairline = Color(0xFF232731)

val SettingsColors = darkColorScheme(
    primary = Accent,
    onPrimary = Color(0xFF00141B),
    primaryContainer = Color(0xFF0E3A47),
    onPrimaryContainer = Ink,
    secondary = Accent,
    onSecondary = Color(0xFF00141B),
    secondaryContainer = Color(0xFF16323B),
    onSecondaryContainer = Ink,
    background = Backdrop,
    onBackground = Ink,
    surface = Panel,
    onSurface = Ink,
    surfaceVariant = Color(0xFF1A1D25),
    onSurfaceVariant = Muted,
    outline = Color(0xFF39404D),
    outlineVariant = Hairline
)

// The sections, with a line under each title saying what's in it
private class Section(val name: String, val about: String)

private val SECTIONS = listOf(
    Section("Orbit", "Son nom, sa voix et sa personnalité, et sa vivacité."),
    Section("Yeux", "L'apparence d'Orbit. Tes changements s'affichent en direct."),
    Section("Musique", "Il suffit de demander. Touche Orbit, lève la main ou couvre ses yeux pour arrêter."),
    Section("Confidentialité", "Ce qu'il voit et ce qu'il retient."),
    Section("Appareil", "Ta clé, le démarrage auto, le cou et l'entretien du téléphone.")
)

@Composable
fun SettingsScreen(
    settings: Settings,
    mic: Microphone,
    gemini: GeminiLive,
    wake: WakeWord,
    life: InnerLife,
    neck: Neck,
    heat: HeatWatch,
    sounds: Sounds,
    weather: Weather,
    desk: DeskLink,
    gestures: Gestures,
    people: People,
    calendar: DayCalendar,
    player: MusicControl,
    onHatch: () -> Unit,
    onTryMove: (IdleMove) -> Unit,
    onFindScreen: () -> Unit,
    onClose: () -> Unit
) {
    // Opens on Orbit, or on Device if there's no key yet (that's where it goes)
    var tab by remember { mutableIntStateOf(if (gemini.hasKey()) 0 else SECTIONS.lastIndex) }
    val config = LocalConfiguration.current
    val isPortrait = config.screenHeightDp > config.screenWidthDp || settings.portrait

    MaterialTheme(colorScheme = SettingsColors) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(Color(0xFF0D0F14), Backdrop)))
        ) {
            if (isPortrait) {
                Column(Modifier.fillMaxSize().padding(16.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                    ) {
                        Column(Modifier.weight(1f).padding(end = 16.dp)) {
                            Text(
                                SECTIONS[tab].name, fontSize = 24.sp, fontWeight = FontWeight.SemiBold,
                                color = Ink, letterSpacing = (-0.3).sp
                            )
                            Text(SECTIONS[tab].about, fontSize = 13.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        BackButton(onClose)
                    }
                    SectionList(tab, isPortrait = true) { tab = it }
                    Spacer(Modifier.height(12.dp))
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        Crossfade(targetState = tab, animationSpec = tween(180), label = "section") { shown ->
                            val name = SECTIONS[shown].name
                            if (name == "Yeux") {
                                Column(Modifier.fillMaxSize()) {
                                    EyePreview(
                                        settings,
                                        Modifier.fillMaxWidth().height(180.dp)
                                            .clip(RoundedCornerShape(20.dp)).background(Color.Black)
                                    )
                                    Spacer(Modifier.height(12.dp))
                                    SettingsPage(Modifier.weight(1f)) { EyesPage(settings) }
                                }
                            } else {
                                SettingsPage(Modifier.fillMaxSize()) {
                                    when (name) {
                                        "Orbit" -> OrbitPage(settings, mic, gemini, wake, life, sounds, weather, gestures, onHatch, onTryMove)
                                        "Musique" -> MusicPage(settings, player)
                                        "Confidentialité" -> PrivacyPage(settings, people, calendar)
                                        else -> DevicePage(settings, gemini, heat, neck, desk, player, onFindScreen)
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                Row(Modifier.fillMaxSize().padding(16.dp)) {
                    SectionList(tab, isPortrait = false) { tab = it }
                    Spacer(Modifier.width(24.dp))
                    Column(Modifier.weight(1f).fillMaxSize()) {
                        // Title of the section, and the way back to the eyes
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).padding(end = 16.dp)) {
                                Text(
                                    SECTIONS[tab].name, fontSize = 28.sp, fontWeight = FontWeight.SemiBold,
                                    color = Ink, letterSpacing = (-0.3).sp
                                )
                                Text(SECTIONS[tab].about, fontSize = 14.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            BackButton(onClose)
                        }
                        Crossfade(targetState = tab, animationSpec = tween(180), label = "section") { shown ->
                            val name = SECTIONS[shown].name
                            if (name == "Yeux") {
                                // Eyes: live preview on the left, options scrolling on the right
                                Row(Modifier.fillMaxSize().padding(top = 12.dp)) {
                                    EyePreview(
                                        settings,
                                        Modifier.weight(0.42f).fillMaxSize().padding(bottom = 8.dp)
                                            .clip(RoundedCornerShape(24.dp)).background(Color.Black)
                                    )
                                    Spacer(Modifier.width(20.dp))
                                    SettingsPage(Modifier.weight(0.58f)) { EyesPage(settings) }
                                }
                            } else {
                                SettingsPage(Modifier.fillMaxSize()) {
                                    when (name) {
                                        "Orbit" -> OrbitPage(settings, mic, gemini, wake, life, sounds, weather, gestures, onHatch, onTryMove)
                                        "Musique" -> MusicPage(settings, player)
                                        "Confidentialité" -> PrivacyPage(settings, people, calendar)
                                        else -> DevicePage(settings, gemini, heat, neck, desk, player, onFindScreen)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// The list of sections down the left side. Every section fits without scrolling on a phone
// held sideways; on a very short screen the list scrolls rather than hiding anything.
@Composable
private fun SectionList(selected: Int, isPortrait: Boolean = false, onSelect: (Int) -> Unit) {
    if (isPortrait) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Panel)
                .border(1.dp, Hairline, RoundedCornerShape(16.dp))
                .horizontalScroll(rememberScrollState())
                .padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.Start),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SECTIONS.forEachIndexed { i, section ->
                val on = i == selected
                val tint = if (on) Accent else Muted
                Row(
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (on) Accent.copy(alpha = 0.12f) else Color.Transparent)
                        .clickable { onSelect(i) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SectionIcon(section.name, tint)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        section.name, fontSize = 14.sp, maxLines = 1,
                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (on) Ink else Muted
                    )
                }
            }
        }
    } else {
        Column(
            Modifier
                .width(212.dp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(24.dp))
                .background(Panel)
                .border(1.dp, Hairline, RoundedCornerShape(24.dp))
                .verticalScroll(rememberScrollState())
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)
        ) {
            SECTIONS.forEachIndexed { i, section ->
                val on = i == selected
                val tint = if (on) Accent else Muted
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (on) Accent.copy(alpha = 0.12f) else Color.Transparent)
                        .clickable { onSelect(i) }
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SectionIcon(section.name, tint)
                    Spacer(Modifier.width(12.dp))
                    Text(
                        section.name, fontSize = 15.sp, maxLines = 1,
                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (on) Ink else Muted
                    )
                }
            }
        }
    }
}

// Back to the eyes: big and easy to hit, with a soft holographic edge
@Composable
private fun BackButton(onClick: () -> Unit) {
    Box(
        Modifier
            .height(56.dp)
            .width(176.dp)
            .clip(CircleShape)
            .background(Brush.horizontalGradient(listOf(Accent.copy(alpha = 0.22f), AccentSoft.copy(alpha = 0.22f))))
            .border(1.dp, Brush.horizontalGradient(listOf(Accent, AccentSoft)), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text("Retour", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = Ink)
    }
}

// Small line icons for the sections, drawn in code (no icon library needed)
@Composable
private fun SectionIcon(name: String, color: Color) {
    Canvas(Modifier.size(20.dp)) {
        val w = size.width
        val h = size.height
        val line = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (name) {
            "Orbit" -> {  // a speech bubble
                drawRoundRect(color, Offset(w * 0.08f, h * 0.14f), Size(w * 0.84f, h * 0.58f), CornerRadius(w * 0.2f), style = line)
                drawPath(Path().apply {
                    moveTo(w * 0.3f, h * 0.72f); lineTo(w * 0.24f, h * 0.92f); lineTo(w * 0.5f, h * 0.72f)
                }, color, style = line)
            }
            "Yeux" -> {  // Orbit's two eyes
                drawCircle(color, w * 0.19f, Offset(w * 0.28f, h * 0.5f), style = line)
                drawCircle(color, w * 0.19f, Offset(w * 0.72f, h * 0.5f), style = line)
            }
            "Sound & life" -> {  // a little sound wave
                listOf(0.35f, 0.7f, 1f, 0.55f).forEachIndexed { i, tall ->
                    val x = w * (0.2f + 0.2f * i)
                    drawLine(color, Offset(x, h * (0.5f - 0.38f * tall)), Offset(x, h * (0.5f + 0.38f * tall)), line.width, StrokeCap.Round)
                }
            }
            "Musique" -> {  // a music note
                drawCircle(color, w * 0.15f, Offset(w * 0.32f, h * 0.74f), style = line)
                drawLine(color, Offset(w * 0.47f, h * 0.74f), Offset(w * 0.47f, h * 0.14f), line.width, StrokeCap.Round)
                drawPath(Path().apply {
                    moveTo(w * 0.47f, h * 0.14f)
                    cubicTo(w * 0.55f, h * 0.22f, w * 0.7f, h * 0.3f, w * 0.8f, h * 0.32f)
                }, color, style = line)
            }
            "Confidentialité" -> {  // a padlock
                drawRoundRect(color, Offset(w * 0.2f, h * 0.44f), Size(w * 0.6f, h * 0.44f), CornerRadius(w * 0.08f), style = line)
                drawArc(color, 180f, 180f, false, Offset(w * 0.32f, h * 0.12f), Size(w * 0.36f, h * 0.5f), style = line)
            }
            "Memory" -> {  // a heart
                drawPath(Path().apply {
                    moveTo(w * 0.5f, h * 0.86f)
                    cubicTo(w * 0.02f, h * 0.55f, w * 0.12f, h * 0.06f, w * 0.5f, h * 0.3f)
                    cubicTo(w * 0.88f, h * 0.06f, w * 0.98f, h * 0.55f, w * 0.5f, h * 0.86f)
                    close()
                }, color, style = line)
            }
            "Appareil" -> {  // a phone on its side, like Orbit's
                drawRoundRect(color, Offset(w * 0.06f, h * 0.24f), Size(w * 0.88f, h * 0.52f), CornerRadius(w * 0.1f), style = line)
                drawCircle(color, w * 0.08f, Offset(w * 0.38f, h * 0.5f), style = line)
                drawCircle(color, w * 0.08f, Offset(w * 0.62f, h * 0.5f), style = line)
            }
            "Moon" -> {  // a crescent moon (spare)
                val moon = Path().apply {
                    op(
                        Path().apply { addOval(Rect(w * 0.12f, h * 0.12f, w * 0.88f, h * 0.88f)) },
                        Path().apply { addOval(Rect(w * 0.36f, h * 0.02f, w * 1.06f, h * 0.72f)) },
                        PathOperation.Difference
                    )
                }
                drawPath(moon, color, style = line)
            }
            "Neck" -> {  // a head on a neck
                drawCircle(color, w * 0.2f, Offset(w * 0.5f, h * 0.3f), style = line)
                drawLine(color, Offset(w * 0.5f, h * 0.5f), Offset(w * 0.5f, h * 0.82f), line.width, StrokeCap.Round)
                drawLine(color, Offset(w * 0.24f, h * 0.86f), Offset(w * 0.76f, h * 0.86f), line.width, StrokeCap.Round)
            }
            "Computer" -> {  // a monitor
                drawRoundRect(color, Offset(w * 0.08f, h * 0.16f), Size(w * 0.84f, h * 0.52f), CornerRadius(w * 0.08f), style = line)
                drawLine(color, Offset(w * 0.5f, h * 0.68f), Offset(w * 0.5f, h * 0.84f), line.width, StrokeCap.Round)
                drawLine(color, Offset(w * 0.32f, h * 0.86f), Offset(w * 0.68f, h * 0.86f), line.width, StrokeCap.Round)
            }
            else -> {  // "i" in a circle
                drawCircle(color, w * 0.42f, Offset(w * 0.5f, h * 0.5f), style = line)
                drawCircle(color, line.width * 0.7f, Offset(w * 0.5f, h * 0.31f))
                drawLine(color, Offset(w * 0.5f, h * 0.46f), Offset(w * 0.5f, h * 0.7f), line.width, StrokeCap.Round)
            }
        }
    }
}

// A scrolling column of settings, kept to a comfortable reading width
@Composable
fun SettingsPage(modifier: Modifier, content: @Composable () -> Unit) {
    Box(modifier.fillMaxSize()) {
        Column(
            Modifier
                .widthIn(max = 760.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(top = 8.dp, bottom = 40.dp, end = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            content()
        }
    }
}

// The start of a setting: its name, and a short explanation in plain words
@Composable
fun SettingTitle(title: String, help: String) {
    Column(Modifier.padding(top = 18.dp)) {
        Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Ink)
        Spacer(Modifier.height(2.dp))
        Text(help, fontSize = 14.sp, color = Muted, lineHeight = 20.sp)
    }
}

// A row of choices that wraps onto the next line instead of running off the screen
@Composable
fun ChoiceRow(content: @Composable () -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) { content() }
}

// A pill you pick: glowing outline and tint when chosen, a quiet outline when not
@Composable
fun Choice(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .height(40.dp)
            .clip(CircleShape)
            .background(if (selected) Accent.copy(alpha = 0.16f) else Color.Transparent)
            .border(1.dp, if (selected) Accent else Color(0xFF39404D), CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label, fontSize = 15.sp, color = if (selected) Accent else Ink,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}

// The voices as a grid of cards: tap one to choose it and hear it say hello
@Composable
fun VoicePicker(settings: Settings, gemini: GeminiLive) {
    val context = LocalContext.current
    val samples = remember { VoiceSamples(context.applicationContext) }
    DisposableEffect(Unit) { onDispose { samples.stop() } }
    // The sample player works in the background; check on it a few times a second
    var loading by remember { mutableStateOf<String?>(null) }
    var playing by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf("") }
    var tick by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        while (true) {
            loading = samples.loading
            playing = samples.playing
            problem = samples.problem
            tick = (System.currentTimeMillis() % 100_000L) / 1000f
            delay(60)
        }
    }
    VOICE_KINDS.forEach { kind ->
        // Grouped: female, male, in between
        Text(kind.uppercase(), fontSize = 12.sp, color = Muted, letterSpacing = 1.2.sp, modifier = Modifier.padding(top = 4.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            VOICES.filter { it.kind == kind }.forEach { voice ->
                val name = voice.name
                val sound = voice.sound
                val chosen = settings.voice == name
                Row(
                    Modifier
                        .width(164.dp)
                        .height(58.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (chosen) Accent.copy(alpha = 0.14f) else Color(0xFF15181F))
                        .border(1.dp, if (chosen) Accent else Hairline, RoundedCornerShape(16.dp))
                        .clickable {
                            settings.voice = name
                            samples.play(gemini.key(), name, settings.companionName)
                        }
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            name, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            fontWeight = FontWeight.SemiBold, color = if (chosen) Accent else Ink
                        )
                        Text(sound, fontSize = 12.sp, color = Muted, maxLines = 1)
                    }
                    // Little bars dance while it plays; a pulsing dot while the sample is fetched
                    when (name) {
                        playing -> Canvas(Modifier.size(18.dp)) {
                            for (i in 0..2) {
                                val tall = 0.35f + 0.65f * abs(sin(tick * 9f + i * 1.3f))
                                val x = size.width * (0.2f + 0.3f * i)
                                drawLine(
                                    Accent, Offset(x, size.height * (1f - tall)), Offset(x, size.height),
                                    2.5.dp.toPx(), StrokeCap.Round
                                )
                            }
                        }
                        loading -> Canvas(Modifier.size(18.dp)) {
                            drawCircle(Accent, size.width * 0.18f, alpha = 0.4f + 0.6f * abs(sin(tick * 5f)))
                        }
                        else -> Canvas(Modifier.size(18.dp)) {  // a small "play" triangle
                            drawPath(Path().apply {
                                moveTo(size.width * 0.3f, size.height * 0.2f)
                                lineTo(size.width * 0.82f, size.height * 0.5f)
                                lineTo(size.width * 0.3f, size.height * 0.8f)
                                close()
                            }, Muted)
                        }
                    }
                }
            }
        }
    }
    when {
        problem.isNotEmpty() -> Text(problem, color = Accent, fontSize = 14.sp)
        loading != null -> Text("Téléchargement de la voix de $loading (la première fois prend quelques secondes)…", color = Muted, fontSize = 14.sp)
    }
}

// Entering and testing the Gemini key (settings, and the welcome setup)
@Composable
fun KeySetup(settings: Settings, gemini: GeminiLive) {
    val links = LocalUriHandler.current
    val context = LocalContext.current
    var showKey by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf("") }
    if (!gemini.hasKey()) {
        Text("Ajoute une clé pour commencer à parler.", color = Accent, fontSize = 16.sp)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = settings.apiKey,
            onValueChange = { settings.apiKey = it.trim() },
            singleLine = true,
            placeholder = { Text("Colle ta clé ici (elle commence par AIza)") },
            visualTransformation =
                if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
            modifier = Modifier.weight(1f)
        )
        TextButton(onClick = { showKey = !showKey }) { Text(if (showKey) "Masquer" else "Afficher") }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onClick = { links.openUri("https://aistudio.google.com/apikey") }) {
            Text("Obtenir une clé gratuite")
        }
        OutlinedButton(onClick = {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val pasted = clipboard.primaryClip?.getItemAt(0)?.text?.toString()?.trim()
            if (!pasted.isNullOrBlank()) {
                settings.apiKey = pasted
                testResult = ""
            }
        }) { Text("Coller") }
        Button(
            onClick = {
                testResult = "Test en cours…"
                testKey(settings.apiKey.ifBlank { BuildConfig.GEMINI_API_KEY }) { testResult = it }
            },
            enabled = gemini.hasKey()
        ) { Text("Tester") }
        Text(testResult, color = if (testResult.startsWith("✓")) Accent else Color.Gray)
    }
    if (settings.apiKey.isBlank() && gemini.hasKey()) {
        Text(
            "Aucune clé saisie, cette version de test utilise donc ta clé de local.properties. " +
                "Les versions publiées ne l'auront pas.",
            color = Muted
        )
    }
}

// Live microphone loudness bar, with a white line at the "counts as talking" level
@Composable
fun LevelMeter(mic: Microphone, threshold: Float) {
    var level by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        while (true) {
            level = mic.level
            delay(50)
        }
    }
    Canvas(Modifier.fillMaxWidth().height(20.dp)) {
        val scale = 0.5f  // the bar's full width = loudness 0.5
        drawRect(Color(0xFF2A2A33))
        drawRect(
            if (level > threshold) Accent else Color.Gray,
            size = Size(size.width * (level / scale).coerceIn(0f, 1f), size.height)
        )
        drawRect(
            Color.White,
            topLeft = Offset(size.width * (threshold / scale) - 2f, 0f),
            size = Size(4f, size.height)
        )
    }
}

// A setting with a title, a short explanation, and an on/off switch on the right
@Composable
fun SwitchSetting(title: String, help: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).padding(end = 16.dp)) { SettingTitle(title, help) }
        Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.padding(top = 18.dp))
    }
}

@Composable
fun EyeSettings(settings: Settings) {
    val context = LocalContext.current
    var shareResult by remember { mutableStateOf("") }
    SettingTitle("Style", "L'apparence des yeux. L'aperçu montre tes changements en direct.")
    ChoiceRow {
        Choice("Holographique", settings.holographic) { settings.holographic = true }
        Choice("Classique", !settings.holographic) { settings.holographic = false }
        TextButton(onClick = { settings.resetEyeLook() }) { Text("Tout réinitialiser") }
    }
    // Share a look with other Orbit owners (or try theirs): it's just a line of text
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onClick = {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Orbit eyes", settings.eyeLookCode()))
            shareResult = "Copié ! Colle-le n'importe où pour partager ton apparence."
        }) { Text("Copier mon apparence") }
        OutlinedButton(onClick = {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val pasted = clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
            shareResult = if (settings.applyEyeLookCode(pasted)) "✓ Nouvelle apparence appliquée" else
                "Ce n'est pas une apparence Orbit (elle commence par ORBIT-EYES:)"
        }) { Text("Coller une apparence") }
    }
    if (shareResult.isNotEmpty()) Text(shareResult, color = Accent, fontSize = 14.sp)

    SettingTitle("Taille des yeux", "")
    Slider(value = settings.eyeSize, onValueChange = { settings.eyeSize = it }, valueRange = 0.6f..1.3f)
    SettingTitle("Épaisseur de l'anneau", "")
    Slider(
        value = settings.ringThickness,
        onValueChange = { settings.ringThickness = it },
        valueRange = 0.4f..2f
    )

    SwitchSetting(
        "Lignes de balayage", "Des lignes très fines comme un vieil écran cathodique. Tu les remarqueras surtout de près.",
        settings.scanLines
    ) { settings.scanLines = it }
    if (settings.scanLines) {
        SettingTitle(
            "Nombre de lignes : ${settings.scanCount.toInt()}",
            "Combien de lignes du haut au bas de l'écran. Moins de lignes signifie qu'elles sont plus grosses."
        )
        Slider(
            value = settings.scanCount,
            onValueChange = { settings.scanCount = it },
            valueRange = 30f..400f
        )
        SettingTitle(
            "Épaisseur des lignes",
            "L'épaisseur des lignes sombres par rapport à la lueur entre elles. " +
                "Sur les grosses lignes, la lueur a des bords arrondis."
        )
        Slider(
            value = settings.scanThickness,
            onValueChange = { settings.scanThickness = it },
            valueRange = 0.1f..0.8f
        )
    }

    if (!settings.holographic) return

    SwitchSetting(
        "Franges de couleur", "Des bords cyan et magenta qui dérivent autour de l'anneau.",
        settings.fringes
    ) { settings.fringes = it }
    if (settings.fringes) {
        SettingTitle("Dispersion des franges", "À quelle distance les couleurs se trouvent de l'anneau blanc.")
        Slider(value = settings.fringeSize, onValueChange = { settings.fringeSize = it }, valueRange = 0.2f..3f)
        SettingTitle("Mouvement des franges", "À quelle vitesse les couleurs dérivent. Tout à gauche les arrête.")
        Slider(value = settings.fringeSpeed, onValueChange = { settings.fringeSpeed = it }, valueRange = 0f..3f)
    }

    SwitchSetting("Traînée", "De légers fantômes colorés laissés derrière quand les yeux bougent.", settings.trail) {
        settings.trail = it
    }
    if (settings.trail) {
        SettingTitle("Longueur de la traînée", "")
        Slider(
            value = settings.trailLength,
            onValueChange = { settings.trailLength = it },
            valueRange = 2f..15f
        )
    }

    SettingTitle("Lueur", "Doux halo autour de l'anneau. Tout à gauche le désactive.")
    Slider(value = settings.glow, onValueChange = { settings.glow = it }, valueRange = 0f..3f)

    SettingTitle("Reflet arc-en-ciel", "Miroitement pastel sur le blanc. Tout à gauche le désactive.")
    Slider(value = settings.sheen, onValueChange = { settings.sheen = it }, valueRange = 0f..1.6f)

    SwitchSetting("Bords lumineux", "De fines lignes brillantes le long des bords de l'anneau.", settings.edges) {
        settings.edges = it
    }
    SwitchSetting("Éclat", "Une petite lumière glissant autour du bord.", settings.glint) {
        settings.glint = it
    }
}

// The eyes on their own (settings preview, welcome setup): they look about like real eyes:
// short glances, now and then a bigger look around or straight at you, landing with a tiny
// overshoot, and blinking every few seconds
@Composable
fun EyePreview(settings: Settings, modifier: Modifier) {
    val screenHeight = with(LocalDensity.current) {
        LocalConfiguration.current.screenHeightDp.dp.toPx()
    }
    var time by remember { mutableFloatStateOf(0f) }
    var lookX by remember { mutableFloatStateOf(0f) }
    var lookY by remember { mutableFloatStateOf(0f) }
    var open by remember { mutableFloatStateOf(1f) }
    val trails = remember { mapOf(-1 to ArrayDeque<EyeShape>(), 1 to ArrayDeque<EyeShape>()) }
    LaunchedEffect(Unit) {
        val start = withFrameNanos { it }
        var last = start
        var targetX = 0f
        var targetY = 0f
        var speedX = 0f
        var speedY = 0f
        var nextLook = 600L
        var nextBlink = 1500L
        var blinkAt = -1000L
        while (true) {
            val now = withFrameNanos { it }
            val ms = (now - start) / 1_000_000L
            val dt = ((now - last) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
            last = now
            time = ms / 1000f
            if (ms >= nextLook) {
                val pick = Random.nextFloat()
                when {
                    pick < 0.3f -> { targetX = 0f; targetY = 0f }  // back to you
                    pick < 0.8f -> {  // a small glance nearby
                        targetX = (targetX + (Random.nextFloat() - 0.5f) * 0.6f).coerceIn(-0.8f, 0.8f)
                        targetY = (targetY + (Random.nextFloat() - 0.5f) * 0.4f).coerceIn(-0.5f, 0.5f)
                    }
                    else -> {  // a bigger look around, often with a blink, like real eyes
                        targetX = (Random.nextFloat() - 0.5f) * 1.8f
                        targetY = (Random.nextFloat() - 0.5f) * 1f
                        if (Random.nextBoolean()) blinkAt = ms
                    }
                }
                nextLook = ms + Random.nextLong(700, 2800)
            }
            // Springy follow: about 2.6 bounces a second, damped to a small overshoot
            speedX += (267f * (targetX - lookX) - 20f * speedX) * dt
            speedY += (267f * (targetY - lookY) - 20f * speedY) * dt
            lookX += speedX * dt
            lookY += speedY * dt
            if (ms >= nextBlink) {
                blinkAt = ms
                nextBlink = ms + Random.nextLong(2000, 6000)
            }
            val sinceBlink = ms - blinkAt
            open = when {
                sinceBlink < 90 -> 1f - sinceBlink / 90f
                sinceBlink < 230 -> (sinceBlink - 90) / 140f
                else -> 1f
            }.coerceIn(0.05f, 1f)
        }
    }
    Canvas(modifier.background(Color.Black)) {
        val unit = size.minDimension
        val eyeSize = unit * 0.32f * settings.eyeSize
        val ringWidth = unit * 0.32f * 0.15f * settings.ringThickness
        val turn = abs(lookX)
        for (side in listOf(-1, 1)) {
            // The far eye a little smaller; both narrower to the side, shorter up or down
            val sideScale = 1f - 0.12f * lookX * side
            val eye = EyeShape(
                x = size.width / 2f + lookX * size.width * 0.16f + side * eyeSize * (0.85f - 0.2f * turn),
                y = size.height / 2f + lookY * size.height * 0.16f,
                width = eyeSize * sideScale * (1f - 0.25f * turn),
                height = eyeSize * sideScale * (1f - 0.3f * abs(lookY)) * open
            )
            val trail = trails.getValue(side)
            drawEye(eye, trail, ringWidth, 1f, time, side, settings)
            trail.addLast(eye)
            while (trail.size > settings.trailLength.toInt()) trail.removeFirst()
        }
        // Same line spacing as the real eyes, which fill the whole screen height
        if (settings.scanLines) drawScanLines(screenHeight / settings.scanCount, settings.scanThickness)
    }
}

// Appliance mode: start by itself, stay on screen, come back after a problem.
// Also shown in the welcome setup.
@Composable
fun ApplianceSettings(settings: Settings) {
    val context = LocalContext.current
    val activity = context as? Activity
    // Android's "Display over other apps" permission, checked again when you come back from
    // Android's settings page
    var canOpenItself by remember { mutableStateOf(android.provider.Settings.canDrawOverlays(context)) }
    LaunchedEffect(Unit) {
        while (true) {
            canOpenItself = android.provider.Settings.canDrawOverlays(context)
            delay(1000)
        }
    }
    fun askToOpenItself() {
        context.startActivity(
            Intent(
                android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                "package:${context.packageName}".toUri()
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    SwitchSetting(
        "Démarrer au démarrage du téléphone",
        "Orbit s'ouvre tout seul après le redémarrage du téléphone. Android ne l'autorise qu'avec " +
            "\"Superposition aux autres applications\", donc il le demande ; ça ne sert à rien d'autre.",
        settings.autoStart
    ) { on ->
        settings.autoStart = on
        if (on && !canOpenItself) askToOpenItself()
    }
    if (settings.autoStart && !canOpenItself) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Autorise la \"Superposition aux autres applications\" pour Orbit, sinon il ne peut pas s'ouvrir tout seul.",
                color = Accent, fontSize = 14.sp, modifier = Modifier.weight(1f)
            )
            OutlinedButton(onClick = { askToOpenItself() }) { Text("Autoriser") }
        }
    }

    SwitchSetting(
        "Verrouiller sur Orbit",
        "Garde Orbit à l'écran, pour que les boutons Accueil et Retour ne le quittent pas par accident (\"Épingler l'application\" d'Android). " +
            "Pour quitter, maintiens Retour et Récent ensemble, ou suis l'astuce d'Android. " +
            "Samsung : active d'abord Paramètres → Sécurité et confidentialité → Autres paramètres de sécurité → Épingler l'application.",
        settings.pinned
    ) { on ->
        settings.pinned = on
        try {
            if (on) activity?.startLockTask() else activity?.stopLockTask()
        } catch (e: Exception) {
            Log.w("Orbit", "Pinning failed", e)
        }
    }

    SwitchSetting(
        "Revenir après un problème",
        "Si Orbit plante, il se rouvre tout seul (à moins qu'il ne plante à nouveau dans la minute).",
        settings.comeBack
    ) { settings.comeBack = it }
}

@Composable
fun NeckSettings(settings: Settings, neck: Neck, gemini: GeminiLive, onFindScreen: () -> Unit) {
    // Live view of what the neck is doing, refreshed 10 times a second
    var status by remember { mutableStateOf(neck.link.status) }
    var pan by remember { mutableFloatStateOf(neck.pan) }
    var tilt by remember { mutableFloatStateOf(neck.tilt) }
    LaunchedEffect(Unit) {
        while (true) {
            status = neck.link.status
            pan = neck.pan
            tilt = neck.tilt
            delay(100)
        }
    }
    // Leaving this tab always lets go of "hold straight ahead" (and ends the voice test)
    DisposableEffect(Unit) {
        onDispose {
            neck.holdStill = false
            neck.voice.stop()
        }
    }
    var holding by remember { mutableStateOf(false) }

    val askBluetooth = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results.values.all { it }) {
            neck.link.start()
        } else {
            settings.neckOn = false
            status = "L'autorisation Bluetooth n'a pas été accordée, le cou ne peut donc pas se connecter"
        }
    }

    SwitchSetting(
        "Cou",
        "Orbit peut reposer sur un cou pan/tilt (deux servos et une carte ESP32) qui tourne sa tête vers toi " +
            "et exprime ses humeurs. Active ceci une fois le cou allumé ; le téléphone le trouve via Bluetooth tout seul, " +
            "pas besoin d'appairage. Même avec ceci désactivé, les mouvements sont calculés et affichés ci-dessous.",
        settings.neckOn
    ) { on ->
        settings.neckOn = on
        if (!on) {
            neck.link.stop()
        } else if (neck.link.hasPermission()) {
            neck.link.start()
        } else {
            askBluetooth.launch(NeckLink.permissions().toTypedArray())
        }
    }
    Text(status, color = Accent, fontSize = 16.sp)
    if (settings.neckOn) {
        OutlinedButton(onClick = { neck.link.forget() }) { Text("Rechercher le cou à nouveau") }
        NeckUpdate(neck.link)
    }
    VoiceDirectionTest(neck.voice, settings)

    SettingTitle(
        "Ce que fait la tête",
        "Le point est là où elle pointe ; la croix est droit devant. Essaie les mouvements ci-dessous."
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.width(240.dp).height(120.dp).background(Color.Black)) {
            // The box is the whole allowed range; the cross is straight ahead
            val range = settings.panRange
            val middleY = size.height * settings.tiltUp / (settings.tiltUp + settings.tiltDown)
            drawLine(Color.DarkGray, Offset(size.width / 2f, 0f), Offset(size.width / 2f, size.height))
            drawLine(Color.DarkGray, Offset(0f, middleY), Offset(size.width, middleY))
            drawRect(Color.Gray, style = Stroke(2f))
            val x = size.width / 2f + pan / range * size.width / 2f
            val y = middleY + if (tilt >= 0f) {
                tilt / settings.tiltDown * (size.height - middleY)
            } else {
                tilt / settings.tiltUp * middleY
            }
            drawCircle(Accent, radius = 10f, center = Offset(x, y))
        }
        Spacer(Modifier.width(24.dp))
        Column {
            Text("Rotation : ${pan.roundToInt()}°", color = Color.White, fontSize = 18.sp)
            Text(
                "Inclinaison : ${(-tilt).roundToInt()}° ${if (tilt > 0.5f) "(bas)" else if (tilt < -0.5f) "(haut)" else ""}",
                color = Color.White,
                fontSize = 18.sp
            )
        }
    }
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        for ((label, move) in listOf(
            "Hochement" to "nod", "Secouer la tête" to "shake_head", "Joyeux" to "happy",
            "Triste" to "sad", "Curieux" to "curious", "Regarder ailleurs" to "look_away"
        )) {
            OutlinedButton(onClick = { gemini.showExpression(move) }) { Text(label) }
        }
    }
    SettingTitle(
        "À quel point il te regarde",
        "Comme un chien : quand tu es près, il garde ton visage centré, avec de petits mouvements fluides ; à l'autre bout " +
            "de la pièce, il te garde à l'œil de façon plus relâchée. De près recentre au moindre mouvement."
    )
    ChoiceRow {
        Choice("De près", settings.watchZone < 0.08f) { settings.watchZone = 0.06f }
        Choice("Naturel", settings.watchZone in 0.08f..0.14f) { settings.watchZone = 0.10f }
        Choice("De loin", settings.watchZone > 0.14f) { settings.watchZone = 0.18f }
    }
    SettingTitle(
        "Vitesse de rotation : ${"%.1f".format(settings.neckFollow)}",
        "À quelle vitesse la tête tourne quand elle le fait."
    )
    Slider(value = settings.neckFollow, onValueChange = { settings.neckFollow = it }, valueRange = 0.3f..2f)

    SettingTitle("Plage de rotation : ±${settings.panRange.roundToInt()}°", "Jusqu'où elle tourne de chaque côté.")
    Slider(value = settings.panRange, onValueChange = { settings.panRange = it }, valueRange = 15f..90f)
    SettingTitle("Regard haut : ${settings.tiltUp.roundToInt()}°", "Jusqu'où elle s'incline vers l'arrière.")
    Slider(value = settings.tiltUp, onValueChange = { settings.tiltUp = it }, valueRange = 5f..40f)
    SettingTitle("Regard bas : ${settings.tiltDown.roundToInt()}°", "Jusqu'où elle s'incline vers l'avant.")
    Slider(value = settings.tiltDown, onValueChange = { settings.tiltDown = it }, valueRange = 5f..45f)

    SettingTitle(
        "Configuration",
        "1) Touche Maintenir droit devant. 2) Bouge les deux curseurs ci-dessous jusqu'à ce que le téléphone soit " +
            "droit et à niveau. 3) Retouche Maintenir pour relâcher. Si la tête se détourne de toi au lieu de " +
            "te faire face, active Inverser la rotation (ou Inverser l'inclinaison)."
    )
    Choice(if (holding) "Maintien droit devant · touche pour relâcher" else "Maintenir droit devant", holding) {
        holding = !holding
        neck.holdStill = holding
    }
    SettingTitle("Droit devant, servo rotation : ${settings.panCenter.roundToInt()}°", "")
    Slider(value = settings.panCenter, onValueChange = { settings.panCenter = it }, valueRange = 90f..180f)
    SettingTitle("Droit devant, servo inclinaison : ${settings.tiltCenter.roundToInt()}°", "")
    Slider(value = settings.tiltCenter, onValueChange = { settings.tiltCenter = it }, valueRange = 45f..135f)
    SwitchSetting("Inverser la rotation", "Active si la tête se détourne de toi.", settings.flipPan) {
        settings.flipPan = it
    }
    SwitchSetting("Inverser l'inclinaison", "Active si la tête s'incline dans le mauvais sens.", settings.flipTilt) {
        settings.flipTilt = it
    }

    ScreenSpotSettings(settings, neck, gemini, onFindScreen)
}

// "Your screen": show Orbit where your computer screen is, so it can turn and look at it
@Composable
fun ScreenSpotSettings(settings: Settings, neck: Neck, gemini: GeminiLive, onFindScreen: () -> Unit) {
    var aiming by remember { mutableStateOf(false) }
    var aim by remember { mutableStateOf(settings.screenPan to settings.screenTilt) }
    var view by remember { mutableStateOf<ImageBitmap?>(null) }
    DisposableEffect(Unit) { onDispose { neck.manualAim = null } }

    SettingTitle(
        "Ton écran",
        "Pour qu'Orbit puisse se tourner et regarder ton écran quand tu demandes \"qu'est-ce que tu penses de ça ?\" " +
            "(avec sa propre caméra ; rien à installer sur l'ordinateur). Touche Trouver mon écran, ou dis " +
            "\"Orby, trouve mon écran\" : il regarde autour de lui tout seul (environ une minute), se tourne vers " +
            "l'écran, puis te demande d'ajuster à la voix (\"un peu à gauche\", \"en haut\", \"parfait\"). " +
            "Il regarde avec la caméra arrière (Appareil → Regarder l'écran de mon ordinateur), pour te faire face avec l'écran " +
            "derrière ou à côté de lui. Si ton écran est haut, laisse-le s'incliner plus en avant (Regard bas, " +
            "ci-dessus) : incliner son visage vers le bas pointe la caméra arrière vers le haut."
    )
    Button(onClick = onFindScreen, enabled = settings.neckOn) { Text("Trouver mon écran") }
    Text(
        if (settings.screenSpotSet) "Enregistré : rotation ${settings.screenPan.toInt()}°, inclinaison ${(-settings.screenTilt).toInt()}°"
        else "Pas encore défini",
        color = Accent
    )
    if (!aiming) {
        OutlinedButton(onClick = {
            aiming = true
            aim = settings.screenPan to settings.screenTilt
            neck.manualAim = aim
        }) { Text("Ou viser manuellement") }
        return
    }
    fun nudge(dPan: Float, dTilt: Float) {
        aim = (aim.first + dPan).coerceIn(-settings.panRange, settings.panRange) to
            (aim.second + dTilt).coerceIn(-settings.tiltUp, settings.tiltDown)
        neck.manualAim = aim
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onClick = { nudge(-5f, 0f) }) { Text("◀") }
        OutlinedButton(onClick = { nudge(0f, -4f) }) { Text("▲") }
        OutlinedButton(onClick = { nudge(0f, 4f) }) { Text("▼") }
        OutlinedButton(onClick = { nudge(5f, 0f) }) { Text("▶") }
        Text("rotation ${aim.first.toInt()}°, inclinaison ${(-aim.second).toInt()}°", color = Color.White)
    }
    Text(
        "Écran plus loin que ne vont les flèches ? Augmente la Plage de rotation ci-dessus. Si ◀ tourne dans le " +
            "mauvais sens, ce n'est pas grave : suis simplement ce que fait la tête.",
        color = Muted, fontSize = 14.sp
    )
    ChoiceRow {
        OutlinedButton(onClick = {
            gemini.onLook?.invoke(true) { photo ->
                view = photo?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }?.asImageBitmap()
            }
        }) { Text("Vérifier la vue") }
        Button(onClick = {
            settings.screenPan = aim.first
            settings.screenTilt = aim.second
            settings.screenSpotSet = true
            neck.manualAim = null
            aiming = false
        }) { Text("Enregistrer") }
        TextButton(onClick = {
            neck.manualAim = null
            aiming = false
        }) { Text("Annuler") }
    }
    view?.let {
        Image(
            it, contentDescription = "Ce que la caméra d'Orbit voit",
            modifier = Modifier.width(320.dp).height(180.dp)
        )
    }
}

@Suppress("DEPRECATION")
private fun phoneWifiIp(context: Context): String {
    try {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm != null) {
            val net = cm.activeNetwork
            if (net != null) {
                val caps = cm.getNetworkCapabilities(net)
                if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                    val lp = cm.getLinkProperties(net)
                    val ip = lp?.linkAddresses?.asSequence()
                        ?.map { it.address }
                        ?.filterIsInstance<Inet4Address>()
                        ?.firstOrNull { !it.isLoopbackAddress }
                        ?.hostAddress
                    if (!ip.isNullOrBlank()) return ip
                }
            }
            for (n in cm.allNetworks) {
                val caps = cm.getNetworkCapabilities(n) ?: continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                    val lp = cm.getLinkProperties(n)
                    val ip = lp?.linkAddresses?.asSequence()
                        ?.map { it.address }
                        ?.filterIsInstance<Inet4Address>()
                        ?.firstOrNull { !it.isLoopbackAddress }
                        ?.hostAddress
                    if (!ip.isNullOrBlank()) return ip
                }
            }
        }
    } catch (_: Exception) {}

    try {
        val interfaces = NetworkInterface.getNetworkInterfaces()
        if (interfaces != null) {
            while (interfaces.hasMoreElements()) {
                val intf = interfaces.nextElement()
                if (intf.name.lowercase().startsWith("wlan")) {
                    val addrs = intf.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            val host = addr.hostAddress
                            if (!host.isNullOrBlank()) return host
                        }
                    }
                }
            }
        }
    } catch (_: Exception) {}

    return "non détectée"
}

@Composable
fun ComputerSettings(settings: Settings, desk: DeskLink) {
    val context = LocalContext.current
    val permissionsToRequest = remember {
        val list = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 36) {
            list.add("android.permission.ACCESS_LOCAL_NETWORK")
        }
        if (Build.VERSION.SDK_INT >= 33) {
            list.add("android.permission.NEARBY_WIFI_DEVICES")
        }
        list
    }

    fun checkNetworkPermissions(): Boolean {
        return permissionsToRequest.all { perm ->
            ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        }
    }

    var hasNetworkPerms by remember { mutableStateOf(checkNetworkPermissions()) }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        hasNetworkPerms = checkNetworkPermissions()
    }

    fun requestNetworkPermissionsIfNeeded(): Boolean {
        val missing = permissionsToRequest.filter { perm ->
            ContextCompat.checkSelfPermission(context, perm) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            permLauncher.launch(missing.toTypedArray())
            return false
        }
        hasNetworkPerms = true
        return true
    }

    val name = settings.companionName.ifBlank { "Orbit" }
    var searching by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    var testResult by remember { mutableStateOf("") }
    // The code is only needed while pairing, so it isn't saved. (Versions before pairing saved
    // it: it's filled in here, so after updating, tapping Pair is enough.)
    var code by remember { mutableStateOf(settings.deskCode) }
    // How the agent-news connection is doing (checked once a second while this page is open)
    var agentState by remember { mutableStateOf(desk.agentState) }
    LaunchedEffect(Unit) {
        while (true) {
            agentState = desk.agentState
            delay(1000)
        }
    }

    SwitchSetting(
        "Regarder l'écran de mon ordinateur (quand je le demande)",
        "Demande \"qu'est-ce que tu penses de ça ?\" ou \"peux-tu m'aider avec cette erreur ?\" et $name se tourne " +
            "vers ton écran, prend une photo et en parle. Rien à installer sur l'ordinateur. " +
            "Il ne regarde jamais de lui-même. Nécessite le cou : montre-lui où est ton écran dans " +
            "Appareil → Cou (Ton écran).",
        settings.screenLookOn
    ) { settings.screenLookOn = it }
    if (settings.screenLookOn) {
        SwitchSetting(
            "Utiliser la caméra arrière pour l'écran",
            "$name te fait face, donc ton écran est généralement derrière ou à côté de lui : la caméra à l'arrière " +
                "du téléphone regarde l'écran, et celle de devant reste sur toi. Désactive si ton " +
                "écran est devant $name. (Changer cela implique de trouver l'écran à nouveau.)",
            settings.screenBackCamera
        ) {
            settings.screenBackCamera = it
            settings.screenSpotSet = false
        }
        Text(
            when {
                !settings.neckOn -> "En attente du cou (Appareil → Cou)."
                !settings.screenSpotSet -> "Ensuite : dis \"Orby, trouve mon écran\" (ou Appareil → Cou → Trouver mon écran)."
                else -> "✓ Prêt : il sait où se trouve ton écran."
            },
            color = Accent
        )
    }

    SwitchSetting(
        "Orbit Desk sur mon ordinateur",
        "Un petit programme gratuit pour ton ordinateur (le dossier desk sur la page GitHub d'Orbit). Il donne " +
            "à $name une vraie capture d'écran au lieu d'une photo de ton écran, et permet aux agents de codage et " +
            "aux scripts sur l'ordinateur d'attirer ton attention via $name. Nécessite le même réseau local.",
        settings.deskOn
    ) { enabled ->
        settings.deskOn = enabled
        if (enabled) {
            requestNetworkPermissionsIfNeeded()
        }
    }

    if (settings.deskOn) {
        if (permissionsToRequest.isNotEmpty() && !hasNetworkPerms) {
            Button(onClick = { requestNetworkPermissionsIfNeeded() }) {
                Text("Autoriser le réseau local")
            }
        }
        SettingTitle(
            "Configuration",
            "1) Sur l'ordinateur, lance Orbit Desk (le dossier desk sur la page GitHub d'Orbit le contient " +
                "avec les étapes). 2) Touche Trouver mon ordinateur. 3) Tape le code d'appairage qu'il affiche et touche " +
                "Appairer (une seule fois : après cela, la connexion est chiffrée). 4) Tester."
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = {
                if (!requestNetworkPermissionsIfNeeded()) return@Button
                searching = true
                found = null
                desk.find {
                    found = it
                    searching = false
                }
            }, enabled = !searching) { Text(if (searching) "Recherche…" else "Trouver mon ordinateur") }
            if (settings.deskSecret.isNotBlank() && settings.deskName.isNotBlank()) {
                Text("Appairé : ${settings.deskName}", color = Color.White)
            }
        }
        found?.let { list ->
            if (list.isEmpty()) {
                Text(
                    "Aucun trouvé. Orbit Desk est-il lancé, et le téléphone est-il sur le même Wi-Fi ? " +
                        "Tu peux aussi taper l'adresse qu'il affiche.",
                    color = Muted
                )
                Text(
                    "Adresse utilisée : ${settings.deskAddress.ifBlank { "aucune" }} · IP Wi-Fi téléphone : ${phoneWifiIp(LocalContext.current)}",
                    color = Muted,
                    fontSize = 12.sp
                )
            }
            list.forEach { (computer, address) ->
                OutlinedButton(onClick = {
                    settings.deskAddress = address
                    settings.deskName = computer
                    found = null
                }) { Text("$computer  ($address)") }
            }
        }
        OutlinedTextField(
            value = settings.deskAddress,
            onValueChange = { settings.deskAddress = it.trim() },
            singleLine = true,
            label = { Text("Adresse de l'ordinateur") },
            placeholder = { Text("ex. 192.168.1.23:$DESK_PORT") },
            modifier = Modifier.fillMaxWidth()
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = code,
                onValueChange = { code = it.filter { c -> c.isDigit() }.take(6) },
                singleLine = true,
                label = { Text("Code d'appairage") },
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = {
                if (!requestNetworkPermissionsIfNeeded()) return@Button
                testResult = "Appairage…"
                desk.pair(code) {
                    testResult = it
                    if (it.startsWith("✓")) code = ""
                }
            }, enabled = settings.deskAddress.isNotBlank() && code.length == 6) { Text("Appairer") }
            if (settings.deskSecret.isNotBlank()) {
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = {
                    if (!requestNetworkPermissionsIfNeeded()) return@OutlinedButton
                    testResult = "Test en cours…"
                    desk.test { testResult = it }
                }, enabled = settings.deskAddress.isNotBlank()) { Text("Tester") }
            }
        }
        if (testResult.isNotEmpty()) Text(testResult, color = Accent)
        if (testResult.startsWith("✗")) {
            Text(
                "Cible : ${settings.deskAddress.ifBlank { "aucune" }} · IP Wi-Fi téléphone : ${phoneWifiIp(LocalContext.current)}",
                color = Muted,
                fontSize = 12.sp
            )
        }

        if (settings.screenLookOn) {
            SwitchSetting(
                "L'utiliser pour les images de l'écran",
                "Une vraie capture d'écran : texte net, sous n'importe quel angle. Désactivé : $name utilise plutôt sa caméra.",
                settings.deskScreen
            ) { settings.deskScreen = it }
        }

        SwitchSetting(
            "Laisser les agents de codage attirer mon attention",
            "Quand un agent de codage (Antigravity, Cursor, Codex, Claude Code…) ou un script sur " +
                "l'ordinateur se termine, est bloqué ou a besoin de ta décision, $name te regarde et te le dit. " +
                "Éloigné de ton bureau ? Il te le dit à ton retour. Une lueur bleue signifie qu'un agent " +
                "t'attend. Configuration des agents : voir le README du dossier desk.",
            settings.agentsOn
        ) { settings.agentsOn = it }
        if (settings.agentsOn) {
            SwitchSetting(
                "Dire les nouvelles à voix haute",
                "Avec la voix de $name (les quelques mots de nouvelles vont à Gemini pour être prononcés). Désactivé : juste un " +
                    "regard et un son. Lors d'une session de concentration, seuls les \"besoin de toi\" et les problèmes sont prononcés.",
                settings.agentSpeak
            ) { settings.agentSpeak = it }
            Text(agentState, color = Accent)
            Text(
                "Essaie, sur l'ordinateur :  python orbit_desk.py notify done \"Bonjour de mon ordinateur\"",
                color = Muted
            )
        }

        SettingTitle("Où est l'ordinateur ?", "$name jette un œil par là quand il regarde ton écran.")
        ChoiceRow {
            Choice("À sa gauche", settings.deskOnLeft) { settings.deskOnLeft = true }
            Choice("À sa droite", !settings.deskOnLeft) { settings.deskOnLeft = false }
        }
        SettingTitle(
            "Confidentialité",
            "Avec Orbit Desk, l'image passe de ton ordinateur à ce téléphone via ton réseau local, puis à " +
                "Gemini, uniquement quand tu le demandes. L'ordinateur liste chaque regard et chaque nouvelle d'agent, " +
                "et tu peux les mettre en pause là-bas à tout moment. Les agents ne peuvent envoyer que de courtes nouvelles et " +
                "réactions : jamais de photos, de son ou ton écran. Réfléchis-y à deux fois sur un ordinateur de travail : les " +
                "règles de ton employeur s'appliquent."
        )
    }
}

// 0 -> "midnight", 7 -> "7 AM", 12 -> "noon", 22 -> "10 PM"
fun hourLabel(hour: Int) = when {
    hour == 0 -> "minuit"
    hour == 12 -> "midi"
    else -> "$hour h"
}

@Composable
fun AboutPage() {
    SettingTitle("Orbit", "Un compagnon de bureau IA open-source. Ton téléphone est son visage.")
    Text("Créé par Mike Warren (dinosaurmike) et contributeurs · Licence MIT", color = Muted)
    Text("github.com/dinosaurmike/Orbit", color = Accent)
    Text(
        "Version ${BuildConfig.VERSION_NAME}",
        color = Muted
    )

    SettingTitle("Gestes", "Sur l'écran des yeux :")
    Text("•  Toucher : démarrer ou terminer une conversation", color = Color.White)
    Text("••  Double toucher : dormir ou se réveiller (il se réveille tout seul quand il te voit revenir)", color = Color.White)
    Text("—  Appui long : ouvrir ces paramètres", color = Color.White)
    Text("Caresser sur les yeux : il ronronne", color = Color.White)
    Text("Gestes de la main (si activés) : signe de la main, pouce en haut/bas, ✌, 🤟, et un doigt levé pour \"chut\"", color = Color.White)

    SettingTitle("Choses que tu peux dire", "Pendant une conversation :")
    Text("\"Bonne nuit\" ou \"endors-toi\" : dormir (micro désactivé ; il se réveille à ton retour)", color = Color.White)
    Text("\"Mode confidentialité\" : caméra et micro complètement désactivés jusqu'au double toucher", color = Color.White)
    Text("\"Salut\" ou \"c'est tout\" : arrêter d'écouter", color = Color.White)
    Text("\"Plus fort\" / \"moins fort\" : changer son volume", color = Color.White)
    Text("\"Rappelle-moi dans 20 minutes de…\" / \"mets un minuteur de 5 minutes\" : il sonne et te le dit", color = Color.White)
    Text("\"Qu'est-ce qu'il y a sur mon bureau ?\" : il regarde vers le bas (incline sa tête si le cou est connecté)", color = Color.White)
    Text("\"Qu'est-ce que tu penses de ça ?\" : il se tourne vers l'écran de ton ordi et regarde", color = Color.White)
    Text("\"Trouve mon écran\" : il cherche l'écran de ton ordinateur (nécessite le cou)", color = Color.White)
    Text("\"Aide-moi à me concentrer pendant 25 minutes\" : compagnie calme, silencieuse et une célébration à la fin", color = Color.White)
    Text("\"C'est Sarah\" : il apprend son visage (avec Reconnaître qui est qui activé)", color = Color.White)
    Text("\"Qu'est-ce qu'on a fait cette semaine ?\" : un petit récapitulatif", color = Color.White)
    Text("\"Mon anniversaire est…\" : il le célébrera", color = Color.White)
    Text("\"Salut Orby\" ou \"Hé Orbit\" : les deux noms fonctionnent", color = Color.White)
    Text("\"Ne dis pas bonjour quand je reviens\" : désactiver la salutation (ou la réactiver)", color = Color.White)

    SettingTitle("Confidentialité", "Ce qui reste sur le téléphone et ce qui n'y reste pas.")
    Text(
        "Endormi, il cherche un visage seulement une fois par seconde, sur le téléphone, pour se réveiller quand " +
            "tu reviens ; le micro est désactivé. Dis \"mode confidentialité\" pour désactiver aussi la caméra.",
        color = Color.White
    )
    Text("Le suivi du visage se fait entièrement sur ce téléphone ; les images de la caméra ne le quittent jamais.", color = Color.White)
    Text(
        "Ta voix n'est envoyée à Gemini de Google que pendant une conversation (après avoir touché l'écran).",
        color = Color.White
    )
    Text(
        "Les photos ne sont prises que quand tu lui demandes de regarder (ou une fois par jour à ton arrivée, " +
            "si tu actives \"Remarquer des choses\"), une par une, et envoyées à Gemini.",
        color = Color.White
    )
    Text(
        "L'écran de ton ordinateur n'est vu que quand tu le demandes (avec Orbit Desk configuré), " +
            "une image à la fois ; l'ordinateur liste chaque regard et peut mettre le partage en pause.",
        color = Color.White
    )
    Text(
        "Les notes de mémoire sont stockées sur ce téléphone et envoyées à Gemini au début de chaque " +
            "conversation. Vois-les ou efface-les sur la page Confidentialité.",
        color = Color.White
    )
}

// The neck's firmware: which version it runs, and a one-tap update when the app has a newer one
@Composable
private fun NeckUpdate(link: NeckLink) {
    var firmware by remember { mutableIntStateOf(link.firmware) }
    var progress by remember { mutableFloatStateOf(0f) }
    var updating by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var available by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            firmware = link.firmware
            progress = link.updateProgress
            updating = link.updating
            message = link.updateStatus
            available = link.updateAvailable()
            delay(200)
        }
    }
    if (!link.connected && message.isEmpty()) return
    val bundled = link.bundledVersion()
    Text(
        "Firmware du cou : " + (if (firmware > 0) "version $firmware" else "vérification…") +
            when {
                bundled == 0 -> ""
                bundled > firmware -> "  ·  version $bundled est prête à être installée"
                else -> "  ·  à jour"
            },
        color = Muted, fontSize = 14.sp
    )
    if (link.bundledNote.isNotEmpty()) Text(link.bundledNote, color = Muted, fontSize = 13.sp)
    if (firmware == 1 && bundled > 1) {
        Text(
            "Cette première version ne peut pas se mettre à jour via Bluetooth : flashe la version $bundled une fois avec le câble " +
                "USB (neck/NECK_SETUP.md), puis les mises à jour suivantes viendront d'ici.",
            color = Muted, fontSize = 14.sp
        )
    }
    if (available) {
        Button(onClick = { link.update() }) { Text("Mettre à jour le cou (environ une minute)") }
    }
    if (updating) {
        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
    }
    if (message.isNotEmpty()) Text(message, color = Accent, fontSize = 14.sp)
}

// Test: can this phone tell which way a voice comes from? (Its two microphones, one at each end.)
@Composable
private fun VoiceDirectionTest(voice: VoiceDirection, settings: Settings) {
    var running by remember { mutableStateOf(false) }
    var direction by remember { mutableFloatStateOf(0f) }
    var fresh by remember { mutableStateOf(false) }
    var level by remember { mutableFloatStateOf(0f) }
    var stereo by remember { mutableStateOf<Boolean?>(null) }
    var status by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        while (true) {
            running = voice.running
            direction = voice.direction
            fresh = System.currentTimeMillis() - voice.directionAt < 1500
            level = voice.level
            stereo = voice.stereo
            status = voice.status
            voice.flip = settings.voiceFlip
            delay(80)
        }
    }
    SettingTitle(
        "Se tourner vers les voix (test)",
        "Ce téléphone peut-il dire d'où vient une voix ? Démarre, puis parle ou tape dans tes mains à ta gauche, " +
            "droit devant et à ta droite (à une longueur de bras ou plus). Le point devrait te suivre. " +
            "Le micro habituel (et le mot de réveil) se mettent en pause pendant l'exécution."
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(onClick = { if (running) voice.stop() else voice.start() }) { Text(if (running) "Arrêter" else "Démarrer le test") }
        if (running) Text(status, color = Muted, fontSize = 14.sp)
    }
    if (running) {
        Text(
            when (stereo) {
                null -> "Vérification de la vraie stéréo… fais du bruit"
                true -> "✓ Vraie stéréo : les deux côtés entendent différemment"
                false -> "✗ Les deux côtés sont identiques : ce téléphone ne peut pas détecter la direction de cette façon"
            },
            color = if (stereo == false) Color(0xFFFF8A80) else Accent, fontSize = 14.sp
        )
        // Left … right, with the dot where it thinks you are (bright when it just heard you)
        Canvas(Modifier.fillMaxWidth().height(36.dp)) {
            val y = size.height / 2f
            drawLine(Color.White.copy(alpha = 0.25f), Offset(0f, y), Offset(size.width, y), 2.dp.toPx())
            drawLine(Color.White.copy(alpha = 0.4f), Offset(size.width / 2f, y - 8.dp.toPx()), Offset(size.width / 2f, y + 8.dp.toPx()), 2.dp.toPx())
            val x = size.width / 2f + direction * size.width / 2f * 0.95f
            drawCircle(Accent.copy(alpha = if (fresh) 1f else 0.3f), 9.dp.toPx(), Offset(x, y))
            drawRect(Accent.copy(alpha = 0.5f), Offset(0f, size.height - 3.dp.toPx()), Size(size.width * level, 3.dp.toPx()))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("ta gauche", color = Muted, fontSize = 12.sp)
            Text("ta droite", color = Muted, fontSize = 12.sp)
        }
    }
    SwitchSetting("Inverser la gauche et la droite", "Si le point part dans la direction opposée à toi.", settings.voiceFlip) {
        settings.voiceFlip = it
    }
}

// ---- Orbit: who it is ----

@Composable
fun OrbitPage(
    settings: Settings,
    mic: Microphone,
    gemini: GeminiLive,
    wake: WakeWord,
    life: InnerLife,
    sounds: Sounds,
    weather: Weather,
    gestures: Gestures,
    onHatch: () -> Unit,
    onTryMove: (IdleMove) -> Unit
) {
    val name = settings.companionName.ifBlank { "Orbit" }
    GeminiQuotaCard(gemini)
    if (!gemini.hasKey()) {
        InfoCard("Pas encore de clé Gemini", "$name a besoin d'une clé gratuite pour parler. Ajoute-la sur la page de l'Appareil.")
    }

    SettingTitle("Nom", "Comment il s'appelle.")
    OutlinedTextField(
        value = settings.companionName,
        onValueChange = { settings.companionName = it },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )

    SettingTitle("Voix", "Appuie sur une voix pour l'entendre.")
    VoicePicker(settings, gemini)

    SettingTitle("Personnalité", "Comment il se comporte et parle.")
    ChoiceRow {
        PERSONALITIES.forEach { (label, text) ->
            Choice(label, settings.personality == text) { settings.personality = text }
        }
    }

    val lively = settings.liveliness
    SettingTitle(
        "Niveau d'activité : " + when {
            lively < 0.08f -> "Immobile"
            lively < 0.4f -> "Calme"
            lively < 0.75f -> "Équilibré"
            else -> "Vif"
        },
        "Ce que $name fait de lui-même : regards, petites habitudes, bâillements, lucioles. Tout à gauche, il se contente d'observer."
    )
    Slider(
        value = lively,
        onValueChange = {
            settings.liveliness = it
            settings.habits = it >= 0.08f
        },
        valueRange = 0f..1f
    )

    SwitchSetting(
        "Parler en disant \"Orby\"",
        "Écoute son nom, uniquement sur le téléphone, avec un petit modèle entraîné juste pour son nom " +
            "(les autres mots de réveil téléchargent un modèle vocal gratuit de 40 Mo la première fois). Ou touche simplement les yeux.",
        settings.wakeWordOn
    ) {
        settings.wakeWordOn = it
        if (it) wake.prepare()
    }
    if (settings.wakeWordOn) {
        SwitchSetting(
            "Oreille rapide pour son nom",
            "Un petit modèle entraîné juste pour \"Orbit\", \"Orby\" et \"Or-bee\" : il réagit dès que " +
                "tu as fini de dire son nom. Désactive-le pour utiliser la reconnaissance vocale classique plus lente " +
                "(nécessaire pour d'autres mots de réveil).",
            settings.fastWake
        ) {
            settings.fastWake = it
            wake.prepare()
        }
        if (settings.fastWake) LearnMyVoice(settings, wake, name)
        SwitchSetting(
            "Pré-chauffage proactif",
            "Pré-chauffe la connexion Gemini lors de la détection de sons ou de prémices de parole (« or... »). Désactive-le pour éviter tout pré-chauffage intempestif.",
            settings.proactivePrewarm
        ) { settings.proactivePrewarm = it }
        SwitchSetting(
            "Connexion anticipée",
            "Quand tu commences à parler à $name en le regardant, il se connecte à Google immédiatement, donc " +
                "si tu dis son nom, il est prêt plus vite. Rien n'est envoyé tant que tu ne dis pas son nom.",
            settings.connectEarly
        ) { settings.connectEarly = it }
        SwitchSetting(
            "Répondre \"Oui ?\" à l'appel",
            "Dit un rapide \"Oui ?\" ou \"Mm-hm ?\" de sa propre voix dès qu'il entend son nom. Enregistré " +
                "une fois avec la voix choisie et conservé sur le téléphone.",
            settings.wakeReply
        ) { settings.wakeReply = it }
        WakeWordCheck(wake)
    }

    SwitchSetting(
        "Dire bonjour à mon arrivée",
        "Quand il te voit après une absence. Cela lance une courte conversation.",
        settings.greet
    ) { settings.greet = it }

    // Reminders and timers set by voice, with a way to cancel each
    val pending = settings.reminderList()
    if (pending.isNotEmpty()) {
        SettingTitle("Rappels et minuteurs", "Définis à la voix. À l'heure prévue, $name sonne et te le dit.")
        val clock = java.time.format.DateTimeFormatter.ofPattern("EEE HH:mm", java.util.Locale.FRENCH)
        pending.forEach { reminder ->
            val time = java.time.Instant.ofEpochMilli(reminder.first).atZone(java.time.ZoneId.systemDefault())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${clock.format(time)}   ${reminder.second}", color = Ink, modifier = Modifier.weight(1f))
                TextButton(onClick = { settings.removeReminder(reminder) }) { Text("Annuler") }
            }
        }
    }

    MoreOptions("Discussion") {
        SettingTitle("Personnalité, en mots", "Change les mots si tu le souhaites. Prend effet à la prochaine conversation.")
        OutlinedTextField(
            value = settings.personality,
            onValueChange = { settings.personality = it },
            minLines = 3,
            modifier = Modifier.fillMaxWidth()
        )
        SwitchSetting(
            "Me laisser interrompre",
            "Parler par-dessus $name en plein milieu d'une phrase. Les conversations se déroulent comme un appel en haut-parleur pour qu'il puisse " +
                "annuler son propre écho. Désactive si ça n'arrête pas de s'interrompre tout seul.",
            settings.allowInterrupt
        ) { settings.allowInterrupt = it }
        SwitchSetting(
            "Conversation naturelle",
            "Répond en fonction du ton de ta voix, et reste silencieux quand tu parles à quelqu'un d'autre. " +
                "Se désactive si ta clé ne le supporte pas.",
            settings.naturalTalk
        ) { settings.naturalTalk = it }
        SwitchSetting("Recherche web", "Lui permet de chercher des choses actuelles comme les infos et les scores.", settings.webSearch) {
            settings.webSearch = it
        }
        SwitchSetting("Expressions", "Montre ses sentiments avec ses yeux pendant qu'il parle.", settings.expressions) {
            settings.expressions = it
        }
        SwitchSetting(
            "Bouche animée",
            "Affiche une bouche holographique qui bouge en rythme avec la voix d'Orbit.",
            settings.mouthOn
        ) { settings.mouthOn = it }
        if (settings.mouthOn) {
            SettingTitle("Style de bouche", "L'apparence de la bouche lorsqu'il parle.")
            ChoiceRow {
                Choice("Simple arc lumineux", settings.mouthStyle == "arc") { settings.mouthStyle = "arc" }
                Choice("Forme d'onde / égaliseur", settings.mouthStyle == "equalizer") { settings.mouthStyle = "equalizer" }
                Choice("Bouche ovale classique", settings.mouthStyle == "oval") { settings.mouthStyle = "oval" }
            }
        }
        SwitchSetting("Sous-titres", "Affiche ce qu'il dit sous forme de texte pendant qu'il parle.", settings.captions) {
            settings.captions = it
        }
        SwitchSetting(
            "Astuces en bas",
            "Le petit texte qui s'efface comme • parler   •• dormir   — paramètres.",
            settings.showHints
        ) { settings.showHints = it }
        if (settings.greet) {
            SettingTitle("Dire bonjour après une absence de : ${settings.greetAfter.toInt()} minutes", "")
            Slider(value = settings.greetAfter, onValueChange = { settings.greetAfter = it }, valueRange = 2f..60f)
        }
        SettingTitle(
            "Fin après silence : ${settings.quietTimeout.toInt()} secondes",
            "Une conversation se termine d'elle-même après ce délai sans que personne ne parle, pour économiser ton forfait gratuit."
        )
        Slider(value = settings.quietTimeout, onValueChange = { settings.quietTimeout = it }, valueRange = 10f..120f)
        SettingTitle(
            "Détection vocale",
            "La barre représente le microphone ; la ligne blanche indique le volume considéré comme de la parole. Monte-la si " +
                "les bruits de fond s'activent, descends-la s'il manque ta voix."
        )
        LevelMeter(mic, settings.voiceThreshold)
        Slider(value = settings.voiceThreshold, onValueChange = { settings.voiceThreshold = it }, valueRange = 0.02f..0.5f)
        if (settings.wakeWordOn) {
            SettingTitle("Mots de réveil", "Sépare-les par des virgules, comme \"orbit, orby\".")
            OutlinedTextField(
                value = settings.wakePhrase,
                onValueChange = {
                    settings.wakePhrase = it
                    wake.prepare()
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    MoreOptions("Météo") { WeatherSettings(settings, weather) }

    MoreOptions("Alertes Gmail") { GmailAlertsSettings(settings) }

    MoreOptions("Sons et habitudes") {
        SoundsAndHabits(settings, sounds, gestures, onTryMove)
    }

    MoreOptions("Sa propre vie") {
        OwnLife(settings, life, onHatch)
    }
}

// "Teach it your voice": say its name 10 times; it learns how sure its ear should be for you
@Composable
fun LearnMyVoice(settings: Settings, wake: WakeWord, name: String) {
    var training by remember { mutableStateOf(wake.training) }
    var takes by remember { mutableIntStateOf(0) }
    var ready by remember { mutableStateOf(false) }
    var last by remember { mutableFloatStateOf(0f) }
    var result by remember { mutableStateOf("") }
    var hasRecordings by remember { mutableStateOf(wake.myVoiceFolder.list()?.isNotEmpty() == true) }

    // Follow the training while it runs (it happens on the wake word's own thread)
    LaunchedEffect(training) {
        val t = training ?: return@LaunchedEffect
        while (true) {
            val current = wake.training ?: t
            takes = current.takes
            ready = current.ready
            last = current.lastScore
            if (current.done) {
                result = current.result
                hasRecordings = true
                training = null
                break
            }
            if (wake.training == null) {
                training = null
                break
            }
            delay(150)
        }
    }

    val isCustomThreshold = settings.earThreshold != STANDARD_EAR_THRESHOLD
    val thresholdPct = (settings.earThreshold * 100).toInt()

    SettingTitle(
        "Apprends-lui ta voix",
        "Dis « ${settings.wakePhrase.split(",").first().trim().replaceFirstChar { it.uppercase() }} » " +
            "$TRAINING_TAKES fois, en faisant une pause entre chaque, et $name apprendra à quoi ressemble ta voix à son " +
            "oreille. Les enregistrements restent sur ce téléphone."
    )

    Text(
        "Seuil actuel de l'oreille : $thresholdPct % (${"%.2f".format(settings.earThreshold)})" +
            if (isCustomThreshold) " · personnalisé pour ta voix" else " · standard (0,30)",
        color = Muted,
        fontSize = 14.sp
    )

    val t = training
    if (t != null) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
            Text(
                when {
                    !ready -> "Préparation de l'oreille rapide…"
                    takes == 0 -> "Dis son nom maintenant (0 sur $TRAINING_TAKES)"
                    else -> "$takes sur $TRAINING_TAKES essais  ·  dernier essai : ${(last * 100).toInt()} % sûr"
                },
                color = Accent,
                fontSize = 14.sp
            )
            LinearProgressIndicator(
                progress = { (takes / TRAINING_TAKES.toFloat()).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp))
            )
            OutlinedButton(onClick = {
                wake.stopTraining()
                training = null
            }) { Text("Arrêter l'apprentissage") }
        }
    } else {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(top = 4.dp)
        ) {
            Button(onClick = {
                result = ""
                training = wake.startTraining()
                if (training == null) result = "Impossible de démarrer : l'oreille rapide n'est pas encore prête."
            }) { Text(if (isCustomThreshold) "Apprends-lui encore" else "Démarrer l'apprentissage") }
            if (isCustomThreshold) {
                OutlinedButton(onClick = {
                    settings.earThreshold = STANDARD_EAR_THRESHOLD
                    result = "Seuil réinitialisé à 0,30 (valeur par défaut)."
                }) { Text("Réinitialiser le seuil") }
            }
        }
        if (result.isNotEmpty()) Text(result, color = Accent, fontSize = 14.sp)
        if (hasRecordings) {
            TextButton(onClick = {
                wake.myVoiceFolder.deleteRecursively()
                hasRecordings = false
            }) { Text("Supprimer mes enregistrements") }
        }
    }
}

