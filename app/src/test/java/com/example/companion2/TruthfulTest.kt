package com.example.companion2

import org.junit.Assert.assertTrue
import org.junit.Test

// Orbit must never make things up. These guard the rules that tell Gemini so, so they can't be
// dropped or watered down by accident.
class TruthfulTest {
    @Test
    fun theHonestyRuleSaysNeverGuessAndHowToSaySo() {
        for (phrase in listOf("Ne devine jamais", "Je ne sais pas", "Je ne vois pas très bien",
            "Peux-tu me donner des indices ?", "vaut toujours mieux", "plus important que d'être serviable")) {
            assertTrue("TRUTHFUL lost: $phrase", TRUTHFUL.contains(phrase))
        }
    }

    @Test
    fun itKeepsItsRulesToItself() {
        assertTrue(LANGUAGE_RULE.contains("ne le mentionne jamais"))
        assertTrue(LANGUAGE_RULE.contains("n'en fais pas la remarque"))
        assertTrue(QUIET_RULES.contains("Ne réponds qu'aux paroles qui te sont clairement adressées"))
        assertTrue(QUIET_RULES.contains("n'en parle jamais"))
    }

    @Test
    fun everyPhotoComesWithTheRules() {
        for (phrase in listOf("uniquement ce que tu peux voir clairement", "Ne devine jamais", "n'invente jamais",
            "dis-le exactement", "demande de l'aide")) {
            assertTrue("PHOTO_RULES lost: $phrase", PHOTO_RULES.contains(phrase, ignoreCase = true))
        }
    }
}
