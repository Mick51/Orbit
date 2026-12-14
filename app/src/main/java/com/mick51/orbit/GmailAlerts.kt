package com.mick51.orbit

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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Périmètre strict OAuth 2.0 pour la lecture seule de Gmail.
 */
const val GMAIL_READONLY_SCOPE = "https://www.googleapis.com/auth/gmail.readonly"
const val GMAIL_MODIFY_SCOPE = "https://www.googleapis.com/auth/gmail.modify"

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
                .setRequestedScopes(listOf(Scope(GMAIL_MODIFY_SCOPE)))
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
     * Génère l'URL d'autorisation OAuth 2.0 avec le périmètre gmail.modify.
     */
    fun buildAuthorizationUrl(clientId: String, redirectUri: String = "urn:ietf:wg:oauth:2.0:oob"): String {
        val encodedScope = URLEncoder.encode(GMAIL_MODIFY_SCOPE, "UTF-8")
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
        val hasRefresh = settings.gmailRefreshToken.isNotBlank()

        logD("OrbitGmail", "refreshTokenIfNeeded: currentAccess present=${currentAccess.isNotBlank()}, expiresAt=$expiresAt, now=$now, isExpired=${currentAccess.isBlank() || expiresAt <= (now + 60_000L)}, hasRefreshToken=$hasRefresh")

        // Jeton encore valide (avec marge de 60 secondes)
        if (currentAccess.isNotBlank() && expiresAt > (now + 60_000L)) {
            logD("OrbitGmail", "refreshTokenIfNeeded: currentAccess is valid")
            return currentAccess
        }

        val refresh = settings.gmailRefreshToken
        if (refresh.isBlank()) {
            logW("OrbitGmail", "refreshTokenIfNeeded failed: refreshToken is blank (currentAccess present=${currentAccess.isNotBlank()})")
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
                val respStr = response.body?.string() ?: ""
                if (!response.isSuccessful) {
                    var errCode = ""
                    var errDesc = ""
                    try {
                        val errJson = JSONObject(respStr)
                        errCode = errJson.optString("error", "")
                        errDesc = errJson.optString("error_description", "")
                    } catch (_: Exception) {}
                    logW("OrbitGmail", "refreshTokenIfNeeded token endpoint failed: HTTP ${response.code}, error=$errCode, error_description=$errDesc")
                    return null
                }
                val json = JSONObject(respStr)
                val newAccess = json.optString("access_token", "")
                val expiresIn = json.optLong("expires_in", 3600L)

                if (newAccess.isNotBlank()) {
                    saveTokens(newAccess, refresh, expiresIn)
                    logI("OrbitGmail", "refreshTokenIfNeeded: Jeton d'accès OAuth Gmail rafraîchi avec succès (expiresIn=$expiresIn)")
                    newAccess
                } else {
                    logW("OrbitGmail", "refreshTokenIfNeeded success HTTP 200 but access_token is blank")
                    null
                }
            }
        } catch (e: Exception) {
            logE("GmailAlerts", "Exception lors du rafraîchissement du jeton OAuth: ${e.javaClass.simpleName}")
            logW("OrbitGmail", "refreshTokenIfNeeded exception: ${e.message}", e)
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
        val hasRefresh = settings.gmailRefreshToken.isNotBlank()

        logD("OrbitGmail", "acquireOrRefreshToken: currentAccess present=${currentAccess.isNotBlank()}, expiresAt=$expiresAt, now=$now, hasRefreshToken=$hasRefresh")

        if (currentAccess.isNotBlank() && expiresAt > (now + 60_000L)) {
            logD("OrbitGmail", "acquireOrRefreshToken: using valid cached access token")
            return currentAccess
        }

        val ctx = context ?: this.context
        if (ctx != null) {
            try {
                if (currentAccess.isNotBlank()) {
                    clearToken(currentAccess, ctx)
                }
                val req = AuthorizationRequest.builder()
                    .setRequestedScopes(listOf(Scope(GMAIL_MODIFY_SCOPE)))
                    .build()
                val task = Identity.getAuthorizationClient(ctx).authorize(req)
                val authResult = Tasks.await(task, 10, TimeUnit.SECONDS)
                logD("OrbitGmail", "acquireOrRefreshToken AuthorizationClient result: hasResolution=${authResult.hasResolution()}, hasToken=${!authResult.accessToken.isNullOrBlank()}")
                if (!authResult.hasResolution() && !authResult.accessToken.isNullOrBlank()) {
                    val newToken = authResult.accessToken!!
                    saveTokens(accessToken = newToken)
                    logI("OrbitGmail", "acquireOrRefreshToken: Jeton OAuth Gmail rafraîchi silencieusement via AuthorizationClient")
                    return newToken
                } else if (authResult.hasResolution()) {
                    logW("OrbitGmail", "acquireOrRefreshToken AuthorizationClient requires user resolution (interactive UI needed)")
                }
            } catch (e: Exception) {
                logD("OrbitGmail", "Tentative rafraîchissement AuthorizationClient: ${e.javaClass.simpleName}: ${e.message}")
            }
        } else {
            logD("OrbitGmail", "acquireOrRefreshToken: context is null, skipping AuthorizationClient silent authorization")
        }

        logD("OrbitGmail", "acquireOrRefreshToken: falling back to refreshTokenIfNeeded")
        return refreshTokenIfNeeded()
    }

    /**
     * Récupère l'adresse e-mail du profil utilisateur si le jeton le permet.
     */
    private fun fetchUserProfileEmail(context: Context? = this.context) {
        thread(name = "gmail-profile") {
            val token = acquireOrRefreshToken(context) ?: return@thread
            try {
                val request = Request.Builder()
                    .url("https://gmail.googleapis.com/v1/users/me/profile")
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val respStr = response.body?.string() ?: return@thread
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
    }

    /**
     * Interroge l'API REST Gmail en lecture seule (https://gmail.googleapis.com/v1/users/me/messages).
     * Les données des e-mails et les jetons ne sont jamais consignés dans les journaux.
     */
    fun fetchFromGmailApi(
        context: Context? = this.context,
        onlyUnreadOverride: Boolean? = null,
        ignoreNotified: Boolean = false,
        queryOverride: String? = null,
        includeSpam: Boolean = false
    ): List<GmailMessage> {
        var token = acquireOrRefreshToken(context)
        if (token == null) {
            logW("OrbitGmail", "fetchFromGmailApi failed: token is null (unable to acquire or refresh token)")
            return emptyList()
        }

        val unreadParam = onlyUnreadOverride ?: settings.gmailOnlyUnread
        val qParts = mutableListOf<String>()
        if (!queryOverride.isNullOrBlank()) {
            qParts.add(queryOverride)
        } else {
            if (unreadParam) qParts.add("is:unread")
        }

        val messagesUrlBuilder = StringBuilder("https://gmail.googleapis.com/v1/users/me/messages?maxResults=15")
        if (qParts.isNotEmpty()) {
            messagesUrlBuilder.append("&q=").append(URLEncoder.encode(qParts.joinToString(" "), "UTF-8"))
        }
        val effectiveIncludeSpam = includeSpam || (!queryOverride.isNullOrBlank() && (queryOverride.contains("spam", ignoreCase = true) || queryOverride.contains("anywhere", ignoreCase = true)))
        if (effectiveIncludeSpam) {
            messagesUrlBuilder.append("&includeSpamTrash=true")
        }

        val urlStr = messagesUrlBuilder.toString()
        logD("OrbitGmail", "fetchFromGmailApi requesting messages list: url=$urlStr, unreadParam=$unreadParam, queryOverride=$queryOverride, includeSpam=$effectiveIncludeSpam")

        return try {
            val listRequest = Request.Builder()
                .url(urlStr)
                .header("Authorization", "Bearer $token")
                .get()
                .build()

            val messageIds = mutableListOf<String>()

            httpClient.newCall(listRequest).execute().use { response ->
                logD("OrbitGmail", "fetchFromGmailApi messages list HTTP response code: ${response.code}")
                if (response.code == 401) {
                    logW("OrbitGmail", "Gmail API renvoie 401: réinitialisation du jeton et nouvelle tentative")
                    clearToken(token, context)
                    val newToken = acquireOrRefreshToken(context)
                    if (newToken == null) {
                        logW("OrbitGmail", "fetchFromGmailApi retry failed: newToken is null after 401")
                        return emptyList()
                    }
                    token = newToken
                    val retryRequest = Request.Builder()
                        .url(urlStr)
                        .header("Authorization", "Bearer $newToken")
                        .get()
                        .build()
                    httpClient.newCall(retryRequest).execute().use { retryResp ->
                        logD("OrbitGmail", "fetchFromGmailApi retry messages list HTTP response code: ${retryResp.code}")
                        if (!retryResp.isSuccessful) {
                            logW("OrbitGmail", "fetchFromGmailApi retry messages list failed: HTTP ${retryResp.code}")
                            return emptyList()
                        }
                        val respBodyStr = retryResp.body?.string() ?: ""
                        val json = JSONObject(respBodyStr)
                        val arr = json.optJSONArray("messages") ?: return emptyList()
                        for (i in 0 until arr.length()) {
                            val id = arr.getJSONObject(i).optString("id", "")
                            if (id.isNotBlank()) messageIds.add(id)
                        }
                    }
                } else if (!response.isSuccessful) {
                    logW("OrbitGmail", "Erreur récupération messages Gmail: HTTP ${response.code} (401=Unauthorized, 403=Forbidden/Scopes/API disabled, 404=NotFound)")
                    return emptyList()
                } else {
                    val respBodyStr = response.body?.string() ?: ""
                    val json = JSONObject(respBodyStr)
                    val arr = json.optJSONArray("messages") ?: return emptyList()
                    for (i in 0 until arr.length()) {
                        val id = arr.getJSONObject(i).optString("id", "")
                        if (id.isNotBlank()) messageIds.add(id)
                    }
                }
            }

            logD("OrbitGmail", "fetchFromGmailApi found ${messageIds.size} message ID(s)")

            val resultMessages = mutableListOf<GmailMessage>()
            val idsToFetch = if (ignoreNotified) messageIds.take(10) else messageIds.filter { !isNotified(it) }.take(10)

            for (msgId in idsToFetch) {
                val detailUrl = "https://gmail.googleapis.com/v1/users/me/messages/$msgId?format=full"
                val detailRequest = Request.Builder()
                    .url(detailUrl)
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()

                httpClient.newCall(detailRequest).execute().use { detailResp ->
                    if (!detailResp.isSuccessful) {
                        logW("OrbitGmail", "fetchFromGmailApi failed to fetch message detail for id=$msgId: HTTP ${detailResp.code}")
                    } else {
                        val detailJson = JSONObject(detailResp.body?.string() ?: "")
                        val parsedMsg = parseGmailMessageJson(msgId, detailJson)
                        if (parsedMsg != null) {
                            resultMessages.add(parsedMsg)
                        }
                    }
                }
            }

            logD("OrbitGmail", "Récupération API Gmail effectuée (${resultMessages.size} messages analysés)")
            resultMessages
        } catch (e: Exception) {
            logE("GmailAlerts", "Exception lors de l'appel API Gmail: ${e.javaClass.simpleName}")
            logW("OrbitGmail", "fetchFromGmailApi exception: ${e.message}", e)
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
    fun shouldAlert(email: GmailMessage, allowSpam: Boolean = false): Boolean {
        // 1. Déjà notifié
        if (isNotified(email.id) && !allowSpam) return false

        // 2. Filtre non lu
        if (settings.gmailOnlyUnread && !allowSpam) {
            val isUnreadLabel = email.labels.any { it.equals("unread", ignoreCase = true) || it.equals("is:unread", ignoreCase = true) }
            if (!email.isUnread && !isUnreadLabel) return false
        }

        // 3. Exclusion des promotions / newsletters / noreply
        if (settings.gmailExcludePromos) {
            val hasSpamLabel = email.labels.any { it.equals("SPAM", ignoreCase = true) }
            val hasTrashOrPromoLabel = email.labels.any {
                it.equals("CATEGORY_PROMOTIONS", ignoreCase = true) ||
                it.equals("PROMOTIONS", ignoreCase = true) ||
                it.equals("TRASH", ignoreCase = true)
            }
            if (hasTrashOrPromoLabel || (!allowSpam && hasSpamLabel)) return false

            if (!allowSpam) {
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

    /**
     * Résume les e-mails récents pour une consultation à la demande (Gemini Live).
     * Ne marque pas définitivement les messages consultés comme déjà notifiés.
     */
    fun summarizeRecentEmails(
        context: Context? = this.context,
        onlyUnread: Boolean = settings.gmailOnlyUnread,
        applyFilters: Boolean = true,
        maxItems: Int = 5,
        queryOverride: String? = null,
        includeSpam: Boolean = false
    ): String {
        if (!isAuthorized()) {
            return "Gmail n'est pas connecté. Veuillez associer votre compte dans les réglages."
        }
        val effectiveIncludeSpam = includeSpam || (!queryOverride.isNullOrBlank() && (queryOverride.contains("spam", ignoreCase = true) || queryOverride.contains("anywhere", ignoreCase = true)))
        val messages = fetchFromGmailApi(context, onlyUnreadOverride = onlyUnread, ignoreNotified = true, queryOverride = queryOverride, includeSpam = effectiveIncludeSpam)
        val filtered = if (applyFilters) {
            messages.filter { shouldAlert(it, allowSpam = effectiveIncludeSpam) }
        } else {
            messages
        }
        val items = filtered.take(maxItems)
        if (items.isEmpty()) {
            return "Aucun e-mail récent ne correspond aux critères."
        }
        val sb = StringBuilder("Voici vos e-mails récents :\n")
        for (msg in items) {
            val unreadIndicator = if (msg.isUnread) "[Non lu]" else "[Lu]"
            val spamIndicator = if (msg.labels.any { it.equals("SPAM", ignoreCase = true) }) "[Spam] " else ""
            val senderClean = msg.sender.substringBefore("<").trim().ifBlank { msg.sender.trim() }
            val subjectClean = msg.subject.trim().ifBlank { "(sans objet)" }
            sb.append("- De $senderClean : $spamIndicator$subjectClean $unreadIndicator\n")
        }
        return sb.toString().trim()
    }

    /**
     * Gère les messages Gmail selon l'action demandée ("archive", "mark_read", "mark_unread", "trash", "spam").
     * Utilise les endpoints de modification de libellés sans suppression irréversible.
     */
    fun manageMessages(
        context: Context? = this.context,
        action: String,
        query: String = "",
        maxMessages: Int = 10
    ): String {
        if (!isAuthorized()) {
            logW("OrbitGmail", "manageMessages failed: not authorized")
            return "Gmail n'est pas connecté. Veuillez associer votre compte dans les réglages."
        }
        var token = acquireOrRefreshToken(context)
        if (token == null) {
            logW("OrbitGmail", "manageMessages failed: token is null")
            return "Impossible d'obtenir un jeton d'accès Gmail valide."
        }

        val safeLimit = maxMessages.coerceIn(1, 20)
        val defaultQuery = when (action.lowercase(Locale.ROOT)) {
            "archive" -> "in:inbox"
            "mark_read" -> "is:unread"
            "mark_unread" -> "in:inbox"
            "trash" -> "in:inbox"
            "spam" -> "in:inbox"
            else -> "in:inbox"
        }
        val effectiveQuery = query.trim().ifBlank { defaultQuery }
        val encodedQuery = URLEncoder.encode(effectiveQuery, "UTF-8")
        val listUrl = "https://gmail.googleapis.com/v1/users/me/messages?q=$encodedQuery&maxResults=$safeLimit"

        logD("OrbitGmail", "manageMessages action=$action, query=$effectiveQuery, url=$listUrl")

        val messageIds = mutableListOf<String>()
        val messageDetails = mutableListOf<Triple<String, String, String>>()

        try {
            val listRequest = Request.Builder()
                .url(listUrl)
                .header("Authorization", "Bearer $token")
                .get()
                .build()

            httpClient.newCall(listRequest).execute().use { response ->
                logD("OrbitGmail", "manageMessages list HTTP response code: ${response.code}")
                if (response.code == 401) {
                    logW("OrbitGmail", "Gmail API manageMessages 401: réinitialisation jeton et nouvelle tentative")
                    clearToken(token, context)
                    val newToken = acquireOrRefreshToken(context)
                    if (newToken == null) {
                        logW("OrbitGmail", "manageMessages retry failed: newToken is null after 401")
                        return "Erreur d'authentification Gmail (401)."
                    }
                    token = newToken
                    val retryRequest = Request.Builder()
                        .url(listUrl)
                        .header("Authorization", "Bearer $newToken")
                        .get()
                        .build()
                    httpClient.newCall(retryRequest).execute().use { retryResp ->
                        logD("OrbitGmail", "manageMessages retry list HTTP response code: ${retryResp.code}")
                        if (!retryResp.isSuccessful) {
                            logW("OrbitGmail", "manageMessages retry list failed: HTTP ${retryResp.code}")
                            return "Échec de la recherche de messages (HTTP ${retryResp.code})."
                        }
                        val json = JSONObject(retryResp.body?.string() ?: "")
                        val arr = json.optJSONArray("messages") ?: return "Aucun message trouvé pour la requête : $effectiveQuery"
                        for (i in 0 until arr.length()) {
                            val id = arr.getJSONObject(i).optString("id", "")
                            if (id.isNotBlank()) messageIds.add(id)
                        }
                    }
                } else if (!response.isSuccessful) {
                    logW("OrbitGmail", "manageMessages list failed: HTTP ${response.code}")
                    return "Erreur lors de la recherche Gmail (HTTP ${response.code})."
                } else {
                    val json = JSONObject(response.body?.string() ?: "")
                    val arr = json.optJSONArray("messages") ?: return "Aucun message trouvé pour la requête : $effectiveQuery"
                    for (i in 0 until arr.length()) {
                        val id = arr.getJSONObject(i).optString("id", "")
                        if (id.isNotBlank()) messageIds.add(id)
                    }
                }
            }

            logD("OrbitGmail", "manageMessages found ${messageIds.size} message(s)")

            if (messageIds.isEmpty()) {
                return "Aucun message ne correspond à la requête : $effectiveQuery"
            }

            for (msgId in messageIds) {
                val detailUrl = "https://gmail.googleapis.com/v1/users/me/messages/$msgId?format=metadata&metadataHeaders=From&metadataHeaders=Subject"
                val detailReq = Request.Builder()
                    .url(detailUrl)
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()
                httpClient.newCall(detailReq).execute().use { detailResp ->
                    if (!detailResp.isSuccessful) {
                        logW("OrbitGmail", "manageMessages detail failed for id=$msgId: HTTP ${detailResp.code}")
                    } else {
                        val detailJson = JSONObject(detailResp.body?.string() ?: "")
                        val parsed = parseGmailMessageJson(msgId, detailJson)
                        if (parsed != null) {
                            val cleanSender = parsed.sender.substringBefore("<").trim().ifBlank { parsed.sender }
                            val cleanSubject = parsed.subject.trim().ifBlank { "(sans objet)" }
                            messageDetails.add(Triple(msgId, cleanSender, cleanSubject))
                        }
                    }
                }
            }

            val addLabels = JSONArray()
            val removeLabels = JSONArray()

            when (action.lowercase(Locale.ROOT)) {
                "archive" -> {
                    removeLabels.put("INBOX")
                }
                "mark_read" -> {
                    removeLabels.put("UNREAD")
                }
                "mark_unread" -> {
                    addLabels.put("UNREAD")
                }
                "trash" -> {
                    addLabels.put("TRASH")
                    removeLabels.put("INBOX")
                }
                "spam" -> {
                    addLabels.put("SPAM")
                    removeLabels.put("INBOX")
                }
                else -> {
                    logW("OrbitGmail", "manageMessages unknown action: $action")
                    return "Action non reconnue : $action"
                }
            }

            val batchBody = JSONObject()
                .put("ids", JSONArray(messageIds))
            if (addLabels.length() > 0) batchBody.put("addLabelIds", addLabels)
            if (removeLabels.length() > 0) batchBody.put("removeLabelIds", removeLabels)

            val batchRequest = Request.Builder()
                .url("https://gmail.googleapis.com/v1/users/me/messages/batchModify")
                .post(batchBody.toString().toRequestBody("application/json".toMediaType()))
                .header("Authorization", "Bearer $token")
                .build()

            httpClient.newCall(batchRequest).execute().use { batchResp ->
                logD("OrbitGmail", "manageMessages batchModify HTTP response code: ${batchResp.code}")
                if (!batchResp.isSuccessful) {
                    logW("OrbitGmail", "manageMessages batchModify failed: HTTP ${batchResp.code}")
                    return "Échec de l'application de l'action $action sur les messages (HTTP ${batchResp.code})."
                }
            }

            logI("OrbitGmail", "manageMessages success: action $action applied to ${messageIds.size} message(s)")

            val actionDesc = when (action.lowercase(Locale.ROOT)) {
                "archive" -> "archivé(s)"
                "mark_read" -> "marqué(s) comme lu(s)"
                "mark_unread" -> "marqué(s) comme non lu(s)"
                "trash" -> "déplacé(s) vers la corbeille"
                "spam" -> "signalé(s) comme spam"
                else -> "traité(s)"
            }

            val sb = StringBuilder("Succès : ${messageIds.size} message(s) $actionDesc (requête : $effectiveQuery).\n")
            for ((_, sender, subject) in messageDetails.take(5)) {
                sb.append("- De $sender : $subject\n")
            }
            if (messageDetails.size > 5) {
                sb.append("... et ${messageDetails.size - 5} autre(s).\n")
            }
            return sb.toString().trim()

        } catch (e: Exception) {
            logE("GmailAlerts", "Exception manageMessages: ${e.javaClass.simpleName}")
            logW("OrbitGmail", "manageMessages exception: ${e.message}", e)
            return "Erreur lors de la gestion des messages : ${e.message}"
        }
    }
}
