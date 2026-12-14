package com.example.companion2

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ---------------- Welcome: the first-time setup, a step at a time ----------------
//
// Shown once, after Orbit's very first wake-up. Every step can be skipped, and so can the
// whole thing ("Skip setup", top right); everything here is also in settings.

private class Step(val title: String, val text: String, val next: String = "Suivant")

@Composable
fun Welcome(settings: Settings, gemini: GeminiLive, onDone: () -> Unit) {
    val name = settings.companionName.ifBlank { "Orbit" }
    val steps = listOf(
        Step(
            "Salut, je suis $name.",
            "Je suis un petit compagnon pour ton bureau. Je garderai un œil sur toi, discuterai quand tu le " +
                "souhaites, et te tiendrai compagnie. Commençons ma configuration. Ça prend environ une minute.",
            next = "C'est parti"
        ),
        Step(
            "D'abord, une clé pour ma voix",
            "Je parle en utilisant Gemini de Google, et les clés sont gratuites. Appuie sur Obtenir une clé gratuite, connecte-toi et " +
                "copie ta clé, puis reviens ici et appuie sur Coller."
        ),
        Step("Comment devrais-je parler ?", "Choisis mon nom et ma voix. Appuie sur une voix pour l'entendre."),
        Step(
            "Et qui es-tu ?",
            "Comment dois-je t'appeler ? Tu peux ignorer ça ; je demanderai quand on parlera pour la première fois."
        ),
        Step(
            "Mets-moi à l'aise",
            "Je fonctionne mieux comme un petit appareil : branché, sur le côté, toujours allumé. Tu peux changer " +
                "cela à tout moment dans les réglages (Appareil)."
        ),
        Step(
            "Tout est prêt !",
            "Touche mes yeux pour parler, ou dis juste « Orby » ou « Orbit ». Double-touche pour me mettre en veille, et " +
                "reste appuyé pour les réglages.",
            next = "Dire bonjour"
        )
    )
    var step by remember { mutableIntStateOf(0) }
    val config = LocalConfiguration.current
    val isPortrait = config.screenHeightDp > config.screenWidthDp || settings.portrait

    MaterialTheme(colorScheme = SettingsColors) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Brush.radialGradient(listOf(Color(0xFF0E1620), Backdrop), radius = 1400f))
        ) {
            if (isPortrait) {
                Column(Modifier.fillMaxSize().padding(16.dp)) {
                    // Orbit itself, looking about
                    EyePreview(
                        settings,
                        Modifier.fillMaxWidth().height(160.dp).clip(MaterialTheme.shapes.extraLarge)
                    )
                    Spacer(Modifier.height(16.dp))
                    Column(Modifier.weight(1f).fillMaxWidth()) {
                        // Progress dots, and the way out
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                steps.indices.forEach { i ->
                                    val wide by animateDpAsState(if (i == step) 22.dp else 7.dp, tween(250), label = "dot")
                                    Box(
                                        Modifier
                                            .height(7.dp)
                                            .width(wide)
                                            .clip(CircleShape)
                                            .background(if (i <= step) Accent else Hairline)
                                    )
                                }
                            }
                            if (step < steps.lastIndex) {
                                TextButton(onClick = onDone) { Text("Passer la configuration", color = Muted, fontSize = 14.sp) }
                            }
                        }

                        AnimatedContent(
                            targetState = step,
                            transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) },
                            modifier = Modifier.weight(1f),
                            label = "step"
                        ) { shown ->
                            Column(
                                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    steps[shown].title, fontSize = 26.sp, fontWeight = FontWeight.SemiBold,
                                    color = Ink, letterSpacing = (-0.4).sp
                                )
                                Text(steps[shown].text, fontSize = 15.sp, color = Muted, lineHeight = 21.sp)
                                when (shown) {
                                    1 -> KeySetup(settings, gemini)
                                    2 -> {
                                        OutlinedTextField(
                                            value = settings.companionName,
                                            onValueChange = { settings.companionName = it },
                                            singleLine = true,
                                            label = { Text("Nom") },
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                        VoicePicker(settings, gemini)
                                    }
                                    3 -> OutlinedTextField(
                                        value = settings.userName,
                                        onValueChange = { settings.userName = it },
                                        singleLine = true,
                                        label = { Text("Ton nom") },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    4 -> {
                                        ApplianceSettings(settings)
                                        Text(
                                            "Conseil : active la protection de batterie de ton téléphone (Samsung : \"Protection " +
                                                "de la batterie\") pour qu'il reste en bon état tout en étant branché toute la journée.",
                                            color = Muted, fontSize = 14.sp
                                        )
                                    }
                                    5 -> if (!gemini.hasKey()) {
                                        Text(
                                            "Pas encore de clé, donc je ne peux pas parler. Ajoute-la à tout moment : reste appuyé " +
                                                "sur mes yeux → Conversation.",
                                            color = Accent, fontSize = 15.sp
                                        )
                                    }
                                }
                            }
                        }

                        // Back and Next
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (step > 0) {
                                Text(
                                    "Retour", color = Muted, fontSize = 16.sp,
                                    modifier = Modifier.clip(CircleShape).clickable { step-- }.padding(horizontal = 16.dp, vertical = 12.dp)
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            val label = when {
                                step == 1 && !gemini.hasKey() -> "Plus tard"
                                else -> steps[step].next
                            }
                            Button(
                                onClick = { if (step < steps.lastIndex) step++ else onDone() },
                                modifier = Modifier.height(48.dp).width(180.dp)
                            ) { Text(label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
                        }
                    }
                }
            } else {
                Row(Modifier.fillMaxSize().padding(24.dp)) {
                    // Orbit itself, looking about, while it talks you through it
                    EyePreview(settings, Modifier.weight(0.4f).fillMaxSize().clip(MaterialTheme.shapes.extraLarge))
                    Spacer(Modifier.width(32.dp))
                    Column(Modifier.weight(0.6f).fillMaxSize()) {
                        // Progress dots, and the way out
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                steps.indices.forEach { i ->
                                    val wide by animateDpAsState(if (i == step) 22.dp else 7.dp, tween(250), label = "dot")
                                    Box(
                                        Modifier
                                            .height(7.dp)
                                            .width(wide)
                                            .clip(CircleShape)
                                            .background(if (i <= step) Accent else Hairline)
                                    )
                                }
                            }
                            if (step < steps.lastIndex) {
                                TextButton(onClick = onDone) { Text("Passer la configuration", color = Muted, fontSize = 15.sp) }
                            }
                        }

                        AnimatedContent(
                            targetState = step,
                            transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) },
                            modifier = Modifier.weight(1f),
                            label = "step"
                        ) { shown ->
                            Column(
                                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 20.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                Text(
                                    steps[shown].title, fontSize = 32.sp, fontWeight = FontWeight.SemiBold,
                                    color = Ink, letterSpacing = (-0.4).sp
                                )
                                Text(steps[shown].text, fontSize = 16.sp, color = Muted, lineHeight = 23.sp)
                                when (shown) {
                                    1 -> KeySetup(settings, gemini)
                                    2 -> {
                                        OutlinedTextField(
                                            value = settings.companionName,
                                            onValueChange = { settings.companionName = it },
                                            singleLine = true,
                                            label = { Text("Nom") },
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                        VoicePicker(settings, gemini)
                                    }
                                    3 -> OutlinedTextField(
                                        value = settings.userName,
                                        onValueChange = { settings.userName = it },
                                        singleLine = true,
                                        label = { Text("Ton nom") },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    4 -> {
                                        ApplianceSettings(settings)
                                        Text(
                                            "Conseil : active la protection de batterie de ton téléphone (Samsung : \"Protection " +
                                                "de la batterie\") pour qu'il reste en bon état tout en étant branché toute la journée.",
                                            color = Muted, fontSize = 14.sp
                                        )
                                    }
                                    5 -> if (!gemini.hasKey()) {
                                        Text(
                                            "Pas encore de clé, donc je ne peux pas parler. Ajoute-la à tout moment : reste appuyé " +
                                                "sur mes yeux → Conversation.",
                                            color = Accent, fontSize = 15.sp
                                        )
                                    }
                                }
                            }
                        }

                        // Back and Next
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (step > 0) {
                                Text(
                                    "Retour", color = Muted, fontSize = 16.sp,
                                    modifier = Modifier.clip(CircleShape).clickable { step-- }.padding(horizontal = 16.dp, vertical = 12.dp)
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            val label = when {
                                step == 1 && !gemini.hasKey() -> "Plus tard"
                                else -> steps[step].next
                            }
                            Button(
                                onClick = { if (step < steps.lastIndex) step++ else onDone() },
                                modifier = Modifier.height(54.dp).width(200.dp)
                            ) { Text(label, fontSize = 18.sp, fontWeight = FontWeight.SemiBold) }
                        }
                    }
                }
            }
        }
    }
}
