package com.mick51.orbit

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.util.Log
import androidx.core.net.toUri

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

// ---------------- The five settings pages ----------------
//
// Each page starts with the few things most people change, then "More…" groups that open for
// everything else. Talking to Orbit changes many of these too ("don't greet me", "louder").

// A group of finer settings that starts closed, so each page stays simple
@Composable
fun MoreOptions(label: String, startOpen: Boolean = false, content: @Composable () -> Unit) {
    var open by remember { mutableStateOf(startOpen) }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 14.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF15181F))
            .clickable { open = !open }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Ink, modifier = Modifier.weight(1f))
        Text(if (open) "Masquer ▴" else "Afficher ▾", color = Muted, fontSize = 14.sp)
    }
    if (open) {
        Column(Modifier.padding(start = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
    }
}

// A highlighted card with a title and a few lines
@Composable
fun InfoCard(title: String, text: String, content: @Composable () -> Unit = {}) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Accent.copy(alpha = 0.08f))
            .border(1.dp, Accent.copy(alpha = 0.35f), RoundedCornerShape(18.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Ink)
        Text(text, fontSize = 14.sp, color = Muted, lineHeight = 20.sp)
        content()
    }
}

@Composable
fun GeminiQuotaCard(gemini: GeminiLive) {
    val links = LocalUriHandler.current
    var quotaExhausted by remember { mutableStateOf(gemini.quotaExhausted) }
    var quotaMessage by remember { mutableStateOf(gemini.quotaMessage) }
    LaunchedEffect(Unit) {
        while (true) {
            quotaExhausted = gemini.quotaExhausted
            quotaMessage = gemini.quotaMessage
            delay(1000)
        }
    }
    if (quotaExhausted) {
        InfoCard(
            "Quotas Gemini épuisés (429)",
            if (quotaMessage.isNotEmpty()) quotaMessage else "Google Gemini a refusé la connexion car le quota est dépassé (erreur 429). Réessaie plus tard ou vérifie la facturation / clé API."
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    gemini.quotaExhausted = false
                    gemini.quotaMessage = ""
                    quotaExhausted = false
                    quotaMessage = ""
                }) {
                    Text("Réinitialiser l'alerte")
                }
                OutlinedButton(onClick = {
                    links.openUri("https://aistudio.google.com/apikey")
                }) {
                    Text("Gérer la clé API")
                }
            }
        }
    }
}

// The live wake-word check: is sound reaching it, and what does it hear?
@Composable
fun WakeWordCheck(wake: WakeWord) {
    var wakeStatus by remember { mutableStateOf(wake.status) }
    var wakeCheck by remember { mutableStateOf("") }
    var replyStatus by remember { mutableStateOf(VoiceSamples.replyStatus) }
    LaunchedEffect(Unit) {
        while (true) {
            wakeStatus = wake.status
            replyStatus = VoiceSamples.replyStatus
            val now = System.currentTimeMillis()
            wakeCheck = when {
                now - wake.lastWakeAt < 3000 -> "✓ Entendu !"
                !wakeStatus.startsWith("Prêt") -> ""
                now - wake.lastSoundAt > 2000 -> "Aucun son ne lui parvient (le micro est-il autorisé ?)"
                wake.lastHeard.isEmpty() -> "À l'écoute… essaie de le dire maintenant"
                else -> "Dernier mot entendu : \"${wake.lastHeard}\""
            }
            delay(300)
        }
    }
    Text(wakeStatus, color = Accent, fontSize = 14.sp)
    if (wakeCheck.isNotEmpty()) Text(wakeCheck, color = Muted, fontSize = 14.sp)
    if (replyStatus.isNotEmpty()) Text(replyStatus, color = Muted, fontSize = 14.sp)
}

@Composable
fun SoundsAndHabits(
    settings: Settings,
    sounds: Sounds,
    gestures: Gestures,
    onTryMove: (IdleMove) -> Unit
) {
    val name = settings.companionName.ifBlank { "Orbit" }
    var gestureStatus by remember { mutableStateOf(gestures.status) }
    LaunchedEffect(Unit) {
        while (true) {
            gestureStatus = gestures.status
            delay(300)
        }
    }

    SwitchSetting(
        "Sons",
        "Les petits sons doux de $name : démarrage, réveil, écoute, sommeil, rappels.",
        settings.soundsOn
    ) { settings.soundsOn = it }
    if (settings.soundsOn) {
        SettingTitle("Volume du son", "")
        Slider(
            value = settings.soundVolume,
            onValueChange = {
                settings.soundVolume = it
                sounds.setVolume(it)
            },
            valueRange = 0.05f..1f
        )
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((label, sound) in listOf(
                "Démarrage" to Sound.WHOOSH, "Réveil" to Sound.CHIRP, "Écoute" to Sound.LISTEN,
                "Fin de parole" to Sound.END, "Rappel" to Sound.CHIME, "Minuterie" to Sound.TIMER,
                "Sommeil" to Sound.SIGH, "Bâillement" to Sound.YAWN, "Ronronnement" to Sound.PURR
            )) {
                OutlinedButton(onClick = { sounds.play(sound, force = true) }) { Text(label) }
            }
        }
    }
    Text("Essaie une habitude (elle se joue sur les yeux) :", color = Muted, fontSize = 14.sp)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (move in IDLE_MOVES) {
            OutlinedButton(onClick = { onTryMove(move) }) { Text(move.name.replace('_', ' ')) }
        }
    }
    SwitchSetting("Sourire en retour", "Quand tu lui souris, il te sourit en retour.", settings.smileBack) { settings.smileBack = it }
    SwitchSetting("Câlins", "Caresse-lui les yeux et il ronronne.", settings.petting) { settings.petting = it }
    SwitchSetting(
        "Gestes de la main",
        "Faire coucou, 👍, 👎, ✌ et 🤟 provoquent une réaction ; un doigt sur les lèvres (« chut ») le fait taire. Reconnu " +
            "sur le téléphone (un modèle de 8 Mo se télécharge la première fois).",
        settings.gesturesOn
    ) { on ->
        settings.gesturesOn = on
        if (on) gestures.prepare()
    }
    if (settings.gesturesOn) Text(gestureStatus, color = Accent, fontSize = 14.sp)
    SwitchSetting(
        "Petits rappels",
        "Un étirement après deux heures au bureau, et au lit après 23h (une fois).",
        settings.nudges
    ) { settings.nudges = it }
}

@Composable
fun WeatherSettings(settings: Settings, weather: Weather) {
    val name = settings.companionName.ifBlank { "Orbit" }
    var town by remember { mutableStateOf(settings.weatherTown) }
    var result by remember { mutableStateOf("") }
    var weatherStatus by remember { mutableStateOf(weather.status) }
    LaunchedEffect(Unit) {
        while (true) {
            weatherStatus = weather.status
            delay(300)
        }
    }
    SettingTitle(
        "Ta ville",
        "Demande à $name « quelle est la météo ? » et il te la donnera (et l'affichera dans ses yeux). Il te demandera " +
            "ta ville la première fois, ou tape-la ici. Seule la ville est envoyée à Open-Meteo (gratuit, sans compte)."
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = town,
            onValueChange = { town = it },
            singleLine = true,
            placeholder = { Text("ex. Paris, France") },
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(8.dp))
        Button(onClick = {
            result = "Recherche…"
            kotlin.concurrent.thread { result = weather.setTown(town).substringBefore(". Utilise") }
        }, enabled = town.isNotBlank()) { Text("Enregistrer") }
    }
    if (result.isNotEmpty()) Text(result, color = Accent, fontSize = 14.sp)
    SettingTitle("Unités", "")
    ChoiceRow {
        Choice("°C", settings.tempUnit == "C") { settings.tempUnit = "C" }
        Choice("°F", settings.tempUnit == "F") { settings.tempUnit = "F" }
    }
    SwitchSetting(
        "En parler le matin",
        "Le premier bonjour de la journée inclut la météo, en une phrase.",
        settings.weatherHello
    ) { settings.weatherHello = it }
    SwitchSetting(
        "L'afficher dans les yeux chaque matin",
        "La première fois qu'il te voit chaque matin, ses yeux affichent la météo du jour pendant quelques secondes.",
        settings.weatherOn
    ) { settings.weatherOn = it }
    if (settings.weatherTown.isNotBlank()) {
        OutlinedButton(onClick = { weather.show() }) { Text("Afficher maintenant") }
        if (weatherStatus.isNotEmpty()) Text("$weatherStatus  (appuie sur Retour pour la voir)", color = Muted, fontSize = 14.sp)
    }
}

@Composable
fun OwnLife(settings: Settings, life: InnerLife, onHatch: () -> Unit) {
    val name = settings.companionName.ifBlank { "Orbit" }
    var lifeStatus by remember { mutableStateOf(life.status) }
    LaunchedEffect(Unit) {
        while (true) {
            lifeStatus = life.status
            delay(300)
        }
    }
    SwitchSetting(
        "Son propre passe-temps",
        "$name étudie un passe-temps un peu chaque jour (avec Gemini et la recherche web) et tient un journal. " +
            "Il t'en parle quand l'occasion se présente. Suggère un nouveau passe-temps à tout moment.",
        settings.innerLifeOn
    ) { settings.innerLifeOn = it }
    if (settings.innerLifeOn) {
        SettingTitle("Passe-temps", "Laisse vide et il en choisira un tout seul.")
        OutlinedTextField(
            value = settings.hobby,
            onValueChange = { settings.hobby = it },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        SettingTitle("Journal", "Ce qu'il a appris, du plus récent au plus ancien.")
        OutlinedTextField(
            value = settings.journal,
            onValueChange = { settings.journal = it },
            minLines = 4,
            modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { life.doHomework() }) { Text("Faire les devoirs maintenant") }
            Text(lifeStatus, color = Muted, fontSize = 14.sp)
        }
    }
    val days = settings.daysKnown()
    SettingTitle(
        "Votre amitié",
        if (days == null) "$name ne t'a pas encore vraiment rencontré."
        else "Vous vous êtes rencontrés le ${settings.firstMet} (il y a $days jour${if (days == 1L) "" else "s"})."
    )
    OutlinedButton(onClick = onHatch) { Text("Rejouer son premier réveil") }
}

// ---- Eyes: looks, then fine-tuning ----

val EYE_LOOKS = listOf("Holographic" to "Holographique", "Classic" to "Classique", "Neon" to "Néon", "Minimal" to "Minimal", "Retro" to "Rétro")

@Composable
fun EyesPage(settings: Settings) {
    var look by remember { mutableStateOf("") }
    SettingTitle("Apparences", "Choisis-en une ; l'aperçu s'affichera. Ajuste les détails ci-dessous.")
    ChoiceRow {
        EYE_LOOKS.forEach { (name, label) ->
            Choice(label, look == name) {
                look = name
                settings.applyEyePreset(name)
            }
        }
    }
    MoreOptions("Personnaliser") { EyeSettings(settings) }
}

// ---- Music ----

@Composable
fun MusicPage(settings: Settings, player: MusicControl) {
    val name = settings.companionName.ifBlank { "Orbit" }
    var access by remember { mutableStateOf(player.hasAccess()) }
    var nowOn by remember { mutableStateOf(player.describe()) }
    var installed by remember { mutableStateOf(player.installedApps()) }
    LaunchedEffect(Unit) {
        while (true) {
            access = player.hasAccess()
            nowOn = player.describe()
            installed = player.installedApps()  // in case one was just installed
            delay(1000)
        }
    }
    val linked = access && installed.isNotEmpty()

    InfoCard(
        "Demande simplement",
        "« Mets du jazz », « de quoi me concentrer », « mets le bruit de la pluie ». La radio et les sons de $name fonctionnent " +
            "sans compte. Pour arrêter : touche $name, lève la main, ou couvre-lui les yeux."
    ) {
        Text(nowOn, color = Accent, fontSize = 14.sp)
    }

    // Your own music service, for specific songs and your playlists
    MoreOptions(
        if (linked) "Comptes musicaux  ·  ✓ ${installed.joinToString()}" else "Associer des comptes musicaux",
        startOpen = !linked
    ) {
        Text(
            "Pour des morceaux précis et tes propres playlists, $name utilise ton application musicale sur ce téléphone, " +
                "connectée à ton compte. Trois étapes, une seule fois :",
            color = Muted, fontSize = 14.sp, lineHeight = 20.sp
        )
        Text("1. Touche ton service musical ci-dessous. Connecte-toi quand il s'ouvre (ou installe-le d'abord).", color = Ink, fontSize = 15.sp)
        ChoiceRow {
            MUSIC_APPS.filter { it.third != null }.forEach { (_, label, pkg) ->
                val has = label in installed
                Choice(if (has) "$label ✓" else label, has) { player.openOrGet(pkg!!) }
            }
        }
        Text("2. Joue n'importe quel morceau un instant, pour que $name puisse la trouver.", color = Ink, fontSize = 15.sp)
        Text("3. Touche le bouton, active $name dans la liste, puis reviens ici.", color = Ink, fontSize = 15.sp)
        if (access) {
            Text("✓ Terminé. Demande n'importe quel morceau, artiste ou playlist.", color = Accent, fontSize = 15.sp)
        } else {
            Button(onClick = { player.askAccess() }) { Text("Autoriser $name à contrôler la musique") }
        }
        Text(
            "(Android appelle l'étape 3 « Accès aux notifications ». $name ne l'utilise que pour la musique ; il ne lit jamais tes notifications.)",
            color = Muted, fontSize = 13.sp
        )
        if (installed.size > 1) {
            SettingTitle("Utiliser pour les morceaux", "Laquelle de tes applications « jouer... » utilise.")
            ChoiceRow {
                Choice("N'importe", settings.musicApp == "") { settings.musicApp = "" }
                MUSIC_APPS.filter { it.second in installed }.forEach { (key, label, _) ->
                    Choice(label, settings.musicApp == key) { settings.musicApp = key }
                }
            }
        }
    }

    MoreOptions("Plus d'options musicales") {
        SwitchSetting("Couleurs de l'album dans les yeux", "Les yeux prennent la couleur de la musique.", settings.musicColors) {
            settings.musicColors = it
        }
        SwitchSetting("Afficher le nom de la chanson", "Apparaît en fondu en bas quand un morceau commence.", settings.musicTitle) {
            settings.musicTitle = it
        }
        SwitchSetting("Plus bas pendant qu'on parle", "La musique baisse fortement pendant que tu parles à $name.", settings.musicDuck) {
            settings.musicDuck = it
        }
        SwitchSetting(
            "Gestes musicaux",
            "Glisse sur les yeux pour passer (droite à gauche = suivant), lève une main pour mettre en pause, 👍 pour aimer.",
            settings.musicGestures
        ) { settings.musicGestures = it }
        SwitchSetting(
            "Danse",
            "Bouge au rythme de la musique qu'il entend (et se balance avec le cou).",
            settings.musicOn
        ) {
            settings.musicOn = it
            settings.musicDance = it
        }
        SwitchSetting(
            "Réagir aux chansons",
            "Un regard joyeux quand une chanson préférée passe ; plus rarement, un petit mot à ce sujet en pleine conversation.",
            settings.musicReact
        ) { settings.musicReact = it }
        SwitchSetting(
            "Se souvenir de ce que j'écoute",
            "Conservé sur le téléphone, pour qu'il sache ce que tu aimes et ce qui t'aide à te concentrer.",
            settings.musicMemory
        ) { settings.musicMemory = it }
        if (settings.musicLog.isNotBlank()) TextButton(onClick = { player.forget() }) { Text("Oublier ce que j'ai écouté") }
    }
}

// ---- Privacy: what it sees and remembers ----

@Composable
fun PrivacyPage(settings: Settings, people: People, calendar: DayCalendar) {
    val context = LocalContext.current
    val name = settings.companionName.ifBlank { "Orbit" }
    var calendarDenied by remember { mutableStateOf(false) }
    val askCalendar = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        settings.calendarOn = ok
        calendarDenied = !ok
    }
    var confirmWipe by remember { mutableStateOf(false) }

    val chosen = settings.privacyPreset()
    SettingTitle("Ce que $name remarque", "Un choix définit les détails ci-dessous. Ajuste-les à tout moment.")
    ChoiceRow {
        listOf("Private" to "Privé", "Balanced" to "Équilibré", "Social" to "Social").forEach { (preset, label) ->
            Choice(label, chosen == preset) {
                settings.applyPrivacyPreset(preset)
                if (settings.peopleOn) people.prepare()
            }
        }
    }
    Text(
        when (chosen) {
            "Private" -> "Ne prend jamais de photos, ne te salue pas, n'apprend pas les visages. La conversation fonctionne toujours quand tu le touches."
            "Balanced" -> "Regarde uniquement quand tu lui demandes, dit bonjour à ton arrivée, se souvient de ce que tu lui dis."
            "Social" -> "Te lance aussi un regard une fois par jour à ton arrivée, et apprend qui est qui chez toi."
            else -> "Personnalisé : tu as ajusté les détails."
        },
        color = Muted, fontSize = 14.sp
    )
    Text(
        "Toujours : le suivi du visage se fait sur le téléphone et les images de la caméra n'en sortent jamais. Ta voix va " +
            "vers Google Gemini uniquement pendant une conversation. Dis « mode privé » pour éteindre complètement la caméra et le microphone.",
        color = Muted, fontSize = 14.sp
    )

    SwitchSetting(
        "Se souvenir de choses sur moi",
        "De petites notes sur toi, conservées sur le téléphone et envoyées à Gemini au début de chaque conversation.",
        settings.memoryOn
    ) { settings.memoryOn = it }
    if (settings.memoryOn) {
        SwitchSetting(
            "Se souvenir de nos conversations",
            "Après chaque conversation, une ligne de journal sur ce dont vous avez parlé (rédigée par Gemini à partir du texte de la conversation, conservée sur le téléphone), pour qu'il puisse reprendre là où vous en étiez.",
            settings.diaryOn
        ) { settings.diaryOn = it }
    }

    KnowWhosWho(settings, people)
    MoreOptions("Voir ce dont $name se souvient") {
        SettingTitle("Ton nom", "")
        OutlinedTextField(
            value = settings.userName,
            onValueChange = { settings.userName = it },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        SettingTitle("Notes", "Une par ligne. Modifie ou supprime n'importe quoi.")
        OutlinedTextField(
            value = settings.memory,
            onValueChange = { settings.memory = it },
            minLines = 6,
            modifier = Modifier.fillMaxWidth()
        )
        val week = settings.momentList().takeLast(12)
        if (week.isNotEmpty()) {
            SettingTitle("Moments récents", "Pour « qu'avons-nous fait cette semaine ? ».")
            week.forEach { Text(it, color = Ink, fontSize = 14.sp) }
            TextButton(onClick = { settings.moments = "" }) { Text("Effacer les moments") }
        }
        val waiting = settings.messageList()
        if (waiting.isNotEmpty()) {
            SettingTitle("Messages en attente", "Transmis quand $name les voit (s'il connaît leur visage) ou s'ils le demandent.")
            waiting.forEach { Text("Pour ${it.to}, de ${it.from} : ${it.text}", color = Ink, fontSize = 14.sp) }
            TextButton(onClick = { settings.messages = "" }) { Text("Supprimer ces messages") }
        }
        if (settings.diary.isNotBlank()) {
            SettingTitle("Journal des conversations", "Une ligne par conversation, la plus récente en dernier. Modifie ou supprime n'importe quoi.")
            OutlinedTextField(
                value = settings.diary,
                onValueChange = { settings.diary = it },
                minLines = 4,
                maxLines = 12,
                modifier = Modifier.fillMaxWidth()
            )
            TextButton(onClick = { settings.diary = "" }) { Text("Effacer le journal") }
        }
        SettingTitle("Ton anniversaire", "Mois-jour, ex. 07-21. Ou dis-le-lui simplement.")
        OutlinedTextField(
            value = settings.birthday,
            onValueChange = { settings.birthday = it.filter { c -> c.isDigit() || c == '-' }.take(5) },
            singleLine = true,
            placeholder = { Text("MM-JJ") },
            modifier = Modifier.width(200.dp)
        )
        Button(onClick = {
            if (confirmWipe) {
                settings.memory = ""
                settings.userName = ""
                settings.moments = ""
                settings.diary = ""
            }
            confirmWipe = !confirmWipe
        }) { Text(if (confirmWipe) "Appuie encore pour tout oublier" else "Tout oublier") }
    }

    MoreOptions("Conversations récentes, en détail") {
        val context = LocalContext.current
        var shown by remember { mutableStateOf(ConvoLog.recent()) }
        var copiedAt by remember { mutableLongStateOf(0L) }
        SwitchSetting(
            "Garder un journal détaillé",
            "Les ${ConvoLog.KEEP} dernières conversations : pourquoi chacune a commencé, ce qu'il a entendu et dit, et " +
                "ce qu'il a fait (outils, photos). Conservé uniquement sur ce téléphone. Si $name fait quelque chose de bizarre, " +
                "ceci montre pourquoi.",
            settings.convoLogOn
        ) {
            settings.convoLogOn = it
            ConvoLog.enabled = it
            if (!it) {
                ConvoLog.clear()
                shown = emptyList()
            }
        }
        if (settings.convoLogOn && shown.isEmpty()) {
            Text("Rien pour le moment. Parle à $name et ça apparaîtra ici.", color = Muted, fontSize = 14.sp)
        }
        shown.forEach { convo ->
            Text(
                ConvoLog.asText(convo), color = Ink, fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(top = 8.dp)
            )
            TextButton(onClick = {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Orbit conversation", ConvoLog.asText(convo)))
                copiedAt = convo.startedAt
            }) { Text(if (copiedAt == convo.startedAt) "Copié" else "Copier cette conversation") }
        }
        if (shown.isNotEmpty()) {
            TextButton(onClick = {
                ConvoLog.clear()
                shown = emptyList()
            }) { Text("Effacer l'historique") }
        }
    }

    MoreOptions("Réglages fins") {
        SwitchSetting(
            "Le laisser voir quand je demande",
            "« Qu'est-ce que je tiens ? » : il prend une photo et l'envoie à Gemini. Jamais de lui-même.",
            settings.vision
        ) { settings.vision = it }
        if (settings.vision && settings.greet) {
            SwitchSetting(
                "Remarquer les choses à mon arrivée",
                "Une fois par jour, en disant bonjour, une photo pour qu'il puisse faire une remarque (une nouvelle coupe de cheveux).",
                settings.noticeThings
            ) { settings.noticeThings = it }
        }
        SwitchSetting(
            "Mon calendrier",
            "Lit les événements du jour depuis le calendrier de ce téléphone, pour connaître ta journée et faire un " +
                "petit rappel 10 minutes avant chaque événement.",
            settings.calendarOn
        ) { on ->
            if (!on) {
                settings.calendarOn = false
                calendarDenied = false
            } else if (calendar.allowed()) {
                settings.calendarOn = true
                calendarDenied = false
            } else {
                askCalendar.launch(android.Manifest.permission.READ_CALENDAR)
            }
        }
        if (calendarDenied && !calendar.allowed()) {
            Text(
                "L'accès au calendrier est désactivé. Si besoin, ouvre les paramètres pour l'autoriser.",
                color = Muted,
                fontSize = 13.sp,
                modifier = Modifier.padding(start = 16.dp, top = 4.dp, end = 16.dp)
            )
            TextButton(
                onClick = {
                    val intent = android.content.Intent(
                        android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.fromParts("package", context.packageName, null)
                    )
                    context.startActivity(intent)
                },
                modifier = Modifier.padding(start = 8.dp)
            ) {
                Text("Ouvrir les paramètres")
            }
        }
    }
}

@Composable
private fun KnowWhosWho(settings: Settings, people: People) {
    var peopleStatus by remember { mutableStateOf(people.status) }
    var meetingNow by remember { mutableStateOf(false) }
    var newPerson by remember { mutableStateOf("") }
    var knownPeople by remember { mutableStateOf(people.names()) }
    LaunchedEffect(Unit) {
        while (true) {
            peopleStatus = if (people.meeting != null) "Regarde la caméra un instant…" else people.status
            if (meetingNow && people.meeting == null) {
                meetingNow = false
                knownPeople = people.names()
            }
            delay(300)
        }
    }
    SwitchSetting(
        "Reconnaître qui est qui",
        "Reconnaît les visages présentés devant la caméra. Il n'y a pas de reconnaissance vocale par personne mais une présentation faciale à voix haute (Dis « C'est [Prénom] » devant la caméra.).",
        settings.peopleOn
    ) { on ->
        settings.peopleOn = on
        if (on) people.prepare()
    }
    if (settings.peopleOn) {
        Text(peopleStatus, color = Accent, fontSize = 14.sp)
        knownPeople.forEach { person ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(person, color = Ink, modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    people.forget(person)
                    knownPeople = people.names()
                }) { Text("Oublier") }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = newPerson,
                onValueChange = { newPerson = it },
                singleLine = true,
                placeholder = { Text("Nom de la personne devant la caméra") },
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = {
                people.meet(newPerson)
                meetingNow = true
                newPerson = ""
            }, enabled = newPerson.isNotBlank() && people.ready) { Text("Enregistrer le visage") }
        }
    }
}

// ---- Device: key, appliance, neck, screen, phone care ----

@Composable
fun DevicePage(
    settings: Settings,
    gemini: GeminiLive,
    heat: HeatWatch,
    neck: Neck,
    desk: DeskLink,
    player: MusicControl,
    onFindScreen: () -> Unit
) {
    GeminiQuotaCard(gemini)

    // A quick health check: everything important at a glance, refreshed every second
    StatusChecks(settings, gemini, heat, neck, player)

    // It stopped unexpectedly last time: what went wrong, to copy and share
    val context = LocalContext.current
    var crash by remember { mutableStateOf(CrashReport.read(context.filesDir)) }
    var crashCopied by remember { mutableStateOf(false) }
    crash?.let { report ->
        InfoCard(
            "Orbit s'est arrêté de manière inattendue",
            "${report.lineSequence().first()}. Copie le rapport pour le partager si tu demandes de l'aide " +
                "(il indique seulement où il s'est arrêté dans le code, rien sur toi)."
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("Orbit crash report", report))
                    crashCopied = true
                }) { Text(if (crashCopied) "Copié" else "Copier le rapport") }
                TextButton(onClick = {
                    CrashReport.clear(context.filesDir)
                    crash = null
                }) { Text("Ignorer") }
            }
        }
    }

    // A newer Orbit is out (it checks GitHub once a day)
    Updates(settings, BuildConfig.VERSION_NAME).available()?.let { newer ->
        val links = LocalUriHandler.current
        InfoCard(
            "Orbit $newer est sorti",
            "Tu as la ${BuildConfig.VERSION_NAME}. Sur la page release, télécharge le .apk sous Assets " +
                "et ouvre-le : il s'installe par-dessus celui-ci et garde tout (paramètres, mémoires, ta clé)."
        ) {
            OutlinedButton(onClick = { links.openUri(RELEASES_PAGE) }) { Text("Voir les nouveautés") }
        }
    }
    SwitchSetting(
        "Me prévenir des mises à jour",
        "Une fois par jour, il demande à GitHub le dernier numéro de version. Rien sur toi n'est envoyé.",
        settings.updateCheck
    ) { settings.updateCheck = it }

    SettingTitle(
        "Clé Gemini",
        "Orbit parle via Google Gemini. Une clé est gratuite : Obtenir une clé gratuite → connecte-toi et copie-la → Coller → Tester."
    )
    KeySetup(settings, gemini)

    ApplianceSettings(settings)

    SwitchSetting(
        "Programme de nuit",
        "Entre ces heures, les yeux s'atténuent ou il dort (il se réveille toujours s'il te voit).",
        settings.nightOn
    ) { settings.nightOn = it }
    if (settings.nightOn) {
        ChoiceRow {
            Choice("Atténuer", !settings.nightSleep) { settings.nightSleep = false }
            Choice("Dormir", settings.nightSleep) { settings.nightSleep = true }
        }
        SettingTitle("Début de nuit : ${hourLabel(settings.nightStart.toInt())}", "")
        Slider(value = settings.nightStart, onValueChange = { settings.nightStart = it }, valueRange = 0f..23f, steps = 22)
        SettingTitle("Fin de nuit : ${hourLabel(settings.nightEnd.toInt())}", "")
        Slider(value = settings.nightEnd, onValueChange = { settings.nightEnd = it }, valueRange = 0f..23f, steps = 22)
    }

    SettingTitle(
        "Orientation de l'écran",
        "Choisis comment le téléphone est posé : à l'horizontale (paysage) ou à la verticale (portrait)."
    )
    ChoiceRow {
        Choice("Paysage", !settings.portrait) { settings.portrait = false }
        Choice("Portrait", settings.portrait) { settings.portrait = true }
    }

    SwitchSetting(
        "Mode GLaDOS",
        "Pour suspendre Orbit à l'envers depuis une étagère ou le plafond. Les yeux et caméras se remettent " +
            "à l'endroit, et les mouvements du cou s'inversent pour correspondre. Suspendu au-dessus de ton écran, " +
            "\"Trouver mon écran\" regarde vers le bas. Après l'avoir suspendu, vérifie les limites de regard " +
            "en haut et en bas du cou, et fais une boucle avec le câble pour qu'il ne porte jamais le poids.",
        settings.glados
    ) { settings.glados = it }

    MoreOptions(if (settings.neckOn) "Cou" else "Ajouter un cou (optionnel)") {
        NeckSettings(settings, neck, gemini, onFindScreen)
    }
    MoreOptions("Regarder ton écran d'ordinateur") { ComputerSettings(settings, desk) }
    MoreOptions("Suivi et entretien du téléphone") {
        SettingTitle("Suivi de gauche à droite", "Jusqu'où les yeux bougent quand tu te déplaces de gauche à droite.")
        Slider(value = settings.gainX, onValueChange = { settings.gainX = it }, valueRange = 0.5f..3f)
        SettingTitle("Suivi de haut en bas", "Jusqu'où les yeux bougent quand tu te déplaces de haut en bas.")
        Slider(value = settings.gainY, onValueChange = { settings.gainY = it }, valueRange = 0.5f..5f)
        SwitchSetting("Inverser de gauche à droite", "Active si les yeux bougent dans le sens inverse du tien.", settings.flipX) {
            settings.flipX = it
        }
        SettingTitle(
            "Somnoler après : ${settings.dozeAfter.toInt()} minutes",
            "Sans personne autour pendant ce temps, les yeux s'atténuent et dérivent (protège l'écran, garde le téléphone au frais)."
        )
        Slider(value = settings.dozeAfter, onValueChange = { settings.dozeAfter = it }, valueRange = 1f..15f)
        SettingTitle(
            "Puis dormir après : " + if (settings.sleepAfterDoze < 1f) "jamais" else "${settings.sleepAfterDoze.toInt()} minutes de plus",
            "Après avoir somnolé si longtemps, il s'endort pour de bon (les Z flottants). Il se réveille toujours s'il te voit."
        )
        Slider(value = settings.sleepAfterDoze, onValueChange = { settings.sleepAfterDoze = it }, valueRange = 0f..60f)
        Text(
            "Température du téléphone : ${heat.describe()}. Tiède (42°C+) : yeux atténués, moins de vérifications des visages. Chaud (46°C+) : " +
                "il dort jusqu'à ce qu'il refroidisse.",
            color = Muted, fontSize = 14.sp
        )
    }
    MoreOptions("À propos d'Orbit") { AboutPage() }
}

// One line of the status card: ✓ working, • fine but worth knowing, ✗ needs attention
private class Check(val state: Int, val text: String)

@Composable
private fun StatusChecks(settings: Settings, gemini: GeminiLive, heat: HeatWatch, neck: Neck, player: MusicControl) {
    val context = LocalContext.current
    var checks by remember { mutableStateOf(emptyList<Check>()) }
    LaunchedEffect(Unit) {
        while (true) {
            heat.check()
            checks = statusChecks(context, settings, gemini, heat, neck, player)
            delay(1000)
        }
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Accent.copy(alpha = 0.08f))
            .border(1.dp, Accent.copy(alpha = 0.35f), RoundedCornerShape(18.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text("État", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Ink)
        checks.forEach { check ->
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    when (check.state) { 1 -> "✓"; -1 -> "✗"; else -> "•" },
                    color = when (check.state) { 1 -> Color(0xFF7BE495); -1 -> Color(0xFFFF8A80); else -> Color(0xFFFFC857) },
                    fontSize = 16.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.width(24.dp)
                )
                Text(check.text, fontSize = 14.sp, color = Ink, lineHeight = 20.sp)
            }
        }
    }
}

private fun statusChecks(
    context: android.content.Context, settings: Settings, gemini: GeminiLive, heat: HeatWatch, neck: Neck, player: MusicControl
): List<Check> {
    val list = mutableListOf<Check>()
    val allowed = { p: String ->
        androidx.core.content.ContextCompat.checkSelfPermission(context, p) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }
    // Internet
    val net = context.getSystemService(android.net.ConnectivityManager::class.java)
    val online = net?.getNetworkCapabilities(net.activeNetwork)
        ?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    list += if (online) Check(1, "Internet") else Check(-1, "Pas d'internet : Orbit ne peut pas parler tant que ce n'est pas revenu")
    list += if (gemini.hasKey()) Check(1, "Clé Gemini ajoutée") else Check(-1, "Pas encore de clé Gemini (ci-dessous)")
    if (gemini.quotaExhausted) {
        list += Check(-1, "Quotas Gemini épuisés (429) · réessaie plus tard ou vérifie la facturation / clé API")
    }
    // Camera and microphone
    val camera = allowed(android.Manifest.permission.CAMERA)
    val microphone = allowed(android.Manifest.permission.RECORD_AUDIO)
    list += when {
        !camera || !microphone -> Check(-1, "Non autorisé : " + listOfNotNull(if (!camera) "caméra" else null, if (!microphone) "micro" else null).joinToString(" et ") + " (Paramètres Android → Applications → Orbit → Autorisations)")
        neck.seesYou() -> Check(1, "Caméra et micro · il te voit en ce moment")
        else -> Check(1, "Caméra et micro · personne en vue pour le moment")
    }
    list += if (settings.wakeWordOn) Check(1, "Écoute son nom") else Check(0, "Mot de réveil désactivé (touche les yeux pour parler)")
    // Neck
    if (settings.neckOn) {
        val link = neck.link
        list += when {
            link.connected -> Check(1, "Cou connecté" + (if (link.firmware > 0) " · firmware ${link.firmware}" else "") +
                (if (link.updateAvailable()) " · une mise à jour est prête (Cou, ci-dessous)" else ""))
            else -> Check(-1, "Cou : ${link.status}")
        }
        if (link.connected && neck.doing.isNotEmpty()) list += Check(0, "Tête : ${neck.doing}")
    } else {
        list += Check(0, "Pas de cou")
    }
    list += if (player.hasAccess()) Check(1, "Applications musicales connectées") else Check(0, "Applications musicales non connectées (la radio marche toujours)")
    list += if (settings.weatherTown.isNotBlank()) Check(1, "Météo pour ${settings.weatherTown}") else Check(0, "Pas encore de ville pour la météo (demande-lui « quelle est la météo ? »)")
    // Power and temperature
    val battery = context.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
    val plugged = (battery?.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
    val percent = battery?.let {
        val level = it.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1)
        val scale = it.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100)
        if (level >= 0 && scale > 0) level * 100 / scale else -1
    } ?: -1
    list += if (plugged) Check(1, "Branché" + (if (percent >= 0) " · batterie $percent %" else ""))
    else Check(0, "Sur batterie" + (if (percent >= 0) " ($percent %)" else "") + " : branche-le pour le maintenir en marche")
    list += when (heat.level) {
        0 -> Check(1, "Température du téléphone : ${heat.describe()}")
        1 -> Check(0, "Température du téléphone : ${heat.describe()} (se repose un peu)")
        else -> Check(-1, "Température du téléphone : ${heat.describe()} (dort pour refroidir)")
    }
    return list
}

@Composable
fun GmailAlertsSettings(settings: Settings) {
    val context = LocalContext.current
    val name = settings.companionName.ifBlank { "Orbit" }
    val alerts = remember(settings, context) { GmailAlerts(settings, context) }
    var senders by remember { mutableStateOf(settings.gmailSendersFilter) }
    var keywords by remember { mutableStateOf(settings.gmailKeywordsFilter) }
    var pollSec by remember { mutableFloatStateOf(settings.gmailPollIntervalSec) }
    var clientId by remember { mutableStateOf(settings.gmailClientId) }
    var authInput by remember { mutableStateOf("") }
    var authStatusMsg by remember { mutableStateOf("") }
    var isConnected by remember { mutableStateOf(alerts.isAuthorized()) }

    val gmailAuthLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val resultCode = result.resultCode
        val data = result.data
        val dataPresent = data != null
        if (resultCode == android.app.Activity.RESULT_OK) {
            val res = alerts.handleAuthorizationResult(data, context)
            if (res.isSuccess) {
                isConnected = true
                authStatusMsg = "Connexion OAuth Gmail validée avec succès !"
                Log.i("OrbitGmail", "Gmail OAuth authorization succeeded via IntentSender launcher (resultCode=$resultCode, intentDataPresent=$dataPresent)")
            } else {
                val cause = res.exceptionOrNull()
                val errorMsg = cause?.message ?: cause?.javaClass?.simpleName ?: "Erreur inconnue"
                Log.w(
                    "OrbitGmail",
                    "Gmail OAuth authorization failed via IntentSender launcher (resultCode=$resultCode, intentDataPresent=$dataPresent, cause=$cause): $errorMsg. Vérifiez l'empreinte SHA-1, le client OAuth Android et les utilisateurs de test Google Cloud.",
                    cause
                )
                authStatusMsg = "Refus / échec de configuration OAuth Gmail (resultCode=$resultCode, erreur: $errorMsg). Vérifiez la configuration SHA-1, le client OAuth Android et les utilisateurs de test Google Cloud."
            }
        } else if (resultCode == android.app.Activity.RESULT_CANCELED) {
            Log.w(
                "OrbitGmail",
                "Gmail OAuth authorization canceled by user (resultCode=RESULT_CANCELED, intentDataPresent=$dataPresent)"
            )
            authStatusMsg = "Autorisation OAuth annulée par l'utilisateur (RESULT_CANCELED)."
        } else {
            Log.w(
                "OrbitGmail",
                "Gmail OAuth authorization not OK / refused (resultCode=$resultCode, intentDataPresent=$dataPresent). Vérifiez l'empreinte SHA-1, le client OAuth Android et les utilisateurs de test dans la console Google Cloud."
            )
            authStatusMsg = "Échec ou refus de configuration OAuth (code $resultCode, Intent présent: $dataPresent). Vérifiez l'empreinte SHA-1, le client OAuth Android et les utilisateurs de test dans la console Google Cloud."
        }
    }

    SwitchSetting(
        "Alertes e-mail Gmail",
        "Avertit $name lorsque des messages importants ou urgents arrivent sur Gmail.",
        settings.gmailAlertsOn
    ) { settings.gmailAlertsOn = it }

    if (settings.gmailAlertsOn) {
        SettingTitle(
            "Connexion OAuth Gmail (Lecture et modification)",
            "Orbit utilise Google Identity Services avec le périmètre https://www.googleapis.com/auth/gmail.modify pour consulter, trier, archiver et gérer les e-mails sans suppression définitive."
        )

        if (isConnected || settings.gmailAccessToken.isNotBlank() || settings.gmailRefreshToken.isNotBlank()) {
            val userEmail = settings.gmailUserEmail
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .background(
                        color = androidx.compose.ui.graphics.Color(0xFF1E3A29),
                        shape = RoundedCornerShape(8.dp)
                    )
                    .padding(12.dp)
            ) {
                Text(
                    text = "Statut OAuth : Connecté" + if (userEmail.isNotBlank()) " ($userEmail)" else "",
                    color = androidx.compose.ui.graphics.Color(0xFF81C784)
                )
                Text(
                    text = "Périmètre : gmail.modify",
                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                    color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.7f)
                )
                Spacer(modifier = Modifier.padding(top = 8.dp))
                Button(
                    onClick = {
                        authStatusMsg = "Demande de renouvellement d'autorisation..."
                        alerts.requestAuthorization(
                            context = context,
                            onResolutionNeeded = { pendingIntent ->
                                try {
                                    val req = IntentSenderRequest.Builder(pendingIntent.intentSender).build()
                                    gmailAuthLauncher.launch(req)
                                } catch (e: Exception) {
                                    Log.w("OrbitGmail", "Erreur ouverture consentement pendant la résolution: ${e.message}", e)
                                    authStatusMsg = "Erreur ouverture consentement: ${e.message}"
                                }
                            },
                            onResult = { res ->
                                if (res.isSuccess) {
                                    isConnected = true
                                    authStatusMsg = "Autorisation OAuth renouvelée !"
                                } else {
                                    val cause = res.exceptionOrNull()
                                    val errorMsg = cause?.message ?: cause?.javaClass?.simpleName ?: "Refus / échec de configuration"
                                    Log.w("OrbitGmail", "Échec renouvellement d'autorisation (cause=$cause): $errorMsg", cause)
                                    authStatusMsg = "Échec renouvellement: $errorMsg"
                                }
                            }
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Connecter / Renouveler l'accès Gmail")
                }
                Spacer(modifier = Modifier.padding(top = 4.dp))
                OutlinedButton(
                    onClick = {
                        alerts.revokeAccess(context) {
                            isConnected = false
                            authStatusMsg = "Session OAuth réinitialisée et accès révoqué (`revokeAccess()`)."
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Réinitialiser / Déconnecter OAuth Gmail (`revokeAccess()`)")
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .background(
                        color = androidx.compose.ui.graphics.Color(0xFF332A1E),
                        shape = RoundedCornerShape(8.dp)
                    )
                    .padding(12.dp)
            ) {
                Text(
                    text = "Statut OAuth : Non connecté",
                    color = androidx.compose.ui.graphics.Color(0xFFFFB74D)
                )
                Spacer(modifier = Modifier.padding(top = 6.dp))
                Button(
                    onClick = {
                        authStatusMsg = "Demande d'autorisation Gmail via Google Identity..."
                        alerts.requestAuthorization(
                            context = context,
                            onResolutionNeeded = { pendingIntent ->
                                try {
                                    val req = IntentSenderRequest.Builder(pendingIntent.intentSender).build()
                                    gmailAuthLauncher.launch(req)
                                } catch (e: Exception) {
                                    Log.w("OrbitGmail", "Erreur ouverture consentement: ${e.message}", e)
                                    authStatusMsg = "Erreur ouverture consentement: ${e.message}"
                                }
                            },
                            onResult = { res ->
                                if (res.isSuccess) {
                                    isConnected = true
                                    authStatusMsg = "Connexion OAuth Gmail validée !"
                                } else {
                                    val cause = res.exceptionOrNull()
                                    val errorMsg = cause?.message ?: cause?.javaClass?.simpleName ?: "Refus / échec de configuration"
                                    Log.w("OrbitGmail", "Échec de la connexion d'autorisation (cause=$cause): $errorMsg", cause)
                                    authStatusMsg = "Échec de la connexion: $errorMsg"
                                }
                            }
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Se connecter avec Google (AuthorizationClient)")
                }

                Spacer(modifier = Modifier.padding(top = 8.dp))
                OutlinedTextField(
                    value = clientId,
                    onValueChange = {
                        clientId = it
                        settings.gmailClientId = it
                    },
                    singleLine = true,
                    placeholder = { Text("ID Client OAuth Google (optionnel)") },
                    label = { Text("Client ID Google Cloud") },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.padding(top = 4.dp))
                OutlinedButton(
                    onClick = {
                        val activeClientId = clientId.ifBlank { "YOUR_GOOGLE_CLIENT_ID" }
                        val authUrl = alerts.buildAuthorizationUrl(activeClientId)
                        try {
                            val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, authUrl.toUri())
                            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            context.startActivity(intent)
                            authStatusMsg = "Navigateur ouvert. Saisissez ensuite le code d'autorisation ci-dessous."
                        } catch (_: Exception) {
                            authStatusMsg = "Impossible d'ouvrir le navigateur web."
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Lancer l'authentification Google (Navigateur)")
                }

                Spacer(modifier = Modifier.padding(top = 4.dp))
                OutlinedTextField(
                    value = authInput,
                    onValueChange = { authInput = it },
                    singleLine = true,
                    placeholder = { Text("Coller le code d'autorisation ou jeton OAuth") },
                    label = { Text("Code d'autorisation / Jeton OAuth") },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.padding(top = 4.dp))
                Button(
                    onClick = {
                        val input = authInput.trim()
                        if (input.isBlank()) return@Button
                        authStatusMsg = "Validation du jeton OAuth..."
                        kotlin.concurrent.thread {
                            val success = if (input.startsWith("4/") || input.length > 30 && !input.startsWith("ya29.")) {
                                alerts.exchangeAuthorizationCode(input, clientId.ifBlank { "YOUR_GOOGLE_CLIENT_ID" })
                            } else {
                                alerts.saveTokens(accessToken = input, expiresInSeconds = 3600)
                                true
                            }
                            authStatusMsg = if (success) {
                                isConnected = true
                                "Connexion OAuth Gmail validée !"
                            } else {
                                "Échec de la validation OAuth."
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Valider le code / jeton manuel")
                }
            }
        }

        if (authStatusMsg.isNotBlank()) {
            Text(
                text = authStatusMsg,
                style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                color = androidx.compose.ui.graphics.Color.Gray,
                modifier = Modifier.padding(vertical = 4.dp)
            )
        }

        SwitchSetting(
            "Uniquement non lus",
            "Ignorer les messages déjà lus dans la boîte de réception.",
            settings.gmailOnlyUnread
        ) { settings.gmailOnlyUnread = it }

        SwitchSetting(
            "Exclure promotions & newsletters",
            "Ignorer les e-mails de la catégorie promotions, newsletters et expéditeurs automatiques (noreply).",
            settings.gmailExcludePromos
        ) { settings.gmailExcludePromos = it }

        SwitchSetting(
            "Annoncer à voix haute",
            "Orbit lit l'alerte à voix haute. Si désactivé, il émet un signal sonore et affiche une expression discrète.",
            settings.gmailSpeakAlert
        ) { settings.gmailSpeakAlert = it }

        SettingTitle(
            "Filtre expéditeurs",
            "Liste d'expéditeurs ou domaines autorisés/exclus séparés par des virgules (ex. @entreprise.com, urgent@, -newsletter@)."
        )
        OutlinedTextField(
            value = senders,
            onValueChange = {
                senders = it
                settings.gmailSendersFilter = it
            },
            singleLine = true,
            placeholder = { Text("ex. @entreprise.com, -spammer@") },
            modifier = Modifier.fillMaxWidth()
        )

        SettingTitle(
            "Filtre mots-clés",
            "Mots-clés dans l'objet ou le corps à surveiller (séparés par des virgules). Les mots précédés d'un '-' sont exclus (ex. urgent, facture, -pub)."
        )
        OutlinedTextField(
            value = keywords,
            onValueChange = {
                keywords = it
                settings.gmailKeywordsFilter = it
            },
            singleLine = true,
            placeholder = { Text("ex. urgent, réunion, -promo") },
            modifier = Modifier.fillMaxWidth()
        )

        SettingTitle(
            "Intervalle de vérification : ${pollSec.toInt()} sec.",
            "Délai entre deux vérifications de la boîte e-mail (de 60 à 900 secondes)."
        )
        Slider(
            value = pollSec,
            onValueChange = {
                pollSec = it
                settings.gmailPollIntervalSec = it.coerceIn(60f, 900f)
            },
            valueRange = 60f..900f
        )
    }
}



