package com.gabriel.agentwatch.mobile.ui

import android.content.Context
import android.os.LocaleList
import android.view.inputmethod.InputMethodManager
import androidx.compose.runtime.mutableStateOf
import com.gabriel.agentwatch.data.KeyValueStore
import com.gabriel.agentwatch.data.SharedPrefsKeyValueStore
import com.gabriel.agentwatch.mobile.ui.logic.VOICE_LANGUAGE_AUTO
import com.gabriel.agentwatch.mobile.ui.logic.mergeDeviceLanguages
import com.gabriel.agentwatch.mobile.ui.logic.normalizeLanguageTag

/**
 * Persisted voice dictation language preference (`"auto"` for automatic multilingual detection,
 * or an explicit BCP-47 tag such as `"es-US"` or `"en-US"`). Observable by Compose so both the
 * voice tray pill and Settings stay in sync immediately.
 */
class VoicePrefs(private val store: KeyValueStore) {
    constructor(context: Context) : this(
        SharedPrefsKeyValueStore(context.getSharedPreferences("AgentWatchPhoneVoice", Context.MODE_PRIVATE))
    )

    private val languageState = mutableStateOf(
        readStoredLanguage(store.getString(KEY_LANGUAGE, VOICE_LANGUAGE_AUTO))
    )

    var languageTag: String
        get() = languageState.value
        set(value) {
            val normalized = readStoredLanguage(value)
            languageState.value = normalized
            store.putString(KEY_LANGUAGE, normalized)
        }

    companion object {
        private const val KEY_LANGUAGE = "voice_language"

        private fun readStoredLanguage(raw: String?): String {
            if (raw.isNullOrBlank() || raw.equals(VOICE_LANGUAGE_AUTO, ignoreCase = true)) {
                return VOICE_LANGUAGE_AUTO
            }
            return normalizeLanguageTag(raw) ?: VOICE_LANGUAGE_AUTO
        }
    }
}

/**
 * Discovers the user's configured languages from Android's system locale list and enabled keyboard
 * (IME) subtypes so bilingual setups (for example an English phone UI with a Spanish keyboard)
 * are recognized automatically.
 */
fun discoverDeviceVoiceLanguages(context: Context): List<String> {
    val systemTags = buildList {
        val locales = LocaleList.getDefault()
        for (i in 0 until locales.size()) {
            val tag = locales.get(i).toLanguageTag()
            if (tag.isNotBlank()) add(tag)
        }
    }
    val imeTags = buildList {
        runCatching {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                ?: return@runCatching
            for (ime in imm.enabledInputMethodList) {
                val subtypes = imm.getEnabledInputMethodSubtypeList(ime, true)
                for (subtype in subtypes) {
                    if (subtype.mode != "keyboard") continue
                    val tag = subtype.languageTag.ifBlank {
                        @Suppress("DEPRECATION")
                        subtype.locale
                    }
                    if (tag.isNotBlank()) add(tag)
                }
            }
        }
    }
    return mergeDeviceLanguages(systemTags = systemTags, imeTags = imeTags)
}
