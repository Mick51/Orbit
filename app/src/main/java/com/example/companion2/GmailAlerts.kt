package com.example.companion2

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.android.gms.auth.api.identity.AuthorizationClient
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Périmètre strict OAuth 2.0 pour la lecture seule de Gmail.
 */
const val GMAIL_READONLY_SCOPE = "https://www.googleapis.com/auth/gmail.readonly"

private fun logI(tag: String, msg: String) {
    runCatching { Log.i(tag, msg) }
}
private fun logD(tag: String, msg: String) {
    runCatching { Log.d(tag, msg) }
}
private fun logW(tag: String, msg: String, tr: Throwable? = null) {
    runCatching { if (tr != null) Log.w(tag, msg, tr) else Log.w(tag, msg) }
}
private fun logE(tag: String, msg: String) {
    runCatching { Log.e(tag, msg) }
}

/**
 * Représente un e-mail entrant ou récent.
 */
data class GmailMessage(
    val id: String,
    val sender: String,
    val subject: String,
    val body: String = "",
    val isUnread: Boolean = true,
    val labels: List<String> = emptyList(),
    val headers: Map<String, String> = emptyMap()
)

/**
 * Alerte e-mail concise prête à être transmise à l'utilisateur.
 */
data class GmailAlert(
    val id: String,
    val sender: String,
    val subject: String,
    val isUrgent: Boolean = false
)

/**
 * Service de vérification et d'évaluation des e-mails Gmail avec authentification OAuth 2.0 (gmail.readonly)
 * via AuthorizationClient (Google Identity Services) et règles de filtrage configurables.
 */
class GmailAlerts(
    private val settings: Settings,
    private val context: Context? = null
) {
    private val notifiedIds = mutableSetOf<String>()
    private val pendingInbox = mutableListOf<GmailMessage>()
    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    var inboxProvider: (() -> List<GmailMessage>)? = null

    /**
     * Mémorise un identifiant comme déjà notifié.
     */
    fun markNotified(id: String) {
        synchronized(notifiedIds) {
            notifiedIds.add(id)
        }
    }

    /**
     * Vérifie si un identifiant a déjà été notifié.
     */
    fun isNotified(id: String): Boolean {
        return synchronized(notifiedIds) {
            notifiedIds.contains(id)
        }
    }

    /**
     * Réinitialise la liste des identifiants notifiés.
     */
    fun clearNotified() {
        synchronized(notifiedIds) {
            notifiedIds.clear()
        }
    }

    /**
     * Ajoute un e-mail entrant dans la file d'attente (utile pour les tests ou les notifications poussées).
     */
    fun addIncomingEmail(email: GmailMessage) {
        synchronized(pendingInbox) {
            pendingInbox.add(email)
        }
    }

    /**
     * Indique si un jeton d'accès ou de rafraîchissement OAuth est disponible.
     */
    fun isAuthorized(): Boolean {
        if (settings.gmailAccessToken.isNotBlank()) {
            val expiresAt = settings.gmailTokenExpires.toLongOrNull() ?: 0L
            if (expiresAt == 0L || System.currentTimeMillis() < expiresAt) {
                return true
            }
        }
        return settings.gmailRefreshToken.isNotBlank()
    }

    /**
     * Efface les identifiants OAuth et réinitialise l'état d'authentification.
     */
    fun clearOAuth() {
        settings.gmailAccessToken = ""
        settings.gmailRefreshToken = ""
        settings.gmailTokenExpires = ""
        settings.gmailUserEmail = ""
        clearNotified()
        logI("GmailAlerts", "Session OAuth Gmail réinitialisée (jetons effacés)")
    }

    /**
     * Efface le jeton d'accès en mémoire et réinitialise les paramètres.
     */
    fun clearToken(
        token: String? = null,
        context: Context? = this.context,
        onComplete: (() -> Unit)? = null
    ) {
        settings.gmailAccessToken = ""
        settings.gmailTokenExpires = ""
        logI("GmailAlerts", "Jeton d'accès Gmail réinitialisé")
        onComplete?.invoke()
    }

    /**
     * Déconnecte l'accès Gmail en effaçant les jetons et en réinitialisant la session.
     */
    fun revokeAccess(context: Context? = this.context, onComplete: (() -> Unit)? = null) {
        val currentToken = settings.gmailAccessToken
        clearToken(currentToken, context) {
            clearOAuth()
            logI("GmailAlerts", "Accès Gmail révoqué et session réinitialisée")
            onComplete?.invoke()
        }
    }

    /**
     * Enregistre manuellement ou après flux OAuth les jetons d'accès et de rafraîchissement.
     * Les jetons ne sont jamais consignés dans Logcat ou ConvoLog.
     */
    fun saveTokens(
        accessToken: String,
        refreshToken: String = "",
        expiresInSeconds: Long = 3600,
        userEmail: String = ""
    ) {
        settings.gmailAccessToken = accessToken
        if (refreshToken.isNotBlank()) {
            settings.gmailRefreshToken = refreshToken
        }
        val expiresMs = System.currentTimeMillis() + (expiresInSeconds * 1000L)
        settings.gmailTokenExpires = expiresMs.toString()
        if (userEmail.isNotBlank()) {
            settings.gmailUserEmail = userEmail
        }
        logI("GmailAlerts", "Jetons OAuth Gmail enregistrés en toute sécurité")
    }

    /**
     * Demande l'autorisation OAuth via Google Identity Services AuthorizationClient.
     */
    fun requestAuthorization(
        onResolutionNeeded: (PendingIntent) -> Unit,
        onResult: (Result<String>) -> Unit
    ) {
        requestAuthorization(this.context, onResolutionNeeded, onResult)
    }

    /**
     * Demande l'autorisation OAuth via Google Identity Services AuthorizationClient avec Context explicite.
     */
    fun requestAuthorization(
        context: Context?,
        onResolutionNeeded: (PendingIntent) -> Unit,
        onResult: (Result<String>) -> Unit
    ) {
        val ctx = context ?: this.context
        if (ctx == null) {
            val err = IllegalStateException("Context non disponible pour AuthorizationClient")
            logW("OrbitGmail", "requestAuthorization échec: Context null", err)
            onResult(Result.failure(err))
            return
        }

        try {
            val request = AuthorizationRequest.builder()
                .setRequestedScopes(listOf(Scope(GMAIL_READONLY_SCOPE)))
                .build()

            Identity.getAuthorizationClient(ctx)
                .authorize(request)
                .addOnSuccessListener { result ->
                    if (result.hasResolution()) {
                        val pendingIntent = result.pendingIntent
                        if (pendingIntent != null) {
                            logI("OrbitGmail", "requestAuthorization: Résolution requise, PendingIntent fourni")
                            onResolutionNeeded(pendingIntent)
                        } else {
                            val err = IllegalStateException("Résolution requise mais PendingIntent absent")
                            logW("OrbitGmail", "requestAuthorization échec: PendingIntent null malgré hasResolution=true", err)
                            onResult(Result.failure(err))
                        }
                    } else {
                        val token = result.accessToken
                        if (!token.isNullOrBlank()) {
                            saveTokens(accessToken = token)
                            fetchUserProfileEmail(ctx)
                            logI("OrbitGmail", "requestAuthorization: Jeton d'accès direct obtenu")
                            onResult(Result.success(token))
                        } else {
                            val err = IllegalStateException("Aucun jeton d'accès retourné")
                            logW("OrbitGmail", "requestAuthorization échec: Jeton d'accès vide", err)
                            onResult(Result.failure(err))
                        }
                    }
                }
                .addOnFailureListener { exception ->
                    logE("GmailAlerts", "Échec requestAuthorization: ${exception.javaClass.simpleName}")
                    logW(
                        "OrbitGmail",
                        "requestAuthorization failure listener (exception=${exception.javaClass.simpleName}, cause=${exception.cause}): ${exception.message}",
                        exception
                    )
                    onResult(Result.failure(exception))
                }
        } catch (e: Exception) {
            logE("GmailAlerts", "Exception lors de requestAuthorization: ${e.javaClass.simpleName}")
            logW(
                "OrbitGmail",
                "requestAuthorization exception (exception=${e.javaClass.simpleName}, cause=${e.cause}): ${e.message}",
                e
            )
            onResult(Result.failure(e))
        }
    }

    /**
     * Traite le résultat de l'Intent de consentement d'autorisation Google Identity.
     */
    fun handleAuthorizationResult(data: Intent?): Result<String> {
        return handleAuthorizationResult(data, this.context)
    }

    /**
     * Traite le résultat de l'Intent de consentement avec un Context spécifique.
     */
    fun handleAuthorizationResult(data: Intent?, context: Context?): Result<String> {
        if (data == null) {
            val err = IllegalArgumentException("Intent de résultat null")
            logW("OrbitGmail", "handleAuthorizationResult échec: Intent de résultat null (intentDataPresent=false)")
            return Result.failure(err)
        }
        val ctx = context ?: this.context
        if (ctx == null) {
            val err = IllegalStateException("Context non disponible pour la résolution")
            logW("OrbitGmail", "handleAuthorizationResult échec: Context null (intentDataPresent=true)")
            return Result.failure(err)
        }
        return try {
            val authorizationResult = Identity.getAuthorizationClient(ctx).getAuthorizationResultFromIntent(data)
            val token = authorizationResult.accessToken
            if (!token.isNullOrBlank()) {
                saveTokens(accessToken = token)
                fetchUserProfileEmail(ctx)
                logI("OrbitGmail", "handleAuthorizationResult succès (intentDataPresent=true)")
                Result.success(token)
            } else {
                val err = IllegalStateException("Aucun jeton d'accès dans le résultat d'autorisation")
                logW("OrbitGmail", "handleAuthorizationResult échec: Jeton d'accès vide dans AuthorizationResult (intentDataPresent=true)")
                Result.failure(err)
            }
        } catch (e: Exception) {
            logE("GmailAlerts", "Exception extraction résultat d'autorisation: ${e.javaClass.simpleName}")
            logW(
                "OrbitGmail",
                "handleAuthorizationResult exception (intentDataPresent=true, exception=${e.javaClass.simpleName}, cause=${e.cause}): ${e.message}",
                e
            )
            Result.failure(e)
        }
    }

    /**
     * Génère l'URL d'autorisation OAuth 2.0 avec le périmètre strict gmail.readonly.
     */
    fun buildAuthorizationUrl(clientId: String, redirectUri: String = "urn:ietf:wg:oauth:2.0:oob"): String {
        val encodedScope = URLEncoder.encode(GMAIL_READONLY_SCOPE, "UTF-8")
        val encodedRedirect = URLEncoder.encode(redirectUri, "UTF-8")
        val encodedClientId = URLEncoder.encode(clientId, "UTF-8")
        return "https://accounts.google.com/o/oauth2/v2/auth?" +
                "client_id=$encodedClientId&" +
                "redirect_uri=$encodedRedirect&" +
                "response_type=code&" +
                "scope=$encodedScope&" +
                "access_type=offline&" +
                "prompt=consent"
    }

    /**
     * Échange un code d'autorisation OAuth 2.0 contre des jetons via l'endpoint Google Token.
     * Ne logge JAMAIS le code ni les jetons reçus.
     */
    fun exchangeAuthorizationCode(
        code: String,
        clientId: String,
        clientSecret: String = "",
        redirectUri: String = "urn:ietf:wg:oauth:2.0:oob"
    ): Boolean {
        if (code.isBlank() || clientId.isBlank()) return false
        return try {
            val bodyBuilder = FormBody.Builder()
                .add("code", code)
                .add("client_id", clientId)
                .add("redirect_uri", redirectUri)
                .add("grant_type", "authorization_code")

            if (clientSecret.isNotBlank()) {
                bodyBuilder.add("client_secret", clientSecret)
            }

            val request = Request.Builder()
                .url("https://oauth2.googleapis.com/token")
                .post(bodyBuilder.build())
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    logW("GmailAlerts", "Échec échange code OAuth Gmail: HTTP ${response.code}")
                    return false
                }
                val respStr = response.body?.string() ?: return false
                val json = JSONObject(respStr)
                val newAccess = json.optString("access_token", "")
                val newRefresh = json.optString("refresh_token", "")
                val expiresIn = json.optLong("expires_in", 3600L)

                if (newAccess.isNotBlank()) {
                    saveTokens(newAccess, newRefresh, expiresIn)
                    fetchUserProfileEmail(context)
                    logI("GmailAlerts", "Échange de code OAuth Gmail réussi")
                    true
                } else {
                    false
                }
            }
        } catch (e: Exception) {
            logE("GmailAlerts", "Exception lors de l'échange de code OAuth: ${e.javaClass.simpleName}")
            false
        }
    }

    /**
     * Rafraîchit le jeton d'accès si expiré en utilisant le jeton de rafraîchissement.
     * Ne logge JAMAIS les jetons.
     */
    fun refreshTokenIfNeeded(): String? {
        val currentAccess = settings.gmailAccessToken
        val expiresAt = settings.gmailTokenExpires.toLongOrNull() ?: 0L
        val now = System.currentTimeMillis()

        // Jeton encore valide (avec marge de 60 secondes)
        if (currentAccess.isNotBlank() && expiresAt > (now + 60_000L)) {
            return currentAccess
        }

        val refresh = settings.gmailRefreshToken
        if (refresh.isBlank()) {
            return if (currentAccess.isNotBlank()) currentAccess else null
        }

        val clientId = settings.gmailClientId
        val clientSecret = settings.gmailClientSecret

        return try {
            val bodyBuilder = FormBody.Builder()
                .add("grant_type", "refresh_token")
                .add("refresh_token", refresh)

            if (clientId.isNotBlank()) {
                bodyBuilder.add("client_id", clientId)
            }
            if (clientSecret.isNotBlank()) {
                bodyBuilder.add("client_secret", clientSecret)
            }

            val request = Request.Builder()
                .url("https://oauth2.googleapis.com/token")
                .post(bodyBuilder.build())
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    logW("GmailAlerts", "Échec rafraîchissement jeton OAuth Gmail: HTTP ${response.code}")
                    return null
                }
                val respStr = response.body?.string() ?: return null
                val json = JSONObject(respStr)
                val newAccess = json.optString("access_token", "")
                val expiresIn = json.optLong("expires_in", 3600L)

                if (newAccess.isNotBlank()) {
                    saveTokens(newAccess, refresh, expiresIn)
                    logI("GmailAlerts", "Jeton d'accès OAuth Gmail rafraîchi avec succès")
                    newAccess
                } else {
                    null
                }
            }
        } catch (e: Exception) {
            logE("GmailAlerts", "Exception lors du rafraîchissement du jeton OAuth: ${e.javaClass.simpleName}")
            null
        }
    }

    /**
     * Obtient ou rafraîchit le jeton d'accès OAuth en priorisant AuthorizationClient (sans UI),
     * avec fallback sur le jeton de rafraîchissement.
     */
    fun acquireOrRefreshToken(context: Context? = this.context): String? {
        val currentAccess = settings.gmailAccessToken
        val expiresAt = settings.gmailTokenExpires.toLongOrNull() ?: 0L
        val now = System.currentTimeMillis()

        if (currentAccess.isNotBlank() && expiresAt > (now + 60_000L)) {
            return currentAccess
        }

        val ctx = context ?: this.context
        if (ctx != null) {
            try {
                if (currentAccess.isNotBlank()) {
                    clearToken(currentAccess, ctx)
                }
                val req = AuthorizationRequest.builder()
                    .setRequestedScopes(listOf(Scope(GMAIL_READONLY_SCOPE)))
                    .build()
                val task = Identity.getAuthorizationClient(ctx).authorize(req)
                val authResult = Tasks.await(task, 10, TimeUnit.SECONDS)
                if (!authResult.hasResolution() && !authResult.accessToken.isNullOrBlank()) {
                    val newToken = authResult.accessToken!!
                    saveTokens(accessToken = newToken)
                    logI("GmailAlerts", "Jeton OAuth Gmail rafraîchi silencieusement via AuthorizationClient")
                    return newToken
                }
            } catch (e: Exception) {
                logD("GmailAlerts", "Tentative rafraîchissement AuthorizationClient: ${e.javaClass.simpleName}")
            }
        }

        return refreshTokenIfNeeded()
    }

    /**
     * Récupère l'adresse e-mail du profil utilisateur si le jeton le permet.
     */
    private fun fetchUserProfileEmail(context: Context? = this.context) {
        val token = acquireOrRefreshToken(context) ?: return
        try {
            val request = Request.Builder()
                .url("https://gmail.googleapis.com/v1/users/me/profile")
                .header("Authorization", "Bearer $token")
                .get()
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val respStr = response.body?.string() ?: return
                    val json = JSONObject(respStr)
                    val emailAddress = json.optString("emailAddress", "")
                    if (emailAddress.isNotBlank()) {
                        settings.gmailUserEmail = emailAddress
                    }
                }
            }
        } catch (_: Exception) {
            // Optionnel
        }
    }

    /**
     * Interroge l'API REST Gmail en lecture seule (https://gmail.googleapis.com/v1/users/me/messages).
     * Les données des e-mails et les jetons ne sont jamais consignés dans les journaux.
     */
    fun fetchFromGmailApi(context: Context? = this.context): List<GmailMessage> {
        var token = acquireOrRefreshToken(context) ?: return emptyList()

        val messagesUrlBuilder = StringBuilder("https://gmail.googleapis.com/v1/users/me/messages?maxResults=15")
        if (settings.gmailOnlyUnread) {
            messagesUrlBuilder.append("&q=").append(URLEncoder.encode("is:unread", "UTF-8"))
        }

        return try {
            val listRequest = Request.Builder()
                .url(messagesUrlBuilder.toString())
                .header("Authorization", "Bearer $token")
                .get()
                .build()

            val messageIds = mutableListOf<String>()

            httpClient.newCall(listRequest).execute().use { response ->
                if (response.code == 401) {
                    logW("GmailAlerts", "Gmail API renvoie 401: réinitialisation du jeton et nouvelle tentative")
                    clearToken(token, context)
                    val newToken = acquireOrRefreshToken(context) ?: return emptyList()
                    token = newToken
                    val retryRequest = Request.Builder()
                        .url(messagesUrlBuilder.toString())
                        .header("Authorization", "Bearer $newToken")
                        .get()
                        .build()
                    httpClient.newCall(retryRequest).execute().use { retryResp ->
                        if (!retryResp.isSuccessful) return emptyList()
                        val json = JSONObject(retryResp.body?.string() ?: "")
                        val arr = json.optJSONArray("messages") ?: return emptyList()
                        for (i in 0 until arr.length()) {
                            val id = arr.getJSONObject(i).optString("id", "")
                            if (id.isNotBlank()) messageIds.add(id)
                        }
                    }
                } else if (!response.isSuccessful) {
                    logW("GmailAlerts", "Erreur récupération messages Gmail: HTTP ${response.code}")
                    return emptyList()
                } else {
                    val json = JSONObject(response.body?.string() ?: "")
                    val arr = json.optJSONArray("messages") ?: return emptyList()
                    for (i in 0 until arr.length()) {
                        val id = arr.getJSONObject(i).optString("id", "")
                        if (id.isNotBlank()) messageIds.add(id)
                    }
                }
            }

            val resultMessages = mutableListOf<GmailMessage>()
            val idsToFetch = messageIds.filter { !isNotified(it) }.take(10)

            for (msgId in idsToFetch) {
                val detailUrl = "https://gmail.googleapis.com/v1/users/me/messages/$msgId?format=full"
                val detailRequest = Request.Builder()
                    .url(detailUrl)
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()

                httpClient.newCall(detailRequest).execute().use { detailResp ->
                    if (detailResp.isSuccessful) {
                        val detailJson = JSONObject(detailResp.body?.string() ?: "")
                        val parsedMsg = parseGmailMessageJson(msgId, detailJson)
                        if (parsedMsg != null) {
                            resultMessages.add(parsedMsg)
                        }
                    }
                }
            }

            logD("GmailAlerts", "Récupération API Gmail effectuée (${resultMessages.size} messages analysés)")
            resultMessages
        } catch (e: Exception) {
            logE("GmailAlerts", "Exception lors de l'appel API Gmail: ${e.javaClass.simpleName}")
            emptyList()
        }
    }

    /**
     * Lit le JSON de l'API Gmail et construit un `GmailMessage`.
     */
    private fun parseGmailMessageJson(id: String, json: JSONObject): GmailMessage? {
        val labelIdsJson = json.optJSONArray("labelIds")
        val labels = mutableListOf<String>()
        if (labelIdsJson != null) {
            for (i in 0 until labelIdsJson.length()) {
                labels.add(labelIdsJson.optString(i))
            }
        }
        val isUnread = labels.any { it.equals("UNREAD", ignoreCase = true) }

        val snippet = json.optString("snippet", "")
        val payload = json.optJSONObject("payload")
        val headersMap = mutableMapOf<String, String>()
        var sender = ""
        var subject = ""

        if (payload != null) {
            val headersArr = payload.optJSONArray("headers")
            if (headersArr != null) {
                for (i in 0 until headersArr.length()) {
                    val h = headersArr.optJSONObject(i) ?: continue
                    val name = h.optString("name", "")
                    val value = h.optString("value", "")
                    if (name.isNotBlank()) {
                        headersMap[name] = value
                        if (name.equals("From", ignoreCase = true)) {
                            sender = value
                        } else if (name.equals("Subject", ignoreCase = true)) {
                            subject = value
                        }
                    }
                }
            }
        }

        return GmailMessage(
            id = id,
            sender = sender.ifBlank { "Expéditeur inconnu" },
            subject = subject.ifBlank { "(sans objet)" },
            body = snippet,
            isUnread = isUnread,
            labels = labels,
            headers = headersMap
        )
    }

    /**
     * Évalue si un e-mail respecte tous les critères de filtrage configurés.
     */
    fun shouldAlert(email: GmailMessage): Boolean {
        // 1. Déjà notifié
        if (isNotified(email.id)) return false

        // 2. Filtre non lu
        if (settings.gmailOnlyUnread) {
            val isUnreadLabel = email.labels.any { it.equals("unread", ignoreCase = true) || it.equals("is:unread", ignoreCase = true) }
            if (!email.isUnread && !isUnreadLabel) return false
        }

        // 3. Exclusion des promotions / newsletters / noreply
        if (settings.gmailExcludePromos) {
            val hasPromoLabel = email.labels.any {
                it.equals("CATEGORY_PROMOTIONS", ignoreCase = true) ||
                it.equals("PROMOTIONS", ignoreCase = true) ||
                it.equals("SPAM", ignoreCase = true) ||
                it.equals("TRASH", ignoreCase = true)
            }
            if (hasPromoLabel) return false

            val senderLower = email.sender.lowercase(Locale.ROOT)
            val isAutoSender = listOf("noreply", "no-reply", "donotreply", "newsletter", "promotions", "marketing").any {
                senderLower.contains(it)
            }
            if (isAutoSender) return false

            val bodyLower = email.body.lowercase(Locale.ROOT)
            val isUnsub = bodyLower.contains("unsubscribe") || bodyLower.contains("désabonner") || bodyLower.contains("desabonner") || bodyLower.contains("se désabonner")
            if (isUnsub) return false

            val hasUnsubHeader = email.headers.any { (k, v) ->
                k.contains("unsubscribe", ignoreCase = true) || v.contains("unsubscribe", ignoreCase = true)
            }
            if (hasUnsubHeader) return false
        }

        // 4. Filtre expéditeurs (inclusions / exclusions)
        val senderFilterRaw = settings.gmailSendersFilter.trim()
        if (senderFilterRaw.isNotEmpty()) {
            val senderLower = email.sender.lowercase(Locale.ROOT)
            val tokens = senderFilterRaw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            val exclusions = tokens.filter { it.startsWith("-") }.map { it.substring(1).trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }
            val inclusions = tokens.filter { !it.startsWith("-") }.map { it.lowercase(Locale.ROOT) }

            if (exclusions.any { senderLower.contains(it) }) return false
            if (inclusions.isNotEmpty() && !inclusions.any { senderLower.contains(it) }) return false
        }

        // 5. Filtre mots-clés (inclusions / exclusions)
        val keywordFilterRaw = settings.gmailKeywordsFilter.trim()
        if (keywordFilterRaw.isNotEmpty()) {
            val textLower = "${email.subject}\n${email.body}".lowercase(Locale.ROOT)
            val tokens = keywordFilterRaw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            val exclusions = tokens.filter { it.startsWith("-") }.map { it.substring(1).trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }
            val inclusions = tokens.filter { !it.startsWith("-") }.map { it.lowercase(Locale.ROOT) }

            if (exclusions.any { textLower.contains(it) }) return false
            if (inclusions.isNotEmpty() && !inclusions.any { textLower.contains(it) }) return false
        }

        return true
    }

    /**
     * Évalue la présence de mots-clés d'urgence.
     */
    fun isUrgentMessage(email: GmailMessage): Boolean {
        val textLower = "${email.subject}\n${email.body}".lowercase(Locale.ROOT)
        val urgentTerms = listOf("urgent", "urgente", "asap", "important", "prioritaire", "crise", "urgence")
        return urgentTerms.any { textLower.contains(it) }
    }

    /**
     * Évalue un e-mail et retourne l'alerte concise s'il est validé.
     */
    fun evaluate(email: GmailMessage): GmailAlert? {
        if (!shouldAlert(email)) return null
        markNotified(email.id)
        val senderClean = email.sender.substringBefore("<").trim().ifBlank { email.sender.trim() }
        val subjectClean = email.subject.trim().ifBlank { "(sans objet)" }
        return GmailAlert(
            id = email.id,
            sender = senderClean,
            subject = subjectClean,
            isUrgent = isUrgentMessage(email)
        )
    }

    /**
     * Traite une liste d'e-mails et retourne les alertes validées.
     */
    fun processEmails(emails: List<GmailMessage>): List<GmailAlert> {
        return emails.mapNotNull { evaluate(it) }
    }

    /**
     * Récupère les e-mails récents (fournis par API REST, provider ou file d'attente).
     */
    fun fetchRecentEmails(context: Context? = this.context): List<GmailMessage> {
        val providerEmails = inboxProvider?.invoke().orEmpty()
        val queuedEmails = synchronized(pendingInbox) {
            val list = pendingInbox.toList()
            pendingInbox.clear()
            list
        }
        val apiEmails = if (isAuthorized()) fetchFromGmailApi(context) else emptyList()
        return apiEmails + providerEmails + queuedEmails
    }

    /**
     * Déclenche la vérification périodique et retourne les nouvelles alertes.
     */
    fun checkAlerts(context: Context? = this.context): List<GmailAlert> {
        val emails = fetchRecentEmails(context)
        return processEmails(emails)
    }
}
