package com.gabriel.agentwatch.mobile.ui.logic

import com.gabriel.agentwatch.data.InMemoryKeyValueStore
import com.gabriel.agentwatch.mobile.ui.VoicePrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceLanguageTest {

    @Test
    fun normalizeLanguageTagHandlesUnderscoresCaseAndInvalidInput() {
        assertEquals("es-ES", normalizeLanguageTag("es_es"))
        assertEquals("en-US", normalizeLanguageTag("  en-us "))
        assertEquals("es-419", normalizeLanguageTag("es-419"))
        assertNull(normalizeLanguageTag(""))
        assertNull(normalizeLanguageTag("   "))
        assertNull(normalizeLanguageTag("auto"))
        assertNull(normalizeLanguageTag("und"))
    }

    @Test
    fun mergeDeviceLanguagesDeduplicatesAndPreservesSystemPriority() {
        val merged = mergeDeviceLanguages(
            systemTags = listOf("en-US"),
            imeTags = listOf("en_US", "es_US", "es-US", "fr_FR")
        )
        assertEquals(listOf("en-US", "es-US", "fr-FR"), merged)
    }

    @Test
    fun buildVoiceLanguageOptionsPutsAutoThenDeviceThenMissingFallbacks() {
        val options = buildVoiceLanguageOptions(
            deviceLanguages = listOf("en-US", "es-419"),
            selectedTag = VOICE_LANGUAGE_AUTO,
            autoLabel = "Auto"
        )
        assertEquals(VOICE_LANGUAGE_AUTO, options[0].tag)
        assertEquals("en-US", options[1].tag)
        assertEquals("es-419", options[2].tag)
        // Device already covers English and Spanish, so fallback en-US/es-US/es-ES are skipped.
        assertFalse(options.any { it.tag == "es-ES" })
        assertFalse(options.any { it.tag == "es-US" })
        // Other common fallbacks are still available.
        assertTrue(options.any { it.tag == "pt-BR" })
        assertTrue(options.any { it.tag == "fr-FR" })
    }

    @Test
    fun buildVoiceLanguageOptionsIncludesFallbackSpanishWhenDeviceOnlyHasEnglish() {
        val options = buildVoiceLanguageOptions(
            deviceLanguages = listOf("en-US"),
            selectedTag = VOICE_LANGUAGE_AUTO
        )
        assertTrue(options.any { it.tag == "es-US" })
        assertTrue(options.any { it.tag == "es-ES" })
    }

    @Test
    fun resolveSpeechIntentConfigExplicitLanguageLocksAndDisablesSwitch() {
        val config = resolveSpeechIntentConfig(
            selectedTag = "es_ES",
            deviceLanguages = listOf("en-US", "es-ES"),
            sdkInt = 35
        )
        assertEquals("es-ES", config.primaryLanguage)
        assertEquals("es-ES", config.languagePreference)
        assertFalse(config.enableLanguageDetection)
        assertFalse(config.enableLanguageSwitch)
        assertTrue(config.allowedSwitchLanguages.isEmpty())
    }

    @Test
    fun resolveSpeechIntentConfigAutoOnApi34WithBilingualDeviceRestrictsSwitchPool() {
        val config = resolveSpeechIntentConfig(
            selectedTag = VOICE_LANGUAGE_AUTO,
            deviceLanguages = listOf("en-US", "es-US"),
            sdkInt = 34
        )
        assertEquals("en-US", config.primaryLanguage)
        assertNull(config.languagePreference)
        assertTrue(config.enableLanguageDetection)
        assertTrue(config.enableLanguageSwitch)
        assertEquals(listOf("en-US", "es-US"), config.allowedSwitchLanguages)
    }

    @Test
    fun resolveSpeechIntentConfigAutoOnApi34WithSingleDeviceLanguageLeavesPoolOpen() {
        val config = resolveSpeechIntentConfig(
            selectedTag = VOICE_LANGUAGE_AUTO,
            deviceLanguages = listOf("en-US"),
            sdkInt = 35
        )
        assertEquals("en-US", config.primaryLanguage)
        assertTrue(config.enableLanguageDetection)
        assertTrue(config.enableLanguageSwitch)
        // Never lock allowedSwitchLanguages to a single language; leave open for installed packs.
        assertTrue(config.allowedSwitchLanguages.isEmpty())
    }

    @Test
    fun resolveSpeechIntentConfigAutoBelowApi34OmitsHardcodedLanguage() {
        val config = resolveSpeechIntentConfig(
            selectedTag = VOICE_LANGUAGE_AUTO,
            deviceLanguages = listOf("en-US", "es-ES"),
            sdkInt = 33
        )
        assertNull(config.primaryLanguage)
        assertNull(config.languagePreference)
        assertFalse(config.enableLanguageDetection)
        assertFalse(config.enableLanguageSwitch)
        assertTrue(config.allowedSwitchLanguages.isEmpty())
    }

    @Test
    fun voiceLanguageBadgeFormatsAutoDetectedAndExplicitCodes() {
        assertEquals("Auto", voiceLanguageBadge(VOICE_LANGUAGE_AUTO, detectedTag = null))
        assertEquals("Auto · ES", voiceLanguageBadge(VOICE_LANGUAGE_AUTO, detectedTag = "es-US"))
        assertEquals("ES", voiceLanguageBadge("es-ES", detectedTag = "en-US"))
        assertEquals("EN", voiceLanguageBadge("en-US", detectedTag = null))
    }

    @Test
    fun voicePrefsDefaultsToAutoNormalizesAndPersists() {
        val store = InMemoryKeyValueStore()
        val first = VoicePrefs(store)
        assertEquals(VOICE_LANGUAGE_AUTO, first.languageTag)

        first.languageTag = "es_US"
        assertEquals("es-US", first.languageTag)

        val second = VoicePrefs(store)
        assertEquals("es-US", second.languageTag)

        second.languageTag = "invalid___"
        assertEquals(VOICE_LANGUAGE_AUTO, second.languageTag)
    }
}
