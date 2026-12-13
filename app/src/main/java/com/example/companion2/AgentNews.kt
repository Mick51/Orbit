package com.example.companion2

import android.util.Log
import kotlin.concurrent.thread

// Nouvelles provenant d'agents de codage et de scripts sur ton ordinateur (« la compilation est terminée », « j'ai besoin de ta
// décision »), via Orbit Desk. N'importe quel agent peut les envoyer : via MCP (Antigravity, Cursor,
// Codex, Claude Code…), une commande ou une requête web locale. Voir desk/README.md.
//
// Orbit maintient une requête ouverte vers Orbit Desk (« du nouveau ? »), qui répond dès que des nouvelles
// arrivent. Si tu es à ton bureau, Orbit te regarde et te le dit ; si tu es absent, il les conserve
// et te le dit lorsqu'il te voit la prochaine fois.
class AgentEvent(
    val id: Long,
    val kind: String,     // "done", "needs_input", "failed", "info", ou "express" (une réaction seulement)
    val message: String,  // court, déjà nettoyé par Orbit Desk
    val source: String,   // d'où ça vient, ex. "Codex" (peut être vide)
    val move: String      // pour "express" : quelle réaction
)

class AgentBatch(val events: List<AgentEvent>, val next: Long, val boot: String)

// Nouvelles en attente d'être racontées, et si un agent t'attend (le bord des yeux brille en bleu)
object AgentNews {
    private val pending = mutableListOf<AgentEvent>()
    @Volatile var needsYouSince = 0L
    @Volatile var firstWaitingSince = 0L  // quand les plus anciennes nouvelles en attente sont arrivées

    fun add(event: AgentEvent) = synchronized(pending) {
        if (pending.isEmpty()) firstWaitingSince = System.currentTimeMillis()
        pending.add(event)
        if (pending.size > 20) pending.removeAt(0)
        if (event.kind == "needs_input") needsYouSince = System.currentTimeMillis()
    }

    fun count() = synchronized(pending) { pending.size }

    fun takeAll(): List<AgentEvent> = synchronized(pending) {
        pending.toList().also {
            pending.clear()
            needsYouSince = 0L
            firstWaitingSince = 0L
        }
    }

    fun needsYou() = needsYouSince != 0L

    // Ce qu'Orbit dit, en une ou deux phrases courtes
    fun spoken(news: List<AgentEvent>, away: Boolean): String {
        fun who(e: AgentEvent) = e.source.ifBlank { "Ton agent" }
        fun one(e: AgentEvent, withMessage: Boolean): String {
            val m = if (withMessage) e.message.trim() else ""
            // Se termine par le point d'interrogation, d'exclamation ou un point du message, ou un point final
            val said = if (m.isEmpty() || m.last() in ".?!…") m else "$m."
            return when (e.kind) {
                "done" -> if (m.isNotEmpty()) "${who(e)} a terminé : $said" else "${who(e)} a terminé."
                "needs_input" -> if (m.isNotEmpty()) "${who(e)} a besoin de toi : $said" else "${who(e)} a besoin de toi."
                "failed" -> if (m.isNotEmpty()) "${who(e)} a rencontré un problème : $said" else "${who(e)} a rencontré un problème."
                else -> if (m.isNotEmpty()) "${who(e)} dit : $said" else "Actualités de ${who(e)}."
            }
        }
        if (news.size == 1) return (if (away) "Pendant ton absence : " else "") + one(news[0], true)
        // Plusieurs : ce qui compte le plus en premier, sans les détails (sauf un qui a besoin de toi)
        val order = listOf("needs_input", "failed", "done", "info")
        val sorted = news.sortedBy { order.indexOf(it.kind).let { i -> if (i < 0) 9 else i } }
        val first = one(sorted[0], sorted[0].kind == "needs_input")
        val rest = sorted.drop(1).take(2).joinToString(" ") { one(it, false) }
        val more = sorted.size - 3
        return (if (away) "Pendant ton absence : " else "") + "$first $rest" +
            if (more > 0) " Et $more autres." else ""
    }
}

// La connexion à Orbit Desk pour les actualités des agents. S'exécute tant qu'Orbit Desk est jumelé et que les actualités
// d'agents sont activées ; attend et réessaie (jusqu'à toutes les 30 secondes) lorsque l'ordinateur est inaccessible.
class AgentBridge(
    private val settings: Settings,
    private val desk: DeskLink,
    private val status: () -> Map<String, String>,  // est-ce que quelqu'un est au bureau, est-ce endormi…
    private val onNews: (List<AgentEvent>) -> Unit
) {
    @Volatile private var running = false

    // Jumelé (un secret), ou jumelé à l'ancienne (un code), qui affiche ensuite "Appuyer à nouveau sur Jumeler"
    private fun wanted() = settings.deskOn && settings.agentsOn && settings.deskAddress.isNotBlank() &&
        (settings.deskSecret.isNotBlank() || settings.deskCode.isNotBlank())

    fun start() {
        if (running) return
        running = true
        thread(name = "agent-news", isDaemon = true) {
            var wait = 2000L
            var connected = false
            while (running) {
                if (!wanted()) {
                    desk.agentState = "Désactivé"
                    connected = false
                    Thread.sleep(3000)
                    continue
                }
                if (!connected) desk.agentState = "Connexion…"
                val since = settings.agentSince.toLongOrNull() ?: 0L
                desk.events(since, settings.agentBoot, status(), quick = !connected).fold(
                    onSuccess = { batch ->
                        if (batch.boot != settings.agentBoot) settings.agentBoot = batch.boot
                        if (batch.next.toString() != settings.agentSince) settings.agentSince = batch.next.toString()
                        desk.agentState = "✓ Connecté : les agents sur ${settings.deskName.ifBlank { "l'ordinateur" }} peuvent l'atteindre"
                        connected = true
                        wait = 2000L
                        if (batch.events.isNotEmpty()) {
                            try {
                                onNews(batch.events)
                            } catch (e: Exception) {
                                Log.e("Orbit", "Actualités des agents échouées", e)
                            }
                        }
                    },
                    onFailure = { e ->
                        desk.agentState = "Non connecté : ${e.message}"
                        connected = false
                        Thread.sleep(wait)
                        wait = (wait * 2).coerceAtMost(30_000L)
                    }
                )
            }
        }
    }

    fun stop() {
        running = false
    }
}
