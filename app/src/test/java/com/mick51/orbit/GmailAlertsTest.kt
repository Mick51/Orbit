package com.mick51.orbit

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class FakeSharedPreferences : SharedPreferences {
    val map = mutableMapOf<String, Any?>()

    override fun getString(key: String?, defValue: String?): String? =
        map[key] as? String ?: defValue

    override fun getBoolean(key: String?, defValue: Boolean): Boolean =
        map[key] as? Boolean ?: defValue

    override fun getFloat(key: String?, defValue: Float): Float =
        map[key] as? Float ?: defValue

    override fun getInt(key: String?, defValue: Int): Int =
        map[key] as? Int ?: defValue

    override fun getLong(key: String?, defValue: Long): Long =
        map[key] as? Long ?: defValue

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        map[key] as? MutableSet<String> ?: defValues

    override fun contains(key: String?): Boolean = map.containsKey(key)

    override fun edit(): SharedPreferences.Editor = FakeEditor(this)

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun getAll(): MutableMap<String, *> = map

    private class FakeEditor(private val parent: FakeSharedPreferences) : SharedPreferences.Editor {
        override fun putString(key: String?, value: String?): SharedPreferences.Editor {
            if (key != null) parent.map[key] = value
            return this
        }
        override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor {
            if (key != null) parent.map[key] = value
            return this
        }
        override fun putFloat(key: String?, value: Float): SharedPreferences.Editor {
            if (key != null) parent.map[key] = value
            return this
        }
        override fun putInt(key: String?, value: Int): SharedPreferences.Editor {
            if (key != null) parent.map[key] = value
            return this
        }
        override fun putLong(key: String?, value: Long): SharedPreferences.Editor {
            if (key != null) parent.map[key] = value
            return this
        }
        override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor {
            if (key != null) parent.map[key] = values
            return this
        }
        override fun remove(key: String?): SharedPreferences.Editor {
            if (key != null) parent.map.remove(key)
            return this
        }
        override fun clear(): SharedPreferences.Editor {
            parent.map.clear()
            return this
        }
        override fun apply() {}
        override fun commit(): Boolean = true
    }
}

private class FakeContext : ContextWrapper(null) {
    private val prefs = FakeSharedPreferences()
    override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
}

class GmailAlertsTest {
    private lateinit var settings: Settings
    private lateinit var alerts: GmailAlerts

    @Before
    fun setUp() {
        val context = FakeContext()
        settings = Settings(context)
        alerts = GmailAlerts(settings)

        // Default settings for test
        settings.gmailAlertsOn = true
        settings.gmailOnlyUnread = true
        settings.gmailExcludePromos = true
        settings.gmailSendersFilter = ""
        settings.gmailKeywordsFilter = ""
    }

    @Test
    fun preventsDuplicateAlerts() {
        val email = GmailMessage("id123", "alice@example.com", "Projet Orbit", "Des nouvelles du projet", isUnread = true)
        val firstAlert = alerts.evaluate(email)
        assertNotNull(firstAlert)
        assertEquals("alice@example.com", firstAlert?.sender)
        assertEquals("Projet Orbit", firstAlert?.subject)

        // Second evaluation of same message should be ignored
        val secondAlert = alerts.evaluate(email)
        assertNull(secondAlert)
    }

    @Test
    fun unreadFilterWorks() {
        val readEmail = GmailMessage("id_read", "boss@company.com", "Rapport hebdomadaire", isUnread = false)
        val unreadEmail = GmailMessage("id_unread", "boss@company.com", "Réunion urgente", isUnread = true)

        settings.gmailOnlyUnread = true
        assertNull(alerts.evaluate(readEmail))
        assertNotNull(alerts.evaluate(unreadEmail))

        settings.gmailOnlyUnread = false
        val readEmail2 = GmailMessage("id_read2", "boss@company.com", "Rapport hebdomadaire", isUnread = false)
        assertNotNull(alerts.evaluate(readEmail2))
    }

    @Test
    fun promotionsAndNewslettersExclusion() {
        settings.gmailExcludePromos = true

        val promoEmail = GmailMessage("id_promo", "shop@store.com", "Offre -50%", labels = listOf("CATEGORY_PROMOTIONS"))
        assertNull(alerts.evaluate(promoEmail))

        val noreplyEmail = GmailMessage("id_noreply", "noreply@service.com", "Votre facture")
        assertNull(alerts.evaluate(noreplyEmail))

        val unsubEmail = GmailMessage("id_unsub", "news@blog.com", "Nouveautés", body = "Cliquez ici pour vous désabonner")
        assertNull(alerts.evaluate(unsubEmail))

        val normalEmail = GmailMessage("id_normal", "pierre@company.com", "Compte-rendu")
        assertNotNull(alerts.evaluate(normalEmail))
    }

    @Test
    fun sendersFilterInclusionsAndExclusions() {
        settings.gmailSendersFilter = "@company.com, -spammer@company.com"

        val validEmail = GmailMessage("id_valid", "jean@company.com", "Sujet")
        assertNotNull(alerts.evaluate(validEmail))

        val excludedEmail = GmailMessage("id_excluded", "spammer@company.com", "Sujet")
        assertNull(alerts.evaluate(excludedEmail))

        val nonMatchedDomain = GmailMessage("id_other", "contact@outside.org", "Sujet")
        assertNull(alerts.evaluate(nonMatchedDomain))
    }

    @Test
    fun keywordsFilterInclusionsAndExclusions() {
        settings.gmailKeywordsFilter = "urgent, facture, -promo"

        val validInvoice = GmailMessage("id_inv", "billing@service.com", "Votre facture mensuelle")
        assertNotNull(alerts.evaluate(validInvoice))

        val promoInvoice = GmailMessage("id_promo_inv", "billing@service.com", "Votre facture avec offre promo")
        assertNull(alerts.evaluate(promoInvoice))

        val unrelated = GmailMessage("id_unrelated", "friend@gmail.com", "Salut, comment vas-tu ?")
        assertNull(alerts.evaluate(unrelated))
    }

    @Test
    fun urgencyDetection() {
        val urgentEmail = GmailMessage("id_urg", "tech@company.com", "URGENT: Serveur en panne")
        val alert = alerts.evaluate(urgentEmail)
        assertNotNull(alert)
        assertTrue(alert?.isUrgent == true)

        val regularEmail = GmailMessage("id_reg", "tech@company.com", "Mise à jour planifiée")
        val alertReg = alerts.evaluate(regularEmail)
        assertNotNull(alertReg)
        assertFalse(alertReg?.isUrgent == true)
    }

    @Test
    fun processEmailsAndCheckAlerts() {
        val e1 = GmailMessage("1", "bob@example.com", "Question simple", isUnread = true)
        val e2 = GmailMessage("2", "noreply@spam.com", "Newsletter", isUnread = true)
        val e3 = GmailMessage("3", "carol@example.com", "ASAP: Validation requise", isUnread = true)

        alerts.addIncomingEmail(e1)
        alerts.addIncomingEmail(e2)
        alerts.addIncomingEmail(e3)

        val resultAlerts = alerts.checkAlerts()
        assertEquals(2, resultAlerts.size)
        assertEquals("bob@example.com", resultAlerts[0].sender)
        assertFalse(resultAlerts[0].isUrgent)
        assertEquals("carol@example.com", resultAlerts[1].sender)
        assertTrue(resultAlerts[1].isUrgent)
    }

    @Test
    fun testOAuthScopeAndUrl() {
        assertEquals("https://www.googleapis.com/auth/gmail.modify", GMAIL_MODIFY_SCOPE)
        assertEquals("https://www.googleapis.com/auth/gmail.readonly", GMAIL_READONLY_SCOPE)
        val url = alerts.buildAuthorizationUrl("test-client-id")
        assertTrue(url.contains("client_id=test-client-id"))
        assertTrue(url.contains("scope=https%3A%2F%2Fwww.googleapis.com%2Fauth%2Fgmail.modify"))
    }

    @Test
    fun testManageMessagesNotAuthorized() {
        val result = alerts.manageMessages(action = "archive")
        assertTrue(result.contains("Gmail n'est pas connecté"))
    }

    @Test
    fun testSaveAndClearOAuthTokens() {
        assertFalse(alerts.isAuthorized())
        alerts.saveTokens(
            accessToken = "access_token_123",
            refreshToken = "refresh_token_456",
            expiresInSeconds = 3600,
            userEmail = "user@gmail.com"
        )
        assertTrue(alerts.isAuthorized())
        assertEquals("access_token_123", settings.gmailAccessToken)
        assertEquals("refresh_token_456", settings.gmailRefreshToken)
        assertEquals("user@gmail.com", settings.gmailUserEmail)

        alerts.clearOAuth()
        assertFalse(alerts.isAuthorized())
        assertEquals("", settings.gmailAccessToken)
        assertEquals("", settings.gmailRefreshToken)
        assertEquals("", settings.gmailUserEmail)
    }

    @Test
    fun testIsAuthorizedState() {
        assertFalse(alerts.isAuthorized())
        settings.gmailRefreshToken = "refresh_token_abc"
        assertTrue(alerts.isAuthorized())

        settings.gmailRefreshToken = ""
        settings.gmailAccessToken = "access_token_xyz"
        settings.gmailTokenExpires = (System.currentTimeMillis() + 600000L).toString()
        assertTrue(alerts.isAuthorized())

        // Expired access token without refresh token
        settings.gmailTokenExpires = (System.currentTimeMillis() - 1000L).toString()
        assertFalse(alerts.isAuthorized())
    }

    @Test
    fun testRequestAuthorizationNullContextReturnsFailure() {
        var failureOccurred = false
        alerts.requestAuthorization(
            context = null,
            onResolutionNeeded = {},
            onResult = { res ->
                assertTrue(res.isFailure)
                failureOccurred = true
            }
        )
        assertTrue(failureOccurred)
    }

    @Test
    fun testHandleAuthorizationResultNullDataReturnsFailure() {
        val result = alerts.handleAuthorizationResult(null)
        assertTrue(result.isFailure)
    }

    @Test
    fun testClearTokenAndRevokeAccess() {
        alerts.saveTokens(
            accessToken = "token_to_clear",
            refreshToken = "refresh_to_clear",
            expiresInSeconds = 3600,
            userEmail = "test@domain.com"
        )
        assertTrue(alerts.isAuthorized())

        alerts.clearToken()
        assertEquals("", settings.gmailAccessToken)
        assertEquals("", settings.gmailTokenExpires)
        assertEquals("refresh_to_clear", settings.gmailRefreshToken)

        var revokedCalled = false
        alerts.revokeAccess {
            revokedCalled = true
        }
        assertTrue(revokedCalled)
        assertFalse(alerts.isAuthorized())
        assertEquals("", settings.gmailAccessToken)
        assertEquals("", settings.gmailRefreshToken)
        assertEquals("", settings.gmailUserEmail)
    }
}
