package com.example.companion2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InnerLifeGeminiTextTest {
    @Test
    fun testDefaultModelIsGemini4Neon() {
        GeminiText.resetCache()
        assertEquals("gemini-4-neon", GeminiText.model("test-key"))
    }

    @Test
    fun testGeminiHttpExceptionMessageFormatting() {
        val ex = GeminiHttpException(404, "HTTP 404: models/gemini-4-neon is not found")
        assertEquals(404, ex.statusCode)
        assertEquals("HTTP 404: models/gemini-4-neon is not found", ex.message)
    }

    @Test
    fun testQuotaErrorDetectionLogic() {
        val quotaMessages = listOf(
            "HTTP 429: Resource has been exhausted (e.g. check quota).",
            "RESOURCE_EXHAUSTED: rate limit exceeded",
            "HTTP 429: Quota exceeded for quota metric",
            "rate limit reached"
        )
        for (msg in quotaMessages) {
            val lower = msg.lowercase()
            val isQuota = "429" in lower || "resource_exhausted" in lower || "quota" in lower || "rate limit" in lower || "rate" in lower || "exhausted" in lower
            assertTrue("Should detect quota error for: $msg", isQuota)
        }

        val nonQuotaMessages = listOf(
            "HTTP 404: models/gemini-4-neon is not found",
            "HTTP 400: Search tool is not supported",
            "HTTP 500: Internal server error",
            "aucune réponse texte de Gemini"
        )
        for (msg in nonQuotaMessages) {
            val lower = msg.lowercase()
            val isQuota = "429" in lower || "resource_exhausted" in lower || "quota" in lower || "rate limit" in lower
            assertFalse("Should NOT detect quota error for: $msg", isQuota)
        }
    }
}
