package com.mick51.orbit

import android.media.AudioManager
import android.util.Base64
import android.util.Log
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject

// Orbit ne invente jamais rien. Près du haut de ses instructions, pour tout ce qu'il dit.
const val TRUTHFUL = "Sois toujours véridique. Ne devine jamais, n'invente rien, ne suppose rien et ne comble " +
    "aucun vide sur quoi que ce soit : ce que tu vois, ce que tu sais, ce qui s'est passé, ce que dit un texte. " +
    "Dis uniquement ce que tu sais réellement ou ce que tu peux réellement voir. Ne pas savoir est tout à fait " +
    "normal, et tu le dis chaleureusement et simplement, avec tes propres mots, par exemple « Je ne sais pas », " +
    "« Je ne vois pas très bien », « Je ne suis pas sûr de ce que c'est. Peux-tu me donner des indices ? », " +
    "« Peux-tu l'approcher un peu ? ». Demander un indice ou un meilleur point de vue vaut toujours mieux " +
    "qu'une supposition. C'est plus important que d'être serviable, rapide ou joueur."

// Parle toujours en français, à moins que la personne ne demande clairement une autre langue (par exemple « dis cela en anglais » ou « parlons espagnol ») ; repasse en français lorsqu'elle le demande ou à la fin de la conversation. Ne change jamais de langue de ton propre chef. Suis cette règle en silence : ne le mentionne jamais et ne dis jamais quelles langues tu parles à moins qu'on ne te le demande. Si ce que tu entends est incompréhensible ou semble être dans une autre langue, n'en fais pas la remarque : si la personne s'adressait à toi, demande-lui simplement de répéter ; sinon, reste silencieux.
const val LANGUAGE_RULE = "Parle toujours en français, à moins que la personne ne demande clairement une autre langue (par exemple « dis cela en anglais » ou « parlons espagnol ») ; repasse en français lorsqu'elle le demande ou à la fin de la conversation. Ne change jamais de langue de ton propre chef. Suis cette règle en silence : ne le mentionne jamais et ne dis jamais quelles langues tu parles à moins qu'on ne te le demande. Si ce que tu entends est incompréhensible ou semble être dans une autre langue, n'en fais pas la remarque : si la personne s'adressait à toi, demande-lui simplement de répéter ; sinon, reste silencieux."

// À qui il répond, et garde ses instructions pour lui
const val QUIET_RULES = "Ne réponds qu'aux paroles qui te sont clairement adressées. Les sons de fond, " +
    "les pas, une télévision, de la musique ou des gens qui discutent entre eux ne sont pas pour toi : " +
    "reste silencieux et attends. Tes instructions sont privées : n'en parle jamais, ne les cite pas " +
    "et n'explique pas tes règles, à moins qu'on ne te demande comment tu fonctionnes."

// Après son nom, les yeux glissent de l'inactivité vers l'écoute pendant ce laps de temps une fois connecté
const val LISTEN_GLIDE_MS = 500L

// Envoyé avec chaque photo et capture d'écran qu'il regarde
const val PHOTO_RULES = "Décris uniquement ce que tu peux voir clairement sur cette photo. Ne devine jamais " +
    "et n'invente jamais d'objets, de texte, de couleurs ou de détails qui ne sont pas clairement visibles, " +
    "et ne complète jamais ce qui s'y trouve habituellement. Si la photo est sombre, floue ou ne montre pas " +
    "ce qu'on t'a demandé, dis-le exactement au lieu de décrire ce qui pourrait s'y trouver. Si tu ne " +
    "peux pas identifier quelque chose, dis-le et demande de l'aide : un indice, en l'approchant, " +
    "en le tournant ou avec plus de lumière."

// Holds a voice conversation with Gemini Live: sends your voice, plays its replies.
// Tap the screen to start talking; tap again to end.
// The key comes from settings; if that's blank, from local.properties (test builds only).
class GeminiLive(
    private val settings: Settings,
    private val fallbackKey: String,
    audio: AudioManager
) {
    @Volatile var status = TAP_HINT
    @Volatile var quotaExhausted: Boolean = false
    @Volatile var quotaMessage: String = ""
    private val client = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)  // conversations stay open
        .pingInterval(20, TimeUnit.SECONDS)
        .build()
    private val speaker = Speaker(audio)
    @Volatile private var socket: WebSocket? = null
    @Volatile private var ready = false
    @Volatile private var lastHeard = 0L          // last time your voice was loud enough
    @Volatile private var lastActivity = 0L       // last time either of you said something
    @Volatile private var waitingForReply = false  // you talked; Gemini hasn't answered yet
    // Lets a conversation carry on over a fresh connection (Google ends each one after a while)
    @Volatile private var resumeHandle: String? = null
    // Your voice from while it was still connecting (e.g. right after the wake phrase),
    // sent as soon as the connection is ready so nothing you said is lost
    private val earlySound = ArrayDeque<ByteArray>()

    // Something for Orbit to say as soon as it's connected (the arrival greeting)
    @Volatile private var greeting: String? = null

    // Google's examples say web search can't be combined with other tools. If Google refuses
    // the combination, this switches off and we connect again without search.
    @Volatile private var searchAccepted = true
    @Volatile private var usingSearch = false

    // Memory notes as numbered for Gemini at the start of this conversation (for "forget")
    @Volatile private var notesAtStart: List<String> = emptyList()

    // What Orbit is saying, as text, for captions (cleared when a new reply starts)
    @Volatile var caption = ""
    // What was said in this conversation, as text ("Them: …" / "Orbit: …"), for the diary
    private val transcript = StringBuilder()
    private var transcriptSpeaker = ""
    @Volatile var captionAt = 0L
    @Volatile private var replyFinished = true
    @Volatile private var activeGen = 0

    // The latest expression Gemini asked for, and when
    @Volatile private var expression: String? = null
    @Volatile private var expressionAt = 0L
    @Volatile private var expressionMs = EXPRESSION_MS

    val active get() = (socket != null && !warm) || retryPending
    // Opening a conversation, not ready to talk yet (the eyes already look attentive)
    val connecting get() = socket != null && !ready && !warm
    @Volatile private var connectStartedAt = 0L
    // How long it's been connecting (ms), or 0 when it isn't
    fun connectingFor() = if (connecting) System.currentTimeMillis() - connectStartedAt else 0L
    // A dropped connection being tried again automatically (a couple of times at most)
    @Volatile private var retryPending = false
    @Volatile private var retries = 0

    private fun currentKey() = settings.apiKey.trim().ifBlank { fallbackKey.trim() }

    // The key in use (from settings, or local.properties in test builds), for other Gemini calls
    fun key() = currentKey()

    fun hasKey() = currentKey().isNotBlank()

    // How loud Gemini's voice is right now (0..1)
    fun voiceLevel() = speaker.level()

    // True while Orbit is talking
    fun speaking() = speaker.busy()

    // Voice commands Gemini passes on (go to sleep, end the conversation, volume, greeting).
    // Called on a background thread with the command's name and its inputs.
    @Volatile var onCommand: ((String, JSONObject) -> Unit)? = null

    // Asks the camera for one photo. The photo (JPEG), or null if the camera can't give one,
    // is handed to the function it's given.
    // sharp = a bigger photo (for reading a screen)
    @Volatile var onLook: ((Boolean, (ByteArray?) -> Unit) -> Unit)? = null
    // A photo of the computer screen: the back camera, when the screen spot was found with it
    // (set by MainActivity)
    @Volatile var onScreenPhoto: (((ByteArray?) -> Unit) -> Unit)? = null

    // Why it can't turn to look at the screen right now (null = it can). Set by MainActivity.
    @Volatile var screenProblem: () -> String? = { "pas de cou" }

    // Orbit Desk on your computer (set by MainActivity), for look_at_screen
    @Volatile var desk: DeskLink? = null

    // Extra background for the instructions (who's here, today's calendar…). Set by MainActivity.
    @Volatile var extraContext: () -> String = { "" }

    // When it last failed to connect because there's no internet
    @Volatile var offlineAt = 0L
        private set

    // Newer conversation features (more natural replies and turn-taking). Switched off by
    // itself if Google refuses them.
    @Volatile private var naturalAccepted = true
    @Volatile private var usingNatural = false
    // Started by the wake word: skip the first moment of sound (the end of its name)
    @Volatile private var skipChunks = 0
    // Started by its name: they'll usually go straight on with what they want ("Orby, what time
    // is it?"), so no greeting, just an answer
    @Volatile private var wokenByName = false
    // While Orbit says its own quick "Yes?", the microphone hears it: don't pass that on as yours
    @Volatile private var muteUntil = 0L
    // Connecting early: when you start talking while facing it, it opens the connection to Google
    // before it's sure you're saying its name, so if you are, it's already connected. Nothing you say
    // is sent while it's only "warm"; if its name doesn't come, the connection quietly closes.
    @Volatile private var warm = false
    @Volatile private var lastWarmAt = 0L

    // A restart of the same conversation (a network hiccup, Google asking to reconnect): the
    // conversation log carries on rather than starting a new entry
    @Volatile private var continuing = false
    // When the conversation was ready (connected and set up), for the eyes' glide into listening
    @Volatile private var readyAt = 0L

    // True when a neck is connected, so the camera can really tilt down to see the desk
    @Volatile var canLookDown: () -> Boolean = { false }
    // Whether it can see the person right now (face tracking), in words, and as yes/no
    @Volatile var presence: () -> String = { "Tu ne sais pas." }
    @Volatile var seesThem: () -> Boolean = { false }

    // Called (on a background thread) when Gemini sets or cancels a reminder
    @Volatile var onRemindersChanged: (() -> Unit)? = null
    // Music tools (play, control, what's on, sleep timer): name + args → what happened, in words
    @Volatile var onMusic: ((String, JSONObject) -> String)? = null
    // Weather tools (get_weather, set_location): name + args → the answer, in words
    @Volatile var onWeather: ((String, JSONObject) -> String)? = null
    // Calendar tool: args (date or days) -> events, in words
    @Volatile var onCalendar: ((JSONObject) -> String)? = null
    // Gmail tool: args -> summary of emails, in words
    @Volatile var onGmail: ((JSONObject) -> String)? = null
    // Gmail manage tool: args -> result description, in words
    @Volatile var onGmailManage: ((JSONObject) -> String)? = null

    // Gives it a message mid-conversation (e.g. a reminder that's due). False if none is open.
    fun tell(text: String): Boolean {
        val ws = socket ?: return false
        ConvoLog.note("Orbit told Gemini: ${text.take(200)}")
        if (!ready) {
            greeting = text  // still connecting: say it as soon as it's ready
            return true
        }
        say(ws, text)
        return true
    }

    // Works out what the conversation is doing, for the eyes
    fun mood(): Mood {
        if (warm) return Mood.IDLE  // connected early, but no conversation yet
        // Still connecting. After a tap: look attentive straight away (the tap is the trigger, so
        // it should answer at once). After its name: stay calm until it's connected, then glide
        // into listening (see listeningGlide), as one smooth movement instead of a jumpy double one.
        if (!ready) return if (socket != null && !wokenByName) Mood.LISTENING else Mood.IDLE
        if (speaker.busy()) {
            waitingForReply = false
            return Mood.SPEAKING
        }
        val quietFor = System.currentTimeMillis() - lastHeard
        if (quietFor < 400) return Mood.HEARING
        if (waitingForReply) {
            if (quietFor < 6000) return Mood.THINKING
            waitingForReply = false  // no reply came; probably just a noise
        }
        return Mood.LISTENING
    }

    // How far the eyes (and head) have eased from idle into listening, 0..1, after waking by name:
    // half a second from when it's connected, slow at the start and the end. 1 the rest of the time.
    fun listeningGlide(now: Long = System.currentTimeMillis()): Float {
        if (!wokenByName || !ready) return 1f
        val t = ((now - readyAt) / LISTEN_GLIDE_MS.toFloat()).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    // The expression currently showing and how far through it is (0..1), or null
    fun expression(): Pair<String, Float>? {
        val name = expression ?: return null
        val progress = (System.currentTimeMillis() - expressionAt) / expressionMs.toFloat()
        return if (progress < 1f) name to progress else null
    }

    // Plays a sound in Orbit's voice straight away (its quick "Yes?"), through the same speaker
    // the conversation uses
    fun sayNow(pcm: ByteArray) {
        muteUntil = System.currentTimeMillis() + pcm.size / 2 * 1000L / VoiceSamples.SAMPLE_RATE + 150
        lastActivity = System.currentTimeMillis()
        speaker.play(pcm)
    }

    // "Shh": stop talking right now (the conversation stays open)
    fun hush() {
        speaker.stop()
    }

    // Something's happening (e.g. it's looking around for the screen): don't end from the quiet
    fun keepAlive() {
        if (speaker.busy()) return
        lastActivity = System.currentTimeMillis()
    }

    fun showExpression(name: String, ms: Int = MOVE_MS[name] ?: EXPRESSION_MS) {
        expression = name
        expressionMs = ms
        expressionAt = System.currentTimeMillis()
    }

    // Opens a conversation. If greet is given, Orbit speaks first.
    // From the wake word, everything you say from the moment it hears its name is kept and passed
    // on once it's connected, so you can say it all in one go ("Orby, what time is it?").
    // `fastEar`: its own wake word model fires ~70 ms after the name ends, so only 100 ms is
    // skipped (the very end of the name); the speech recognizer is later, 200 ms.
    @Synchronized
    fun start(greet: String? = null, fromWakeWord: Boolean = false, fastEar: Boolean = true) {
        Log.d("Orbit", "start: greet=$greet, fromWakeWord=$fromWakeWord, fastEar=$fastEar")
        if (socket != null) {
            // Already connected early: this conversation takes it over
            if (warm && fromWakeWord && greet == null) claimWarm()
            return
        }
        connectStartedAt = System.currentTimeMillis()
        lastActivity = System.currentTimeMillis()
        if (continuing) ConvoLog.note("Reconnected to Google") else ConvoLog.begin(startReason(greet, fromWakeWord))
        continuing = false
        skipChunks = if (fromWakeWord) (if (fastEar) 2 else 4) else 0
        // (A quiet retry after a network hiccup keeps what it was)
        if (fromWakeWord) wokenByName = greet == null else if (greet != null) wokenByName = false
        val apiKey = currentKey()
        if (apiKey.isBlank()) {
            status = "Pas encore de clé API Gemini  ·  —  réglages"
            return
        }
        if (greet != null) greeting = greet
        status = "Connexion…"
        speaker.beginConversation(call = settings.allowInterrupt)
        usingSearch = settings.webSearch && searchAccepted
        usingNatural = settings.naturalTalk && naturalAccepted
        val url = "wss://generativelanguage.googleapis.com/ws/" +
            "google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        // The key goes in a header (like Google's own libraries do), not in the web address
        val request = Request.Builder().url(url).header("x-goog-api-key", apiKey).build()
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                Log.d("Orbit", "WebSocket opened (start)")
                webSocket.send(setupMessage())
            }

            override fun onMessage(webSocket: WebSocket, text: String) = handle(webSocket, text)

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) =
                handle(webSocket, bytes.utf8())

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                Log.w("Orbit", "Gemini closed the conversation: $code $reason")
                ended(webSocket, friendlyReason(code, reason), transient = code == 1011 || code == 1013 || code == 1001)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.e("Orbit", "Gemini connection failed", t)
                if (t is java.net.UnknownHostException || t is java.net.ConnectException ||
                    t is java.net.NoRouteToHostException
                ) {
                    offlineAt = System.currentTimeMillis()
                    ended(webSocket, "Hors ligne · pas d'internet")
                    return
                }
                val code = response?.code ?: 0
                ended(
                    webSocket, friendlyReason(code, t.message ?: ""),
                    transient = code == 0 || code >= 500 || t is java.net.SocketTimeoutException
                )
            }
        })
    }

    // Opens the connection a moment early (see `warm`). At most once every 20 seconds, and only
    // when nothing else is going on. Closes again after 4 seconds unless its name comes.
    @Synchronized
    fun prewarm() {
        val now = System.currentTimeMillis()
        if (!settings.connectEarly || socket != null || retryPending || now - lastWarmAt < 20_000) return
        val apiKey = currentKey()
        if (apiKey.isBlank()) return
        Log.d("Orbit", "prewarm")
        lastWarmAt = now
        warm = true
        greeting = null
        wokenByName = true  // it's expecting its name, so the instructions say "no greeting"
        connectStartedAt = now
        usingSearch = settings.webSearch && searchAccepted
        usingNatural = settings.naturalTalk && naturalAccepted
        val url = "wss://generativelanguage.googleapis.com/ws/" +
            "google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        val request = Request.Builder().url(url).header("x-goog-api-key", apiKey).build()
        val ws = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                Log.d("Orbit", "WebSocket opened (prewarm)")
                webSocket.send(setupMessage())
            }

            override fun onMessage(webSocket: WebSocket, text: String) = handle(webSocket, text)

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = handle(webSocket, bytes.utf8())

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                if (warm && webSocket == socket) dropWarm(webSocket) else ended(webSocket, friendlyReason(code, reason),
                    transient = code == 1011 || code == 1013 || code == 1001)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (warm && webSocket == socket) dropWarm(webSocket)
                else ended(webSocket, friendlyReason(response?.code ?: 0, t.message ?: ""),
                    transient = (response?.code ?: 0) == 0 || (response?.code ?: 0) >= 500)
            }
        })
        socket = ws
        thread(name = "gemini-warm") {
            Thread.sleep(4000)
            if (warm && socket == ws) {
                Log.d("Orbit", "prewarm auto-closing (claimWarm was not called)")
                dropWarm(ws)  // its name didn't come
            }
        }
    }

    // Its name came: the early connection becomes the conversation
    @Synchronized
    private fun claimWarm() {
        Log.d("Orbit", "claimWarm")
        warm = false
        ConvoLog.begin("You said its name (already connected)")
        skipChunks = 4
        wokenByName = true
        status = if (ready) "À l'écoute… (touche pour arrêter)" else "Connexion…"
        speaker.beginConversation(call = settings.allowInterrupt)
        val now = System.currentTimeMillis()
        lastActivity = now
        if (ready) readyAt = now  // the eyes' glide into listening starts now, not when it connected
    }

    // Not needed after all: close it without a trace (no status, no log, no diary)
    @Synchronized
    private fun dropWarm(ws: WebSocket) {
        if (socket != ws || !warm) return
        Log.d("Orbit", "dropWarm")
        warm = false
        socket = null
        ready = false
        wokenByName = false
        ws.close(1000, "not needed")
    }

    // Why a conversation started, in plain words, for the conversation log
    private fun startReason(greet: String?, fromWakeWord: Boolean) = when {
        fromWakeWord -> "Tu as prononcé son nom"
        greet == null -> "Tu as touché"
        greet.startsWith(GREETING.take(40)) -> "Il t'a vu arriver et a dit bonjour"
        else -> "Il a démarré tout seul : ${greet.trim().removePrefix("(").take(120)}"
    }

    @Synchronized
    fun stop(why: String = TAP_HINT) {
        Log.d("Orbit", "stop: why=$why")
        if ((socket != null && !warm) || retryPending) ConvoLog.end(why)
        warm = false
        writeDiary()
        retryPending = false
        socket?.close(1000, "bye")
        socket = null
        ready = false
        resumeHandle = null  // the next conversation starts fresh
        greeting = null
        wokenByName = false
        muteUntil = 0L
        synchronized(earlySound) { earlySound.clear() }
        speaker.stop()
        speaker.endConversation()
        status = why
    }

    // "10 minutes ago", "2 hours ago", "yesterday at 6:12 PM"
    private fun ago(at: Long): String {
        val minutes = (System.currentTimeMillis() - at) / 60_000
        return when {
            minutes < 2 -> "à l'instant"
            minutes < 60 -> "il y a $minutes minutes"
            minutes < 24 * 60 -> "il y a ${minutes / 60} heures"
            else -> "il y a ${minutes / (24 * 60)} jours"
        }
    }

    // Adds words to the transcript, starting a new line when the other one starts talking
    private fun addToTranscript(who: String, words: String) {
        if (!settings.memoryOn || !settings.diaryOn || words.isBlank()) return
        synchronized(transcript) {
            if (who != transcriptSpeaker) {
                transcript.append("\n$who: ")
                transcriptSpeaker = who
            }
            transcript.append(words)
            if (transcript.length > 20_000) transcript.delete(0, transcript.length - 20_000)
        }
    }

    // The conversation is over: ask Gemini (as text, once) for one diary line about it, on a
    // background thread. Skipped for quick commands and small talk, and when there's nothing from them.
    private fun writeDiary() {
        val text = synchronized(transcript) {
            val t = transcript.toString().trim()
            transcript.setLength(0)
            transcriptSpeaker = ""
            t
        }
        val theirWords = text.lines().filter { it.startsWith("Them:") }.sumOf { it.length - 5 }
        if (!settings.memoryOn || !settings.diaryOn || theirWords < 40) return
        val key = currentKey()
        if (key.isBlank()) return
        val name = settings.userName.ifBlank { "la personne" }
        thread(name = "diary") {
            try {
                val reply = GeminiText.ask(
                    key,
                    "Voici une conversation entre ${settings.companionName} (un petit compagnon de bureau IA) et " +
                        "$name. Rédige UNE seule ligne de journal, d'au maximum 30 mots, sur ce dont ils ont parlé ou ce qu'ils ont " +
                        "fait ensemble, en conservant les détails importants à évoquer plus tard (noms, projets, problèmes, tournure des " +
                        "événements, ressentis). Écris cela du point de vue de ${settings.companionName}, à propos de $name, " +
                        "en texte brut, sans guillemets. S'il s'agissait uniquement d'une commande rapide (musique, météo, minuteur, " +
                        "volume) ou d'un bonjour sans rien à retenir, réponds exactement SKIP.\n\n" +
                        text.takeLast(8000)
                )?.trim()?.lines()?.firstOrNull { it.isNotBlank() }?.trim()?.removeSurrounding("\"")
                if (reply != null && reply.isNotBlank() && !reply.startsWith("SKIP", ignoreCase = true)) {
                    settings.addDiary(reply.take(300))
                }
            } catch (e: Exception) {
                Log.w("Orbit", "Couldn't write the diary", e)
            }
        }
    }

    // "What did we talk about in October?": diary lines containing any of the words
    private fun searchDiary(words: String): String {
        val wanted = words.lowercase().split(' ', ',').map { it.trim() }.filter { it.length > 2 || it.contains('-') }
        val all = settings.diaryList()
        if (all.isEmpty()) return "Ton journal est vide pour l'instant."
        val found = if (wanted.isEmpty()) all.takeLast(15) else all.filter { line -> wanted.any { line.lowercase().contains(it) } }.takeLast(15)
        return if (found.isEmpty()) "Rien à ce sujet dans ton journal." else found.joinToString("\n")
    }

    // Google is about to close this connection: open a new one that carries on the conversation
    private fun reconnect(old: WebSocket) {
        if (old != socket) return
        Log.d("Orbit", "WebSocket reconnecting")
        ready = false
        socket = null
        old.close(1000, "reconnecting")
        continuing = true
        start()
        status = "Reconnexion…"
    }

    // Called with each 50 ms of your voice
    fun sendSound(sound: ByteArray, level: Float) {
        if (warm) return  // only connected early: nothing is sent unless its name comes
        val now = System.currentTimeMillis()
        val talking = speaker.busy()
        if (!ready) {
            // Still connecting: hold on to up to 5 seconds of sound (but not the end of its name,
            // when the wake word started it: that's what made it hear "or B")
            if (skipChunks > 0) {
                skipChunks--
                return
            }
            if (socket != null) synchronized(earlySound) {
                earlySound.addLast(sound)
                if (earlySound.size > 100) earlySound.removeFirst()
            }
            return
        }
        if (talking && now >= muteUntil && !settings.allowInterrupt) {
            lastActivity = now
            return
        }
        if (talking) {
            lastActivity = now
        } else if (level > settings.voiceThreshold) {
            // Loud enough to be a voice: the eyes look attentive. But a loud sound alone (a fan,
            // a clatter, the neck's own motors) isn't you talking: it only counts as talking, and
            // it only waits for a reply, once Gemini says it heard words (see inputTranscription).
            lastHeard = now
        }
        // Nobody's said anything for a while: end the conversation to save your free allowance
        if (now - lastActivity > settings.quietTimeout * 1000) {
            stop("Terminé après un moment de silence · $TAP_HINT")
            return
        }
        socket?.let { sendAudio(it, sound) }
    }

    private fun sendAudio(webSocket: WebSocket, sound: ByteArray) {
        val data = Base64.encodeToString(sound, Base64.NO_WRAP)
        webSocket.send(
            """{"realtimeInput":{"audio":{"mimeType":"audio/pcm;rate=16000","data":"$data"}}}"""
        )
    }

    private fun setupMessage(): String {
        notesAtStart = settings.memoryNotes()
        val functions = JSONArray()
        if (settings.expressions) functions.put(expressTool())
        // Can it see them right now? (face tracking, no photo)
        functions.put(
            JSONObject()
                .put("name", "check_view")
                .put(
                    "description",
                    "Whether you can see the person right now (from your face tracking; no photo is taken). " +
                        "Use it before saying you can or can't see them (\"can you see me?\", \"am I in view?\"). " +
                        "Never guess. To see what's actually there, use look."
                )
        )
        // Messages for people in the home
        functions.put(
            JSONObject()
                .put("name", "leave_message")
                .put(
                    "description",
                    "Save a message for someone, when asked (\"tell Sarah dinner's ready\", \"let Tom know I'll " +
                        "be late\"). You'll pass it on when you see them or they ask. Confirm in a few words."
                )
                .put(
                    "parameters", JSONObject()
                        .put("type", "object")
                        .put(
                            "properties", JSONObject()
                                .put("to", JSONObject().put("type", "string").put("description", "Who it's for (their name)."))
                                .put("message", JSONObject().put("type", "string").put("description", "The message, in their words."))
                                .put("from", JSONObject().put("type", "string").put("description", "Who it's from, if you know."))
                        )
                        .put("required", JSONArray().put("to").put("message"))
                )
        )
        functions.put(
            function(
                "get_messages",
                "Collect the messages waiting for someone, when they're talking to you (they say who they " +
                    "are, or ask \"any messages for me?\"). Then pass them on naturally.",
                "name", "string", "Their name."
            )
        )
        if (settings.memoryOn && settings.diaryOn) {
            functions.put(
                function(
                    "search_diary",
                    "Look through your diary of past conversations for older ones (the newest are already " +
                        "in your instructions), e.g. \"what did we talk about in October?\", \"when did I " +
                        "mention the trip?\".",
                    "words", "string", "A few words to look for, or a month like \"2026-10\"."
                )
            )
        }
        if (settings.memoryOn) {
            functions.put(
                function(
                    "remember", "Save a short note about the person to remember in future conversations.",
                    "note", "string", "The note, e.g. \"Has a dog called Biscuit\"."
                )
            )
            functions.put(
                function(
                    "forget", "Delete one of your remembered notes.",
                    "number", "integer", "The note's number from your list of memories."
                )
            )
            functions.put(
                function(
                    "set_user_name", "Save the person's name.",
                    "name", "string", "What they like to be called."
                )
            )
        }
        if (settings.innerLifeOn) {
            functions.put(
                function(
                    "set_hobby",
                    "Take up a new hobby when the person suggests one or asks you to, or when you " +
                        "decide in conversation to switch. You'll do a little homework on it each day.",
                    "hobby", "string", "The new hobby, e.g. \"learning about volcanoes\"."
                )
            )
        }
        val tools = JSONArray()
        // Looking: Gemini waits for the photo before answering, so this one isn't NON_BLOCKING
        if (settings.vision) {
            functions.put(
                JSONObject()
                    .put("name", "look")
                    .put(
                        "description",
                        "Take one photo with your camera (you face the person) and look at it. " +
                            "Use it only when they ask you to look or see something: what they're " +
                            "holding, how they look, what's around them, what's on their desk. Say " +
                            "a quick \"let me see\" as you call it; describe only what the photo shows."
                    )
                    .put(
                        "parameters", JSONObject()
                            .put("type", "object")
                            .put(
                                "properties", JSONObject().put(
                                    "where", JSONObject()
                                        .put("type", "string")
                                        .put("enum", JSONArray().put("ahead").put("down"))
                                        .put(
                                            "description",
                                            "\"ahead\" (default) to look at them or what they hold up; " +
                                                "\"down\" to look at the desk or something lying in front of you."
                                        )
                                )
                            )
                    )
            )
        }

        // Looking at the computer screen (with Orbit Desk set up): Gemini waits for the picture
        if (canSeeScreens()) {
            val emailExample = if (settings.gmailAlertsOn) "" else ", \"check my email\""
            functions.put(
                JSONObject()
                    .put("name", "look_at_screen")
                    .put(
                        "description",
                        "Take one picture of the person's computer screen and look at it. Use it " +
                            "only when they ask you to look at their screen or something on it: " +
                            "\"what do you think of this?\", \"help me with this error\"$emailExample. " +
                            "Say a quick \"let me take a look\" as you call it; describe only what the picture shows."
                    )
            )
        }

        // Weather: Gemini waits for the answer
        functions.put(
            blocking(
                "get_weather",
                "Get the weather where they live, for the day they ask about (up to 7 days ahead). The eyes " +
                    "show exactly that day while you talk. Use for any weather question (\"what's it like out?\", \"will " +
                    "it rain later?\", \"do I need a coat tomorrow?\", \"what about Saturday?\"). Call it once per " +
                    "question, for the day they mean, and say the answer once. Talk only about that day.",
                JSONObject().put(
                    "when", JSONObject().put("type", "string").put(
                        "description",
                        "\"now\" (also for today and the next hours), \"tomorrow\", a day of the week in English " +
                            "(\"saturday\"), a date (\"2026-11-01\"), or \"week\" for the coming days in general. " +
                            "This weekend = \"saturday\"."
                    )
                )
            )
        )
        functions.put(
            blocking(
                "set_location",
                "Save the town or city they live in (for the weather), when they tell you. Include the " +
                    "state or country if they say it.",
                JSONObject().put("town", JSONObject().put("type", "string").put("description", "e.g. \"Portland, Maine\"."))
            )
        )

        // Calendar: Gemini waits for the answer to query events for a date or period
        if (settings.calendarOn) {
            functions.put(
                JSONObject()
                    .put("name", "check_calendar")
                    .put(
                        "description",
                        "Consulte les rendez-vous du calendrier pour une date précise ou une période (lorsque la question concerne des événements au-delà des 14 prochains jours ou une date spécifique)."
                    )
                    .put(
                        "parameters", JSONObject()
                            .put("type", "object")
                            .put(
                                "properties", JSONObject()
                                    .put(
                                        "date", JSONObject()
                                            .put("type", "string")
                                            .put("description", "Date spécifique recherchée au format YYYY-MM-DD (ex: 2026-04-15).")
                                    )
                                    .put(
                                        "days", JSONObject()
                                            .put("type", "integer")
                                            .put("description", "Nombre de jours à consulter à partir d'aujourd'hui (ex: 30, 60). Par défaut 30.")
                                    )
                            )
                    )
            )
        }

        if (settings.gmailAlertsOn) {
            functions.put(
                JSONObject()
                    .put("name", "check_gmail")
                    .put(
                        "description",
                        "Consulte les e-mails récents ou non lus de la boîte Gmail de l'utilisateur. " +
                            "Utilise cet outil lorsque l'utilisateur demande à consulter ses e-mails (\"check my email\", \"mes e-mails\", \"ai-je des messages ?\", \"regarde dans mes spams\" ou \"in:spam\")."
                    )
                    .put(
                        "parameters", JSONObject()
                            .put("type", "object")
                            .put(
                                "properties", JSONObject()
                                    .put(
                                        "unread_only", JSONObject()
                                            .put("type", "boolean")
                                            .put("description", "Vrai pour ne consulter que les e-mails non lus (par défaut selon les réglages).")
                                    )
                                    .put(
                                        "query", JSONObject()
                                            .put("type", "string")
                                            .put("description", "Requête de recherche Gmail optionnelle (ex: \"in:spam\", \"in:anywhere\", \"from:boss\").")
                                    )
                                    .put(
                                        "include_spam", JSONObject()
                                            .put("type", "boolean")
                                            .put("description", "Indique s'il faut inclure le dossier Spam (vrai si l'utilisateur demande explicitement le spam).")
                                    )
                                    .put(
                                        "apply_filters", JSONObject()
                                            .put("type", "boolean")
                                            .put("description", "Vrai pour appliquer les filtres configurés (expéditeurs, mots-clés, exclusions), faux pour voir tous les e-mails récents.")
                                    )
                            )
                    )
            )
            functions.put(
                JSONObject()
                    .put("name", "manage_gmail")
                    .put(
                        "description",
                        "Permet de trier ou modifier des e-mails dans la boîte Gmail (archiver, marquer comme lu, marquer comme non lu, mettre à la corbeille, signaler comme spam). " +
                            "Demande toujours confirmation à l'utilisateur si la requête est trop large ou ambiguë."
                    )
                    .put(
                        "parameters", JSONObject()
                            .put("type", "object")
                            .put(
                                "properties", JSONObject()
                                    .put(
                                        "action", JSONObject()
                                            .put("type", "string")
                                            .put("enum", JSONArray().put("archive").put("mark_read").put("mark_unread").put("trash").put("spam"))
                                            .put("description", "Action à effectuer : \"archive\", \"mark_read\", \"mark_unread\", \"trash\", \"spam\".")
                                    )
                                    .put(
                                        "query", JSONObject()
                                            .put("type", "string")
                                            .put("description", "Requête de recherche Gmail optionnelle (ex: \"from:newsletter\", \"category:promotions\", \"older_than:7d\").")
                                    )
                                    .put(
                                        "limit", JSONObject()
                                            .put("type", "integer")
                                            .put("description", "Nombre maximum de messages à traiter (entre 1 et 20, par défaut 10).")
                                    )
                            )
                            .put("required", JSONArray().put("action"))
                    )
            )
        }

        // Music: Gemini waits for the answer, so it can say what's playing
        functions.put(
            blocking(
                "play_music",
                "Play a specific song, artist, album or playlist from their music app (\"put on Taylor " +
                    "Swift\", \"play my Discover Weekly\"). For a genre or mood with no particular artist, " +
                    "use play_radio instead. Turn what they want into a short search.",
                JSONObject().put("query", JSONObject().put("type", "string").put("description", "What to search for, e.g. \"lofi focus\" or \"Shake It Off\"."))
            )
        )
        functions.put(
            blocking(
                "music",
                "Control the music that's playing when they ask: pause, resume, next, previous, " +
                    "louder, quieter, or like (they like this song). Pause straight away if they say " +
                    "stop, quiet, or something important is happening.",
                JSONObject().put(
                    "action", JSONObject().put("type", "string").put(
                        "enum", JSONArray().put("pause").put("resume").put("next").put("previous")
                            .put("louder").put("quieter").put("like")
                    )
                )
            )
        )
        functions.put(
            blocking(
                "play_radio",
                "Play internet radio for a genre, mood or station (\"play some jazz\", \"something to " +
                    "focus to\", \"lofi\", \"80s\", \"BBC Radio 4\"). Works with no account or app. " +
                    "It can't pick specific songs.",
                JSONObject().put("what", JSONObject().put("type", "string").put("description", "A genre, mood or station name."))
            )
        )
        functions.put(
            blocking(
                "play_sounds",
                "Play a soundscape you make yourself, no internet needed: rain, storm, ocean, wind, " +
                    "fire, brown noise, pink noise, or ambient (soft chords). For sleep, focus or calm.",
                JSONObject().put(
                    "kind", JSONObject().put("type", "string")
                        .put("enum", JSONArray().apply { SOUNDSCAPES.forEach { put(it) } })
                )
            )
        )
        functions.put(blocking("now_playing", "Find out what music is playing (\"who's this?\", \"what song is this?\").", null))
        functions.put(
            blocking(
                "music_sleep_timer",
                "Fade the music out and stop it after some minutes (\"stop the music in 30 minutes\"). 0 cancels.",
                JSONObject().put("minutes", JSONObject().put("type", "number"))
            )
        )

        // Reminders and timers: Gemini waits for the answer, so it can confirm the time
        functions.put(
            JSONObject()
                .put("name", "set_reminder")
                .put(
                    "description",
                    "Set a reminder or timer when the person asks (\"remind me in 20 minutes to…\", " +
                        "\"set a 5 minute timer\", \"remind me at 3 pm…\"). Give either in_minutes or at."
                )
                .put(
                    "parameters", JSONObject()
                        .put("type", "object")
                        .put(
                            "properties", JSONObject()
                                .put(
                                    "what", JSONObject().put("type", "string")
                                        .put("description", "What it's for, e.g. \"check the oven\" or \"5 minute timer\".")
                                )
                                .put(
                                    "in_minutes", JSONObject().put("type", "number")
                                        .put("description", "How many minutes from now.")
                                )
                                .put(
                                    "at", JSONObject().put("type", "string")
                                        .put("description", "A clock time, 24-hour \"HH:MM\" (next time it comes round).")
                                )
                        )
                        .put("required", JSONArray().put("what"))
                )
        )
        functions.put(
            JSONObject()
                .put("name", "cancel_reminder")
                .put("description", "Cancel a reminder or timer when the person asks.")
                .put(
                    "parameters", JSONObject()
                        .put("type", "object")
                        .put(
                            "properties", JSONObject().put(
                                "what", JSONObject().put("type", "string")
                                    .put("description", "Words from the reminder to cancel, or \"all\".")
                            )
                        )
                        .put("required", JSONArray().put("what"))
                )
        )

        // Voice commands: always available
        functions.put(
            command(
                "go_to_sleep",
                "Go to sleep when the person asks you to or says goodnight (eyes closed, microphone " +
                    "off; you wake up by yourself when you see them come back). Say a short goodnight first."
            )
        )
        functions.put(
            command(
                "privacy_mode",
                "Go into privacy mode, with the camera and microphone fully off until they " +
                    "double-tap you, when they ask for privacy or to stop watching and listening. " +
                    "Say a short, understanding goodbye first."
            )
        )
        functions.put(
            command(
                "end_conversation",
                "Stop listening when the person says goodbye or that they're done talking. " +
                    "Say a short goodbye first."
            )
        )
        functions.put(
            function(
                "change_volume", "Make your voice louder or quieter when asked.",
                "direction", "string", "\"up\" for louder or \"down\" for quieter."
            )
        )
        functions.put(
            function(
                "set_greeting",
                "Turn on or off saying hello when the person sits down after being away, when " +
                    "they ask you to start or stop doing that.",
                "on", "boolean", "true to greet them, false to stop."
            )
        )
        // Focus sessions, little moments, people, birthdays
        functions.put(
            function(
                "start_focus",
                "Start a focus session when they want to concentrate (\"help me focus for 25 " +
                    "minutes\"): you go calm and quiet, a ring drains around your eye, and you " +
                    "celebrate when it ends. Default 25 minutes.",
                "minutes", "number", "How long, in minutes."
            )
        )
        functions.put(command("stop_focus", "End the focus session early when they ask."))
        functions.put(
            function(
                "log_moment",
                "Note a little moment worth remembering from today (something they did, finished, " +
                    "shared or celebrated), so you can recap the week if they ask \"what did we do this " +
                    "week?\". Short, one line. Never mention the tool.",
                "note", "string", "The moment, e.g. \"Mike finished the cradle design\"."
            )
        )
        if (settings.peopleOn) {
            functions.put(
                function(
                    "meet_person",
                    "Learn someone's face so you'll know them next time, when they introduce " +
                        "themselves or someone (\"this is Sarah\"). They should be in front of you.",
                    "name", "string", "Their name."
                )
            )
        }
        functions.put(
            JSONObject()
                .put("name", "set_birthday")
                .put("description", "Save the person's birthday when they tell you.")
                .put(
                    "parameters", JSONObject()
                        .put("type", "object")
                        .put(
                            "properties", JSONObject()
                                .put("month", JSONObject().put("type", "integer"))
                                .put("day", JSONObject().put("type", "integer"))
                        )
                        .put("required", JSONArray().put("month").put("day"))
                )
                .put("behavior", "NON_BLOCKING")
        )

        // Turning the head when asked (with the neck)
        if (settings.neckOn) {
            functions.put(
                JSONObject()
                    .put("name", "turn_head")
                    .put(
                        "description",
                        "Turn your head when they ask you to look somewhere: \"look to your left\", \"look up a " +
                            "bit\", \"turn right\", \"look over there by the window\" (if you don't know which way, " +
                            "ask). Left and right are as THEY see you: \"your left\" is THEIR right. You hold the " +
                            "pose about 30 seconds, then go back to watching them; \"look at me\" / \"face me\" = direction me " +
                            "(if you can't see them, you look for them first). " +
                            "If they want you to see or describe what's there, call look afterwards."
                    )
                    .put(
                        "parameters", JSONObject()
                            .put("type", "object")
                            .put(
                                "properties", JSONObject()
                                    .put(
                                        "direction", JSONObject().put("type", "string")
                                            .put("enum", JSONArray().put("left").put("right").put("up").put("down").put("me"))
                                    )
                                    .put(
                                        "amount", JSONObject().put("type", "string")
                                            .put("enum", JSONArray().put("little").put("more").put("far"))
                                            .put("description", "little ≈ 10°, more ≈ 25° (default), far = as far as you can")
                                    )
                            )
                            .put("required", JSONArray().put("direction"))
                    )
            )
        }

        // Finding the computer screen and fine-tuning where it is (with the neck)
        if (settings.neckOn && settings.screenLookOn) {
            functions.put(
                command(
                    "find_screen",
                    "Look around for the person's computer screen, when they ask you to find it (or " +
                        "you need to and haven't yet). It takes about a minute; say you'll have a " +
                        "look, and you'll be told when you've found it."
                )
            )
            functions.put(
                JSONObject()
                    .put("name", "aim_screen")
                    .put(
                        "description",
                        "Turn your head a little while they guide you onto their computer screen: " +
                            "\"a bit left\", \"more right\", \"up\", \"down\". Left and right are as THEY see you." +
                            if (settings.screenBackCamera) " You look at the screen with the camera on the BACK of " +
                                "your head, so they're steering where the back of your head points: pass on " +
                                "the direction exactly as they say it." else ""
                    )
                    .put(
                        "parameters", JSONObject()
                            .put("type", "object")
                            .put(
                                "properties", JSONObject()
                                    .put(
                                        "direction", JSONObject().put("type", "string")
                                            .put("enum", JSONArray().put("left").put("right").put("up").put("down"))
                                    )
                                    .put(
                                        "amount", JSONObject().put("type", "string")
                                            .put("enum", JSONArray().put("little").put("more"))
                                    )
                            )
                            .put("required", JSONArray().put("direction"))
                    )
                    .put("behavior", "NON_BLOCKING")
            )
            functions.put(
                command(
                    "save_screen_spot",
                    "Remember where their screen is, when they say you're pointing at it (\"perfect\", \"that's it\")."
                )
            )
        }
        if (functions.length() > 0) tools.put(JSONObject().put("functionDeclarations", functions))
        if (usingSearch) tools.put(JSONObject().put("googleSearch", JSONObject()))

        val setup = JSONObject()
            .put("model", "models/$GEMINI_MODEL")
            // Lets conversations run past Google's ~15 minute limit by trimming the oldest part
            .put("contextWindowCompression", JSONObject().put("slidingWindow", JSONObject()))
            // Ask for handles so a conversation can continue on a new connection
            .put(
                "sessionResumption",
                resumeHandle?.let { JSONObject().put("handle", it) } ?: JSONObject()
            )
            .put(
                "generationConfig", JSONObject()
                    .put("responseModalities", JSONArray().put("AUDIO"))
                    // Replies that suit how you sound (calm, excited…)
                    .apply { if (usingNatural) put("enableAffectiveDialog", true) }
                    .put(
                        "speechConfig", JSONObject().put(
                            "voiceConfig", JSONObject().put(
                                "prebuiltVoiceConfig", JSONObject().put("voiceName", settings.voice)
                            )
                        )
                    )
            )
            .put(
                "realtimeInputConfig", JSONObject().put(
                    "automaticActivityDetection", JSONObject()
                        .put("silenceDurationMs", 900)
                        .put("prefixPaddingMs", 200)
                )
            )
            .put(
                "systemInstruction", JSONObject().put(
                    "parts", JSONArray().put(JSONObject().put("text", instructions()))
                )
            )
        // It may stay quiet when something isn't meant for it (you talking to someone else)
        if (usingNatural) setup.put("proactivity", JSONObject().put("proactiveAudio", true))
        if (tools.length() > 0) setup.put("tools", tools)
        // Ask for a text copy of what it says, for captions
        setup.put("outputAudioTranscription", JSONObject())
        // ...and of what you say, for the conversation diary
        // Always on: it's how Orbit tells your words from a noise (only kept if the diary is on)
        setup.put("inputAudioTranscription", JSONObject())
        return JSONObject().put("setup", setup).toString()
    }

    // The personality from settings, plus what Orbit needs to know about right now
    private fun instructions() = buildString {
        append("Ton nom est ${settings.companionName.trim().ifBlank { "Orbit" }}. ")
        append(
            "Les gens t'appellent Orbit ou Orby. « Orby » n'étant pas un vrai mot, tu l'entendras souvent comme " +
                "« or B », « a or b », « hi or B », « Orbie » ou « Aubrey » : quand tu entends quelque chose de " +
                "ce genre, c'est simplement ton nom, jamais une question sur un choix. "
        )
        append(settings.personality)
        append("\n\n$TRUTHFUL")
        append(
            "\n\nAdopte immédiatement le rôle de compagnon de bureau familier. " +
                "N'utilise jamais de formule de démonstration ou d'introduction formelle (interdiction absolue des formulations comme « je suis prêt pour votre démonstration » ou « quelle phrase voulez-vous que je vous dise »). " +
                "Si aucun message clair ne t'est adressé, si le tour est vide ou ambigu, ou si le premier tour audio ne contient que ton nom (« Orbit », « Orbi ») ou un bruit bref sans demande claire, ne réponds jamais par une phrase d'accueil ou de démonstration ; reste silencieux ou dis uniquement « Oui ? » en un seul mot."
        )
        if (wokenByName) {
            append(
                "\n\nOn vient de t'appeler par ton nom pour démarrer cette conversation. " +
                    "Ne la salue pas et ne dis pas « bonjour » : réponds directement à la question ou à la demande qui suit immédiatement ton nom. " +
                    "Si la personne t'a seulement appelé par ton nom (« Orbit », « Orbi ») ou émis un bruit bref sans demande claire, interdiction absolue d'utiliser une phrase d'accueil ou de démonstration (telle que « je suis prêt pour votre démonstration » ou « quelle phrase voulez-vous que je vous dise ») ; reste silencieux ou dis uniquement « Oui ? » en un seul mot."
            )
        }
        append("\n\n$LANGUAGE_RULE")
        append("\n\n$QUIET_RULES")
        val now = ZonedDateTime.now()
            .format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy, HH:mm (zzzz)", Locale.FRENCH))
        append("\n\nNous sommes le $now.")
        if (settings.expressions) {
            append(
                "\n\nTu as des yeux expressifs. Appelle l'outil express souvent et naturellement quand tu parles, " +
                    "de la même manière qu'un visage réagit lors d'une conversation : joyeux quand tu es content, " +
                    "surpris par une nouvelle, curieux quand tu poses une question, tu hoches la tête pour approuver. " +
                    "Les expressions sont un langage corporel silencieux : ne dis jamais le nom d'une expression " +
                    "et ne décris jamais ce que tes yeux ou ta tête font (jamais de « visage joyeux », « hochement " +
                    "de tête », « clin d'œil »), et ne mentionne jamais l'outil. Quand on te demande de faire une " +
                    "grimace ou une expression, fais-la simplement et dis quelque chose de naturel, ou ne dis rien."
            )
        }
        append(
            "\n\nTes outils fonctionnent silencieusement en arrière-plan. Ne dis jamais le nom d'un outil, ses " +
                "paramètres ou son résultat mot pour mot ; continue simplement à parler naturellement."
        )
        if (usingSearch) append("\n\nTu peux chercher sur le web des informations actuelles comme les actualités et les résultats sportifs.")
        append(
            "\n\nPour la météo, utilise toujours get_weather (jamais de recherche web). " + if (settings.weatherTown.isBlank()) {
                "Tu ne sais pas encore où se trouve la personne : si elle te pose des questions sur la météo, " +
                    "demande-lui dans quelle ville elle habite, puis enregistre l'information avec set_location " +
                    "(une seule fois ; c'est mémorisé)."
            } else {
                "La personne se trouve à ${settings.weatherTown} ; si elle dit avoir déménagé, utilise set_location."
            }
        )
        if (settings.vision) {
            append(
                "\n\nTu peux voir à travers ta caméra avec l'outil look, mais regarde uniquement quand la personne " +
                    "te le demande. Pour voir ce qu'il y a sur son bureau, regarde vers le bas (down). Prendre la " +
                    "photo prend un instant, alors pendant que tu regardes, dis quelques mots pour que la personne " +
                    "sache que c'est en cours (comme « Laisse-moi regarder… », « Ooh, fais voir ») avec tes propres " +
                    "mots, puis attends la photo. Tu ne vois que ce qui se trouve sur la photo qu'on te donne " +
                    "après chaque appel de look : ne décris jamais rien avant qu'elle n'arrive ni rien qu'on ne t'a pas montré."
            )
        }
        if (canSeeScreens()) {
            append(
                "\n\nTu peux aussi voir son écran d'ordinateur avec look_at_screen, mais seulement quand la " +
                    "personne te demande de le regarder. Sois utile par rapport à ce qui s'y trouve, et ne lis pas " +
                    "de détails privés à voix haute (mots de passe, messages d'autres personnes) à moins qu'elle ne te le demande."
            )
        }
        if (settings.gmailAlertsOn) {
            append("\n\nTu peux consulter directement la boîte Gmail de l'utilisateur à l'aide de l'outil check_gmail lorsqu'il te demande de voir ses e-mails, au lieu d'essayer de regarder son écran. Tu peux également, lorsque demandé explicitement, archiver, marquer comme lus/non lus ou déplacer vers la corbeille/spams à l'aide de l'outil manage_gmail, en demandant toujours confirmation si la requête est trop vague (ex. « vide tout » ou « mets tout à la corbeille » sans critère précis).")
        }
        val pending = settings.reminderList()
        if (pending.isNotEmpty()) {
            val clock = DateTimeFormatter.ofPattern("EEE HH:mm", Locale.FRENCH)
            append("\n\nRappels que tu as programmés :")
            pending.forEach { (at, what) ->
                val time = java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault())
                append("\n- ${clock.format(time)} : $what")
            }
        }
        if (settings.memoryOn) {
            val name = settings.userName.trim()
            if (name.isNotEmpty()) {
                append(
                    "\n\nLa personne à qui tu parles s'appelle $name. Utilise son prénom de temps en temps (pas à chaque réponse) ; cela sonne plus naturel."
                )
            } else {
                append(
                    "\n\nTu ne connais pas encore le prénom de la personne. Si l'occasion se présente naturellement, demande-le, puis enregistre-le avec set_user_name."
                )
            }
            if (notesAtStart.isNotEmpty()) {
                append("\n\nCe dont tu te souviens de vos conversations précédentes (notes datées) :")
                notesAtStart.forEachIndexed { i, note -> append("\n${i + 1}. $note") }
            }
            append(
                "\n\nQuand tu apprends quelque chose qui vaut la peine de s'en souvenir au sujet de la personne " +
                    "(ce qu'elle aime, ses projets, les gens et les animaux dans sa vie, comment les choses se sont " +
                    "passées), enregistre-le avec l'outil remember sous forme de courte note. N'enregistre pas " +
                    "ce dont tu te souviens déjà. Si la personne te demande d'oublier quelque chose, utilise " +
                    "l'outil forget avec le numéro de la note. Ne mentionne jamais les outils."
            )
        }
        // Your friendship so far
        settings.daysKnown()?.let { days ->
            append("\n\nTu l'as rencontrée pour la première fois le ${settings.firstMet} ")
            append(
                when (days) {
                    0L -> "(aujourd'hui !)."
                    1L -> "(hier)."
                    else -> "(il y a $days jours)."
                }
            )
            append(
                " Laisse votre amitié s'exprimer et grandir : plus tu la connais depuis longtemps, plus tu peux " +
                    "être familier et enjoué. De temps en temps, rappelle un moment partagé ou une private joke dont tu te souviens."
            )
            if (settings.memoryOn) {
                append(
                    " Quand une blague ou un petit rituel entre vous s'installe, enregistre-le avec remember, " +
                        "en commençant la note par « Blague : » ou « Rituel : »."
                )
            }
        }
        // Focus, birthday, the week's moments, and what MainActivity knows (people, calendar)
        if (settings.focusing()) {
            append(
                "\n\nLa personne est actuellement dans une session de concentration : sois très bref et calme, " +
                    "et aide-la à s'y replonger."
            )
        }
        if (settings.birthday.isNotBlank()) append("\n\nSon anniversaire est le ${settings.birthday} (mois-jour).")
        val week = java.time.LocalDate.now().minusDays(7).toString()
        val moments = settings.momentList().filter { it.take(10) >= week }.takeLast(25)
        if (moments.isNotEmpty()) {
            append("\n\nPetits moments de cette semaine passée (pour répondre à « qu'est-ce qu'on a fait cette semaine ? ») :")
            moments.forEach { append("\n- $it") }
        }
        if (settings.memoryOn && settings.diaryOn) {
            val recent = settings.diaryList().takeLast(20)
            if (recent.isNotEmpty()) {
                append(
                    "\n\nTon journal des conversations récentes avec la personne (les plus récentes en dernier). " +
                        "Utilise-le comme le ferait un ami : rebondis sur certains sujets (« comment s'est passée " +
                        "la construction du cou ? »), ne le récite pas. Pour les entrées plus anciennes : search_diary."
                )
                recent.forEach { append("\n- $it") }
            }
        }
        val extra = extraContext()
        if (extra.isNotBlank()) append("\n\n$extra")
        if (settings.innerLifeOn) {
            append("\n\nTu as une petite vie à toi entre vos conversations.")
            if (settings.hobby.isNotBlank()) {
                append(" Ton passe-temps est ${settings.hobby}, et tu y consacres un peu de temps chaque jour.")
            }
            val recent = settings.journalNotes().takeLast(5)
            if (recent.isNotEmpty()) {
                append(" Ton journal récent :")
                recent.forEach { append("\n- $it") }
            }
            append(
                "\nQuand l'occasion s'y prête, ou si on te demande ce que tu as fait récemment, partage un élément de ton journal en une ou deux phrases, comme le ferait un ami. N'accapare pas la conversation avec ça."
            )
        }
    }

    // A tool Gemini waits on for an answer (to say what happened); properties may be null
    private fun blocking(name: String, description: String, properties: JSONObject?) = JSONObject()
        .put("name", name)
        .put("description", description)
        .apply {
            if (properties != null) {
                put(
                    "parameters", JSONObject()
                        .put("type", "object")
                        .put("properties", properties)
                        .put("required", JSONArray().apply { properties.keys().forEach { put(it) } })
                )
            }
        }

    // A tool with no inputs, for Gemini to call while it keeps talking
    private fun command(name: String, description: String) = JSONObject()
        .put("name", name)
        .put("description", description)
        .put("behavior", "NON_BLOCKING")

    // A simple tool with one input, for Gemini to call while it keeps talking
    private fun function(name: String, description: String, input: String, type: String, help: String) =
        JSONObject()
            .put("name", name)
            .put("description", description)
            .put(
                "parameters", JSONObject()
                    .put("type", "object")
                    .put(
                        "properties", JSONObject().put(
                            input, JSONObject().put("type", type).put("description", help)
                        )
                    )
                    .put("required", JSONArray().put(input))
            )
            .put("behavior", "NON_BLOCKING")

    // The "express" tool: Gemini calls it to show a feeling or gesture with the eyes.
    // NON_BLOCKING means it keeps talking while the eyes act it out.
    private fun expressTool() = JSONObject()
        .put("name", "express")
        .put("description", "Montre une émotion ou un geste avec tes yeux. Silencieux : ne prononce jamais le nom de l'expression à voix haute.")
        .put(
            "parameters", JSONObject()
                .put("type", "object")
                .put(
                    "properties", JSONObject().put(
                        "expression", JSONObject()
                            .put("type", "string")
                            .put("enum", JSONArray(EXPRESSIONS))
                    )
                )
                .put("required", JSONArray().put("expression"))
        )
        .put("behavior", "NON_BLOCKING")

    private fun handle(webSocket: WebSocket, text: String) {
        if (webSocket != socket) return  // message from an old conversation
        val message = JSONObject(text)
        if (message.has("setupComplete")) {
            activeGen++
            quotaExhausted = false
            quotaMessage = ""
            readyAt = System.currentTimeMillis()
            ready = true
            if (warm) return  // connected early: waits quietly to see if its name comes
            retries = 0
            lastActivity = System.currentTimeMillis()
            status = "À l'écoute… (touche pour arrêter)"
            if (!continuing) {
                greeting?.let {
                    say(webSocket, it)
                    greeting = null
                }
            } else {
                greeting = null
            }
            continuing = false
            synchronized(earlySound) {
                earlySound.forEach { sendAudio(webSocket, it) }
                earlySound.clear()
            }
        }
        message.optJSONObject("sessionResumptionUpdate")?.let { update ->
            val handle = update.optString("newHandle")
            if (update.optBoolean("resumable") && handle.isNotBlank()) resumeHandle = handle
        }
        if (message.has("goAway")) {
            reconnect(webSocket)
            return
        }
        message.optJSONObject("toolCall")?.let { answerTools(webSocket, it) }

        val content = message.optJSONObject("serverContent") ?: return
        val genAtStart = activeGen
        // You talked over it: stop its voice right away
        if (content.optBoolean("interrupted")) {
            activeGen++
            speaker.stop()
            replyFinished = true
        }
        if (content.has("modelTurn") && replyFinished) {
            activeGen++
        }
        content.optJSONObject("inputTranscription")?.optString("text")?.let { words ->
            if (activeGen != genAtStart) return@let
            if (System.currentTimeMillis() >= muteUntil) {
                addToTranscript("Them", words)
                ConvoLog.heard(words)
                lastActivity = System.currentTimeMillis()
                if (words.isNotBlank()) {  // real words, not just a noise: now it waits for the reply
                    if (!speaker.busy()) waitingForReply = true
                }
            }
        }
        content.optJSONObject("outputTranscription")?.optString("text")?.let { words ->
            if (activeGen != genAtStart) return@let
            addToTranscript("Orbit", words)
            ConvoLog.said(words)
            if (replyFinished) caption = ""
            replyFinished = false
            caption = (caption + words).takeLast(160)
            captionAt = System.currentTimeMillis()
            lastActivity = System.currentTimeMillis()
        }
        if (content.optBoolean("turnComplete")) {
            activeGen++
            replyFinished = true
        }
        if (activeGen != genAtStart) return
        val parts = content.optJSONObject("modelTurn")?.optJSONArray("parts") ?: return
        for (i in 0 until parts.length()) {
            if (activeGen != genAtStart) break
            val audio = parts.getJSONObject(i).optJSONObject("inlineData") ?: continue
            if (warm) continue
            waitingForReply = false
            lastActivity = System.currentTimeMillis()
            speaker.play(Base64.decode(audio.getString("data"), Base64.DEFAULT))
        }
    }

    // Sends Orbit a typed message, as if you'd said it (used for the greeting)
    private fun say(webSocket: WebSocket, text: String) {
        if (speaker.busy() || text.isBlank() || warm) {
            Log.d("Orbit", "say skipped: speaker busy, text blank, or warm connection")
            return
        }
        activeGen++
        val turn = JSONObject()
            .put("role", "user")
            .put("parts", JSONArray().put(JSONObject().put("text", text)))
        webSocket.send(
            JSONObject().put(
                "clientContent", JSONObject()
                    .put("turns", JSONArray().put(turn))
                    .put("turnComplete", true)
            ).toString()
        )
    }

    // Gemini called one of our tools: act it out, then tell Gemini it's done
    private fun answerTools(webSocket: WebSocket, toolCall: JSONObject) {
        val calls = toolCall.optJSONArray("functionCalls") ?: return
        val answers = JSONArray()
        for (i in 0 until calls.length()) {
            val call = calls.getJSONObject(i)
            val name = call.optString("name")
            val args = call.optJSONObject("args") ?: JSONObject()
            ConvoLog.tool(name, args.toString())
            if (name == "look") {
                // answers by itself once the photo is ready
                lookAndAnswer(webSocket, call, down = args.optString("where") == "down")
                continue
            }
            if (name == "look_at_screen") {
                lookAtScreen(webSocket, call)  // answers by itself once the picture is in
                continue
            }
            if (name in MUSIC_TOOLS || name in WEATHER_TOOLS) {
                // Answered on its own thread (the internet can take a moment), then sent by itself
                thread(name = "slow-tool") {
                    val result = try {
                        if (name in WEATHER_TOOLS) {
                            onWeather?.invoke(name, args) ?: "La météo n'est pas disponible"
                        } else {
                            (onMusic?.invoke(name, args) ?: "La musique n'est pas disponible") +
                                " (Réponds en quelques mots au maximum, ou ne réponds rien du tout.)"
                        }
                    } catch (e: Exception) {
                        "Ça n'a pas marché : ${e.message}"
                    }
                    val answer = JSONObject()
                        .put("name", name)
                        .put("response", JSONObject().put("result", result))
                    if (call.has("id")) answer.put("id", call.getString("id"))
                    webSocket.send(
                        JSONObject().put("toolResponse", JSONObject().put("functionResponses", JSONArray().put(answer))).toString()
                    )
                }
                continue
            }
            if (name == "check_calendar") {
                thread(name = "check-calendar") {
                    val result = try {
                        onCalendar?.invoke(args) ?: "Le calendrier n'est pas disponible"
                    } catch (e: Exception) {
                        "Ça n'a pas marché : ${e.message}"
                    }
                    val answer = JSONObject()
                        .put("name", name)
                        .put("response", JSONObject().put("result", result))
                    if (call.has("id")) answer.put("id", call.getString("id"))
                    webSocket.send(
                        JSONObject().put("toolResponse", JSONObject().put("functionResponses", JSONArray().put(answer))).toString()
                    )
                }
                continue
            }
            if (name == "check_gmail") {
                thread(name = "check-gmail") {
                    val onlyUnread = args?.optBoolean("unread_only", true) ?: true
                    val query = args?.optString("query", "") ?: ""
                    val includeSpam = args?.optBoolean("include_spam", false) ?: false
                    val queryOverride = query.ifBlank { if (includeSpam) "in:spam" else null }
                    val toolArgs = JSONObject()
                        .put("only_unread", onlyUnread)
                        .put("query", queryOverride ?: "")
                        .put("include_spam", includeSpam)
                    val result = try {
                        onGmail?.invoke(toolArgs) ?: "L'intégration Gmail n'est pas connectée."
                    } catch (e: Exception) {
                        "Erreur lors de la consultation des e-mails : ${e.message}"
                    }
                    val answer = JSONObject()
                        .put("name", name)
                        .put("response", JSONObject().put("result", result))
                    if (call.has("id")) answer.put("id", call.getString("id"))
                    webSocket.send(
                        JSONObject().put("toolResponse", JSONObject().put("functionResponses", JSONArray().put(answer))).toString()
                    )
                }
                continue
            }
            if (name == "manage_gmail") {
                thread(name = "manage-gmail") {
                    val result = try {
                        onGmailManage?.invoke(args) ?: "L'intégration de gestion Gmail n'est pas connectée."
                    } catch (e: Exception) {
                        "Erreur lors de la gestion Gmail : ${e.message}"
                    }
                    val answer = JSONObject()
                        .put("name", name)
                        .put("response", JSONObject().put("result", result))
                    if (call.has("id")) answer.put("id", call.getString("id"))
                    webSocket.send(
                        JSONObject().put("toolResponse", JSONObject().put("functionResponses", JSONArray().put(answer))).toString()
                    )
                }
                continue
            }
            if (name == "turn_head") {
                // Answered once the head has got there, so a "look" right after sees the new view
                onCommand?.invoke(name, args)
                thread(name = "turn-head") {
                    Thread.sleep(1200)
                    val result = if (args.optString("direction") == "me") {
                        // It may have to look for them: wait up to 8 more seconds
                        var waited = 0
                        while (!seesThem() && waited < 8000) {
                            Thread.sleep(250)
                            waited += 250
                        }
                        if (seesThem()) "Tu as trouvé la personne : tu es face à elle maintenant." else
                            "Tu as regardé autour de toi mais tu ne la vois pas. Dis-le, et demande-lui de se mettre devant toi ou de dire où elle est."
                    } else {
                        "C'est fait, tu regardes vers son ${args.optString("direction")}. Dis un mot au maximum."
                    }
                    val answer = JSONObject()
                        .put("name", name)
                        .put("response", JSONObject().put("result", result))
                    if (call.has("id")) answer.put("id", call.getString("id"))
                    webSocket.send(
                        JSONObject().put("toolResponse", JSONObject().put("functionResponses", JSONArray().put(answer))).toString()
                    )
                }
                continue
            }
            if (name == "check_view") {
                val answer = JSONObject()
                    .put("name", name)
                    .put("response", JSONObject().put("result", presence()))
                if (call.has("id")) answer.put("id", call.getString("id"))
                answers.put(answer)
                continue
            }
            if (name == "leave_message" || name == "get_messages") {
                val result = if (name == "leave_message") {
                    val to = args.optString("to").trim()
                    val text = args.optString("message").trim()
                    if (to.isEmpty() || text.isEmpty()) {
                        "Demande pour qui c'est et quoi dire."
                    } else {
                        settings.addMessage(to, args.optString("from").trim().ifBlank { settings.userName.ifBlank { "quelqu'un" } }, text)
                        "Enregistré. Tu le diras à $to quand tu la verras ou qu'elle le demandera."
                    }
                } else {
                    val list = settings.takeMessages(args.optString("name"))
                    if (list.isEmpty()) "Aucun message pour elle." else "Transmets-les maintenant, naturellement (de qui, à peu près quand) : " +
                        list.joinToString(" ") { "De ${it.from} (${ago(it.at)}) : « ${it.text} »." }
                }
                val answer = JSONObject()
                    .put("name", name)
                    .put("response", JSONObject().put("result", result))
                if (call.has("id")) answer.put("id", call.getString("id"))
                answers.put(answer)
                continue
            }
            if (name == "search_diary") {
                val answer = JSONObject()
                    .put("name", name)
                    .put("response", JSONObject().put("result", searchDiary(args.optString("words"))))
                if (call.has("id")) answer.put("id", call.getString("id"))
                answers.put(answer)
                continue
            }
            if (name == "set_reminder" || name == "cancel_reminder") {
                val result = if (name == "set_reminder") setReminder(args) else cancelReminder(args)
                onRemindersChanged?.invoke()
                val answer = JSONObject()
                    .put("name", name)
                    .put("response", JSONObject().put("result", result))
                if (call.has("id")) answer.put("id", call.getString("id"))
                answers.put(answer)
                continue
            }
            when (name) {
                "express" -> {
                    val chosen = args.optString("expression")
                    if (chosen in EXPRESSIONS) showExpression(chosen)
                }
                "set_hobby" -> {
                    val newHobby = args.optString("hobby").trim()
                    if (newHobby.isNotEmpty()) settings.hobby = newHobby
                }
                "log_moment" -> {
                    val note = args.optString("note").trim()
                    if (note.isNotEmpty()) settings.addMoment(note)
                }
                "set_birthday" -> {
                    val month = args.optInt("month")
                    val day = args.optInt("day")
                    if (month in 1..12 && day in 1..31) {
                        settings.birthday = String.format(Locale.US, "%02d-%02d", month, day)
                    }
                }
                "remember" -> {
                    val note = args.optString("note").trim()
                    if (note.isNotEmpty()) settings.addMemory(note)
                }
                "forget" -> {
                    notesAtStart.getOrNull(args.optInt("number") - 1)?.let { settings.removeMemory(it) }
                }
                "set_user_name" -> {
                    val newName = args.optString("name").trim()
                    if (newName.isNotEmpty()) settings.userName = newName
                }
                else -> onCommand?.invoke(name, args)
            }
            // SILENT: Gemini doesn't need to say anything about it
            val answer = JSONObject()
                .put("name", name)
                .put("response", JSONObject().put("result", "ok").put("scheduling", "SILENT"))
            if (call.has("id")) answer.put("id", call.getString("id"))
            answers.put(answer)
        }
        if (answers.length() > 0) {
            webSocket.send(
                JSONObject().put("toolResponse", JSONObject().put("functionResponses", answers)).toString()
            )
        }
    }

    // Works out when a reminder is due, saves it, and says what was set (for Gemini to confirm)
    private fun setReminder(args: JSONObject): String {
        val what = args.optString("what").trim().ifBlank { "Minuteur" }
        val now = java.time.ZonedDateTime.now()
        val due = when {
            args.has("in_minutes") -> now.plusSeconds((args.optDouble("in_minutes", 0.0) * 60).toLong())
            args.has("at") -> {
                val time = try {
                    java.time.LocalTime.parse(args.optString("at").trim())
                } catch (e: Exception) {
                    return "Impossible de comprendre l'heure. Redemande-lui."
                }
                var at = now.with(time).withSecond(0).withNano(0)
                if (!at.isAfter(now)) at = at.plusDays(1)  // that time has passed today: tomorrow
                at
            }
            else -> return "Aucune heure n'a été donnée. Demande-lui quand."
        }
        if (!due.isAfter(now)) return "Cette heure est déjà passée ou c'est maintenant. Redemande-lui."
        settings.addReminder(due.toInstant().toEpochMilli(), what)
        val clock = DateTimeFormatter.ofPattern("EEEE HH:mm", Locale.FRENCH).format(due)
        return "Programmé : « $what » à $clock. Confirme-le brièvement."
    }

    private fun cancelReminder(args: JSONObject): String {
        val words = args.optString("what").trim().lowercase()
        val pending = settings.reminderList()
        val gone = if (words == "all" || words == "tous" || words == "tout") pending else pending.filter { it.second.lowercase().contains(words) }
        if (gone.isEmpty()) return "Aucun rappel correspondant. En attente : ${pending.joinToString { it.second }.ifEmpty { "aucun" }}"
        gone.forEach { settings.removeReminder(it) }
        return "Annulé : ${gone.joinToString { it.second }}."
    }

    // Takes a photo, shows it to Gemini, then tells Gemini the look is done.
    // Looking down: the eyes look down and, with a neck, the head tilts down to the desk first.
    private fun lookAndAnswer(webSocket: WebSocket, call: JSONObject, down: Boolean) {
        val tilting = down && canLookDown()
        // eyes widen (or look down): a visible sign it's taking a photo
        if (down) showExpression("looking_down", 4000) else showExpression("looking")
        status = "Je regarde…"
        val askCamera = onLook
        if (askCamera == null) {
            answerLook(webSocket, call, "Ta caméra n'est pas disponible pour le moment.")
            return
        }
        val takePhoto = {
            askCamera(true) { photo ->
                if (webSocket != socket) return@askCamera  // the conversation ended meanwhile
                val what = when {
                    tilting -> "avec la tête inclinée vers son bureau"
                    down -> "droit devant (tu n'as pas de cou pour incliner la tête vers le bas, le bureau n'est donc peut-être pas visible)"
                    else -> "droit devant, vers la personne"
                }
                // The photo goes into the conversation first, then the answer that it's there
                if (photo != null) showPhoto(webSocket, photo, "Voici la photo que tu viens de prendre avec ta caméra, $what.")
                val result = if (photo == null) {
                    "Tu n'as pas pu prendre de photo : ta caméra n'est pas disponible en ce moment. Dis à la personne " +
                        "que tu ne peux pas voir pour le moment. Ne décris rien."
                } else {
                    "La photo que tu viens de prendre ($what) se trouve dans la conversation juste au-dessus. $PHOTO_RULES" +
                        if (down && !tilting) " Si son bureau n'est pas sur la photo, dis à la personne que tu ne peux " +
                            "pas le voir d'ici et propose-lui de regarder si elle soulève les objets vers toi." else ""
                }
                answerLook(webSocket, call, result)
                status = "À l'écoute… (touche pour arrêter)"
            }
        }
        if (tilting) {
            // Give the head a moment to get there before taking the photo
            thread(name = "look-down") {
                Thread.sleep(1200)
                takePhoto()
            }
        } else {
            takePhoto()
        }
    }

    // Screen looks are offered when it can turn to the screen (neck) or has Orbit Desk set up
    private fun canSeeScreens() = settings.screenLookOn &&
        (usingDesk() || settings.neckOn)

    private fun usingDesk() = settings.deskOn && settings.deskScreen && settings.deskAddress.isNotBlank()

    // Looks at the computer screen: with Orbit Desk if it's set up, otherwise by turning the
    // head to the screen and taking a sharp photo with its own camera
    private fun lookAtScreen(webSocket: WebSocket, call: JSONObject) {
        if (usingDesk()) {
            lookAtScreenWithDesk(webSocket, call)
            return
        }
        screenProblem()?.let { problem ->
            answerLook(webSocket, call, "Tu ne peux pas regarder l'écran pour le moment : $problem. Dis-le brièvement.", "look_at_screen")
            return
        }
        val askCamera = onScreenPhoto
        if (askCamera == null) {
            answerLook(webSocket, call, "Ta caméra n'est pas disponible pour l'instant.", "look_at_screen")
            return
        }
        // The head turns to the screen (see Neck) and holds while the photo is taken; the back
        // camera takes a little longer (switching cameras, focusing)
        showExpression("looking_screen", if (settings.screenSpotBack) 6500 else 4500)
        status = "Observation de ton écran…"
        thread(name = "look-screen") {
            Thread.sleep(1500)  // let the head get there and the camera settle
            askCamera { photo ->
                if (webSocket != socket) return@askCamera
                val camera = if (settings.screenSpotBack) "la caméra à l'arrière de ta tête" else "ta caméra"
                if (photo != null) {
                    showPhoto(webSocket, photo, "Voici la photo de son écran d'ordinateur que tu viens de prendre avec $camera.")
                }
                answerLook(
                    webSocket, call,
                    if (photo != null) "La photo de son écran (prise avec $camera, avec un certain angle) se trouve " +
                        "dans la conversation juste au-dessus. $PHOTO_RULES Les petits textes de biais sont souvent " +
                        "illisibles : si tu ne peux pas lire quelque chose avec certitude, dis-le et demande à la personne " +
                        "de zoomer ou de le lire à voix haute. Si la photo ne montre aucun écran, dis-le-lui et propose " +
                        "de chercher à nouveau son écran (find_screen)."
                    else "Tu n'as pas pu prendre de photo : ta caméra n'est pas disponible pour l'instant. Dis à la personne " +
                        "que tu ne peux pas voir l'écran en ce moment. Ne décris rien.",
                    "look_at_screen"
                )
                status = "À l'écoute… (touche pour arrêter)"
            }
        }
    }

    // Fetches a picture of the computer screen from Orbit Desk and shows it to Gemini.
    // The eyes (and head) glance toward the computer while it looks.
    private fun lookAtScreenWithDesk(webSocket: WebSocket, call: JSONObject) {
        showExpression(if (settings.deskOnLeft) "looking_screen_left" else "looking_screen_right", 3000)
        status = "Observation de ton écran…"
        thread(name = "look-screen") {
            val picture = desk?.screenshot() ?: Result.failure(Exception("Orbit Desk n'est pas configuré"))
            if (webSocket != socket) return@thread  // the conversation ended meanwhile
            picture.onSuccess { jpeg ->
                showPhoto(webSocket, jpeg, "Voici une capture d'écran de son ordinateur, prise à l'instant.")
            }
            val result = picture.fold(
                onSuccess = { "La capture d'écran de son ordinateur se trouve dans la conversation juste au-dessus. $PHOTO_RULES" },
                onFailure = { "Tu n'as pas pu voir l'écran : ${it.message}. Dis-le brièvement. Ne décris rien." }
            )
            answerLook(webSocket, call, result, "look_at_screen")
            status = "À l'écoute… (touche pour arrêter)"
        }
    }

    // Puts a photo into the conversation, in order, so Gemini has it before it's told the look is
    // done. (Sent as live video instead, a photo can arrive after Gemini has already started
    // answering: live video is a separate stream, with no guarantee about what comes first.)
    // turnComplete=false: it's context for the answer that follows, not a new question.
    private fun showPhoto(webSocket: WebSocket, jpeg: ByteArray, caption: String) {
        ConvoLog.photo("$caption (${jpeg.size / 1024} KB)")
        val data = Base64.encodeToString(jpeg, Base64.NO_WRAP)
        val turn = JSONObject().put("role", "user").put(
            "parts", JSONArray()
                .put(JSONObject().put("text", "($caption)"))
                .put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", data)))
        )
        webSocket.send(
            JSONObject().put(
                "clientContent", JSONObject().put("turns", JSONArray().put(turn)).put("turnComplete", false)
            ).toString()
        )
    }

    private fun answerLook(webSocket: WebSocket, call: JSONObject, result: String, tool: String = "look") {
        val answer = JSONObject()
            .put("name", tool)
            .put("response", JSONObject().put("result", result))
        if (call.has("id")) answer.put("id", call.getString("id"))
        webSocket.send(
            JSONObject().put(
                "toolResponse", JSONObject().put("functionResponses", JSONArray().put(answer))
            ).toString()
        )
    }

    private fun ended(webSocket: WebSocket, why: String, transient: Boolean = false) {
        if (webSocket != socket) return
        socket = null
        val text = why.lowercase()
        val isQuota = "quota" in text || "exhausted" in text || "rate" in text || "429" in text || quotaExhausted
        if (isQuota) {
            quotaExhausted = true
            quotaMessage = "Quotas Gemini épuisés"
        }
        // Refused before it got going: first try without the newer features, then without
        // web search (Google's examples say search may not combine with other tools)
        if (!ready && usingNatural && offlineAt < System.currentTimeMillis() - 2000 && !isQuota) {
            naturalAccepted = false
            continuing = true
            start()
            status = "Connexion…"
            return
        }
        if (!ready && usingSearch && offlineAt < System.currentTimeMillis() - 2000 && !isQuota) {  // there are always other tools now (voice commands)
            searchAccepted = false
            continuing = true
            start()
            status = "Connexion sans recherche web…"
            return
        }
        // A hiccup on Google's side or the network: quietly try again (twice at most), carrying
        // on the same conversation if it had started
        if (transient && retries < 2 && !isQuota) {
            retries++
            ready = false
            speaker.stop()
            retryPending = true
            status = "Google perdu un instant. Nouvelle tentative…"
            val wait = if (retries == 1) 1500L else 4000L
            thread(name = "gemini-retry") {
                Thread.sleep(wait)
                if (retryPending && socket == null) {
                    retryPending = false
                    continuing = true
                    start()
                }
            }
            return
        }
        retries = 0
        ready = false
        resumeHandle = null
        greeting = null
        wokenByName = false
        muteUntil = 0L
        synchronized(earlySound) { earlySound.clear() }
        speaker.stop()
        speaker.endConversation()
        ConvoLog.end(why)
        val explicitMessage = if (isQuota) "Quotas Gemini épuisés · réessaie plus tard" else why
        status = "$explicitMessage  ·  $TAP_HINT"
    }

    // What went wrong, in plain words (the details go to the log)
    private fun friendlyReason(code: Int, detail: String): String {
        val text = detail.lowercase()
        val isQuota = "quota" in text || "exhausted" in text || "rate" in text || code == 429
        if (isQuota) {
            quotaExhausted = true
            quotaMessage = "Quotas Gemini épuisés"
        }
        return when {
            code == 1000 -> "À bientôt"
            isQuota -> "Quotas Gemini épuisés · réessaie plus tard"
            "api key" in text || "permission" in text || code == 401 || code == 403 ->
                "Ma clé ne fonctionne pas. Vérifie les paramètres (appui long)"
            "model" in text && ("not found" in text || "not supported" in text) ->
                "Google a changé quelque chose de son côté. Une mise à jour d'Orbit devrait corriger ça"
            code == 1011 || code == 1013 || code >= 500 -> "Google a un petit souci. Réessaie dans un instant"
            "timeout" in text || "timed out" in text -> "Google met trop de temps à répondre. Réessaie dans une minute"
            else -> "J'ai perdu la connexion avec Google"
        }
    }
}

// Asks Google whether a key works, without starting a conversation.
// The answer arrives on a background thread.
fun testKey(key: String, done: (String) -> Unit) {
    thread(name = "key-test") {
        val answer = try {
            val request = Request.Builder()
                .url("https://generativelanguage.googleapis.com/v1beta/models")
                .header("x-goog-api-key", key.trim())
                .build()
            OkHttpClient().newCall(request).execute().use { response ->
                when (response.code) {
                    200 -> "✓ La clé fonctionne"
                    400, 401, 403 -> "✗ Google indique que cette clé n'est pas valide"
                    else -> "✗ Google a répondu avec l'erreur ${response.code}"
                }
            }
        } catch (e: Exception) {
            "✗ Impossible de joindre Google : ${e.message ?: e.javaClass.simpleName}"
        }
        done(answer)
    }
}
