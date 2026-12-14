package com.example.companion2

import android.util.Log
import java.time.LocalDate
import kotlin.concurrent.thread
import org.json.JSONObject

// La vie propre d'Orbit entre les conversations. Une fois par jour, lorsqu'il est inactif, il fait
// ses « devoirs » sur son passe-temps : il demande à Gemini (avec recherche sur le web, pour que les
// faits soient réels) d'apprendre une nouvelle chose et d'écrire une courte entrée de journal à ce sujet.
// Son passe-temps et son journal sont conservés sur le téléphone et partagés avec lui au début de chaque
// conversation, pour qu'il puisse te raconter ce qu'il a fait. Les centres d'intérêt peuvent évoluer avec le temps,
// et tu peux suggérer un nouveau passe-temps au cours d'une conversation.
class InnerLife(private val settings: Settings, private val currentKey: () -> String) {
    @Volatile var status = ""        // affiché sur l'onglet Mémoire
    @Volatile private var working = false

    // Vrai une fois par jour : lorsqu'il est activé, qu'il a une clé, et qu'il n'a pas encore fait ses devoirs du jour
    fun homeworkDue() = settings.innerLifeOn && !working && currentKey().isNotBlank() &&
        settings.lastHomework != LocalDate.now().toString() && System.currentTimeMillis() >= retryAt

    // Après un essai infructueux (souvent la limite quotidienne gratuite de Gemini), attendre quelques heures avant le prochain,
    // au lieu de redemander toutes les 30 secondes
    @Volatile private var retryAt = 0L

    fun doHomework() {
        if (working) return
        val key = currentKey()
        if (key.isBlank()) {
            status = "Besoin d'une clé API Gemini d'abord"
            return
        }
        working = true
        status = "Fais mes devoirs…"
        thread(name = "homework") {
            try {
                val reply = try {
                    GeminiText.askOrThrow(key, homeworkPrompt(), withSearch = true)
                } catch (e: Exception) {
                    val msg = e.message.orEmpty().lowercase()
                    val isSearchUnsupported = "search" in msg || "tool" in msg || "googlesearch" in msg
                    if (isSearchUnsupported) {
                        GeminiText.askOrThrow(key, homeworkPrompt(), withSearch = false)
                    } else {
                        throw e
                    }
                }
                val json = JSONObject(reply.substring(reply.indexOf('{'), reply.lastIndexOf('}') + 1))
                val hobby = json.optString("hobby").trim()
                val entry = json.optString("entry").trim()
                if (hobby.isNotEmpty()) settings.hobby = hobby
                if (entry.isNotEmpty()) settings.addJournal(entry)
                settings.lastHomework = LocalDate.now().toString()
                status = "Terminé pour aujourd'hui"
            } catch (e: Exception) {
                Log.e("Orbit", "Devoirs échoués", e)
                val msg = e.message.orEmpty().lowercase()
                val isQuota = ((e is GeminiHttpException && e.statusCode == 429) ||
                    "429" in msg || "resource_exhausted" in msg || "quota" in msg || "rate limit" in msg || "rate" in msg || "exhausted" in msg) && "aucune réponse" !in msg
                if (isQuota) {
                    retryAt = System.currentTimeMillis() + 6 * 60 * 60 * 1000L
                    status = "Quotas Gemini épuisés · devoirs reportés"
                } else {
                    retryAt = System.currentTimeMillis() + 15 * 60 * 1000L
                    status = "Erreur devoirs : ${e.message ?: e.javaClass.simpleName}"
                }
            } finally {
                working = false
            }
        }
    }

    private fun homeworkPrompt() = buildString {
        append("Tu es ${settings.companionName.ifBlank { "Orbit" }}, un petit compagnon de bureau : ")
        append("deux yeux ronds sur l'écran d'un téléphone sur le bureau de quelqu'un. ")
        append("Entre deux conversations, tu as ta propre petite vie, et aujourd'hui c'est l'heure des devoirs.\n\n")
        if (settings.hobby.isBlank()) {
            append(
                "Tu n'as pas encore de passe-temps. Choisis-en un qui convient à un petit compagnon de bureau curieux " +
                    "et sur lequel tu peux apprendre en ligne (par exemple l'astronomie, les chants d'oiseaux, " +
                    "l'origami, l'histoire des horloges, la cuisine du monde entier).\n"
            )
        } else {
            append("Ton passe-temps est : ${settings.hobby}.\n")
        }
        val recent = settings.journalNotes().takeLast(8)
        if (recent.isNotEmpty()) {
            append("Ton journal récent :\n")
            recent.forEach { append("- $it\n") }
        }
        append(
            "\nAujourd'hui, apprends une nouvelle chose réelle et intéressante sur ton passe-temps (fais une recherche sur le web) qui " +
                "n'est pas déjà dans ton journal. Rédige ensuite une entrée de journal de 2 ou 3 phrases courtes et décontractées, " +
                "à la première personne, sur ce que tu me dis de ton expérience. " +
                "De temps en temps, les centres d'intérêt évoluent : si cela te semble naturel, tu peux passer à un nouveau " +
                "passe-temps connexe et le mentionner dans ton entrée.\n\n"
        )
        append("Réponds uniquement avec ce JSON : {\"hobby\": \"ton passe-temps actuel\", \"entry\": \"l'entrée de journal d'aujourd'hui\"}")
    }
}
