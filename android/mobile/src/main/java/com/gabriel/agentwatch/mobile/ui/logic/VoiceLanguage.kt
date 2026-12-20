package com.gabriel.agentwatch.mobile.ui.logic

import java.util.Locale

/** Persisted preference value meaning "detect and switch automatically across languages". */
const val VOICE_LANGUAGE_AUTO = "auto"

/** Minimum Android SDK version that supports `EXTRA_ENABLE_LANGUAGE_DETECTION` / `SWITCH`. */
const val API_LANGUAGE_SWITCH = 34

/**
 * Common fallback speech recognition languages shown in the voice language picker when the
 * device's system locales and enabled IME subtypes do not already cover them.
 */
val DEFAULT_COMMON_VOICE_LANGUAGES: List<String> = listOf(
    "en-US",
    "es-US",
    "es-ES",
    "pt-BR",
    "fr-FR",
    "de-DE",
    "it-IT"
)

data class VoiceLanguageOption(
    val tag: String,
    val label: String,
    val shortCode: String
)

/**
 * Pure, testable specification of the language extras to attach to
 * `RecognizerIntent.ACTION_RECOGNIZE_SPEECH`.
 */
data class SpeechIntentConfig(
    val primaryLanguage: String? = null,
    val languagePreference: String? = null,
    val enableLanguageDetection: Boolean = false,
    val enableLanguageSwitch: Boolean = false,
    val allowedSwitchLanguages: List<String> = emptyList()
)

private val BCP47_SUBTAGS = Regex("^[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8})*$")

/**
 * Normalizes a locale string (such as `"es_ES"`, `"en-us"`, or `"es-419"`) into a canonical
 * hyphenated BCP-47 language tag, or returns `null` when empty, invalid, or undetermined.
 */
fun normalizeLanguageTag(raw: String?): String? {
    val cleaned = raw?.trim().orEmpty().replace('_', '-')
    if (cleaned.isEmpty() || cleaned.equals(VOICE_LANGUAGE_AUTO, ignoreCase = true)) return null
    if (!BCP47_SUBTAGS.matches(cleaned)) return null
    val locale = Locale.forLanguageTag(cleaned)
    val language = locale.language
    if (language.isNullOrBlank() || language.equals("und", ignoreCase = true)) return null
    val tag = locale.toLanguageTag()
    return tag.takeIf { it.isNotBlank() && !it.equals("und", ignoreCase = true) }
}

/**
 * Merges the phone's system locales and enabled keyboard (IME) languages into an ordered,
 * deduplicated list of canonical BCP-47 tags. System locales come first so the primary system
 * language stays first when seeding automatic language switching.
 */
fun mergeDeviceLanguages(
    systemTags: List<String>,
    imeTags: List<String>
): List<String> {
    val seen = LinkedHashSet<String>()
    val result = mutableListOf<String>()
    for (raw in systemTags + imeTags) {
        val tag = normalizeLanguageTag(raw) ?: continue
        if (seen.add(tag.lowercase(Locale.ROOT))) {
            result.add(tag)
        }
    }
    return result
}

/** Short uppercase badge code for a BCP-47 tag (e.g. `"es-US"` -> `"ES"`). */
fun languageShortCode(tag: String): String {
    val normalized = normalizeLanguageTag(tag) ?: return ""
    val locale = Locale.forLanguageTag(normalized)
    return locale.language.uppercase(Locale.ROOT)
}

/**
 * Human-readable native label for a BCP-47 tag (e.g. `"es-ES"` -> `"Español (España)"`,
 * `"en-US"` -> `"English (United States)"`).
 */
fun languageDisplayName(tag: String): String {
    val normalized = normalizeLanguageTag(tag) ?: return tag
    val locale = Locale.forLanguageTag(normalized)
    val display = locale.getDisplayName(locale).ifBlank { normalized }
    return display.replaceFirstChar { ch ->
        if (ch.isLowerCase()) ch.titlecase(locale) else ch.toString()
    }
}

/**
 * Builds the ordered options for the voice language picker:
 * 1. `Auto` (multilingual detection)
 * 2. All languages configured on the device (system locales + keyboard subtypes)
 * 3. Currently selected language, if not already listed
 * 4. Common fallback languages whose base language is not yet represented
 */
fun buildVoiceLanguageOptions(
    deviceLanguages: List<String>,
    selectedTag: String = VOICE_LANGUAGE_AUTO,
    autoLabel: String = "Auto",
    fallbackLanguages: List<String> = DEFAULT_COMMON_VOICE_LANGUAGES
): List<VoiceLanguageOption> {
    val options = mutableListOf(
        VoiceLanguageOption(
            tag = VOICE_LANGUAGE_AUTO,
            label = autoLabel,
            shortCode = autoLabel
        )
    )
    val seenTags = LinkedHashSet<String>()
    val deviceBaseLanguages = LinkedHashSet<String>()

    fun addTag(raw: String, trackBase: Boolean) {
        val normalized = normalizeLanguageTag(raw) ?: return
        if (!seenTags.add(normalized.lowercase(Locale.ROOT))) return
        if (trackBase) {
            deviceBaseLanguages.add(Locale.forLanguageTag(normalized).language.lowercase(Locale.ROOT))
        }
        options.add(
            VoiceLanguageOption(
                tag = normalized,
                label = languageDisplayName(normalized),
                shortCode = languageShortCode(normalized)
            )
        )
    }

    deviceLanguages.forEach { addTag(it, trackBase = true) }
    if (!selectedTag.equals(VOICE_LANGUAGE_AUTO, ignoreCase = true)) {
        addTag(selectedTag, trackBase = false)
    }
    for (fallback in fallbackLanguages) {
        val normalized = normalizeLanguageTag(fallback) ?: continue
        val base = Locale.forLanguageTag(normalized).language.lowercase(Locale.ROOT)
        if (base !in deviceBaseLanguages) {
            addTag(normalized, trackBase = false)
        }
    }
    return options
}

/**
 * Computes the `RecognizerIntent` language configuration for a dictation session.
 *
 * - Explicit language (`selectedTag != "auto"`): locks `EXTRA_LANGUAGE` and
 *   `EXTRA_LANGUAGE_PREFERENCE` to that BCP-47 tag and disables automatic switching.
 * - Auto mode on Android 14+ (`sdkInt >= 34`): enables language detection and balanced
 *   automatic language switching, passing the device's combined system + keyboard languages
 *   as the allowed switch pool whenever two or more distinct base languages are configured.
 *   When only one base language is discovered on the device, the allowed pool is left unset so
 *   the recognizer can still switch across any speech packs installed on the phone.
 * - Auto mode on Android 11-13 (`sdkInt < 34`): omits `EXTRA_LANGUAGE` so Google Speech
 *   Services uses its own configured voice languages instead of hard-locking to the OS UI locale.
 */
fun resolveSpeechIntentConfig(
    selectedTag: String,
    deviceLanguages: List<String>,
    sdkInt: Int
): SpeechIntentConfig {
    val explicit = if (selectedTag.equals(VOICE_LANGUAGE_AUTO, ignoreCase = true)) {
        null
    } else {
        normalizeLanguageTag(selectedTag)
    }
    if (explicit != null) {
        return SpeechIntentConfig(
            primaryLanguage = explicit,
            languagePreference = explicit,
            enableLanguageDetection = false,
            enableLanguageSwitch = false,
            allowedSwitchLanguages = emptyList()
        )
    }

    val normalizedDevice = mergeDeviceLanguages(deviceLanguages, emptyList())
    if (sdkInt >= API_LANGUAGE_SWITCH) {
        val distinctBases = normalizedDevice
            .map { Locale.forLanguageTag(it).language.lowercase(Locale.ROOT) }
            .distinct()
        return SpeechIntentConfig(
            primaryLanguage = normalizedDevice.firstOrNull(),
            languagePreference = null,
            enableLanguageDetection = true,
            enableLanguageSwitch = true,
            allowedSwitchLanguages = if (distinctBases.size >= 2) normalizedDevice else emptyList()
        )
    }

    return SpeechIntentConfig()
}

/**
 * Compact label shown on the voice tray language pill:
 * - Explicit language: `"ES"`, `"EN"`, etc.
 * - Auto with live detection: `"Auto · ES"`
 * - Auto before detection: `"Auto"`
 */
fun voiceLanguageBadge(
    selectedTag: String,
    detectedTag: String?,
    autoLabel: String = "Auto"
): String {
    if (!selectedTag.equals(VOICE_LANGUAGE_AUTO, ignoreCase = true)) {
        val code = languageShortCode(selectedTag)
        if (code.isNotEmpty()) return code
    }
    val detectedCode = detectedTag?.let { languageShortCode(it) }.orEmpty()
    return if (detectedCode.isNotEmpty()) "$autoLabel · $detectedCode" else autoLabel
}
