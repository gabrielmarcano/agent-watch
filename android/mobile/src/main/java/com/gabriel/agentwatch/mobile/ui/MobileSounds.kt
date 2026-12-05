package com.gabriel.agentwatch.mobile.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import androidx.compose.runtime.mutableStateOf
import com.gabriel.agentwatch.data.KeyValueStore
import com.gabriel.agentwatch.data.SharedPrefsKeyValueStore
import com.gabriel.agentwatch.mobile.R

/**
 * Curated Tier-1 in-app conversation tones (intentionally minimal so sounds feel purposeful and
 * calm rather than noisy; haptics cover navigation and control taps).
 */
enum class ConversationSound {
    /** Soft upward pop when an outgoing message is confirmed sent by the relay. */
    MESSAGE_SENT,
    /** Warm descending drop when a new agent reply arrives in the currently open chat. */
    MESSAGE_RECEIVED,
    /** Calm two-note rising chime when an approval or question prompt arrives in the open chat. */
    PROMPT_ARRIVED
}

/**
 * Persisted audio preference for in-app conversation tones, mirroring WhatsApp's "Conversation
 * tones" setting. Observable by Compose so Settings updates immediately.
 */
class SoundPrefs(private val store: KeyValueStore) {
    constructor(context: Context) : this(
        SharedPrefsKeyValueStore(context.getSharedPreferences("AgentWatchPhoneSound", Context.MODE_PRIVATE))
    )

    private val enabledState = mutableStateOf(store.getBoolean(KEY_CONVERSATION_TONES, true))

    var conversationTones: Boolean
        get() = enabledState.value
        set(value) {
            enabledState.value = value
            store.putBoolean(KEY_CONVERSATION_TONES, value)
        }

    companion object {
        private const val KEY_CONVERSATION_TONES = "conversation_tones"
    }
}

/**
 * Pure playback eligibility and burst-throttling gate (unit-testable without Android audio).
 * Enforces the user's setting, Android's ringer mode, and a per-sound cooldown so reconnect bursts
 * never stutter.
 */
class SoundGate(
    private val minIntervalMs: Long = 180L,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val lock = Any()
    private val lastPlayed = mutableMapOf<ConversationSound, Long>()

    fun tryAcquire(sound: ConversationSound, enabled: Boolean, ringerNormal: Boolean): Boolean {
        if (!enabled || !ringerNormal) return false
        synchronized(lock) {
            val now = clock()
            val prev = lastPlayed[sound]
            if (prev != null && now - prev < minIntervalMs) return false
            lastPlayed[sound] = now
            return true
        }
    }
}

/**
 * Low-latency `SoundPool` player for [ConversationSound].
 *
 * Audio etiquette:
 * - Uses `USAGE_ASSISTANCE_SONIFICATION` / `CONTENT_TYPE_SONIFICATION` and never requests audio
 *   focus, so music and podcasts keep playing uninterrupted.
 * - Completely silent whenever the phone's ringer mode is Vibrate or Silent, or when the user
 *   disables Conversation tones in Settings.
 */
class MobileSounds(
    context: Context,
    val prefs: SoundPrefs = SoundPrefs(context)
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val gate = SoundGate()
    private val loaded = mutableSetOf<Int>()
    private val soundIds = mutableMapOf<ConversationSound, Int>()

    private val soundPool: SoundPool = SoundPool.Builder()
        .setMaxStreams(3)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()
        .apply {
            setOnLoadCompleteListener { _, sampleId, status ->
                if (status == 0) {
                    synchronized(loaded) { loaded += sampleId }
                }
            }
            soundIds[ConversationSound.MESSAGE_SENT] = load(appContext, R.raw.snd_message_sent, 1)
            soundIds[ConversationSound.MESSAGE_RECEIVED] = load(appContext, R.raw.snd_message_received, 1)
            soundIds[ConversationSound.PROMPT_ARRIVED] = load(appContext, R.raw.snd_prompt_arrived, 1)
        }

    fun play(sound: ConversationSound) {
        val ringerNormal = audioManager?.ringerMode == AudioManager.RINGER_MODE_NORMAL
        if (!gate.tryAcquire(sound, enabled = prefs.conversationTones, ringerNormal = ringerNormal)) return
        val id = soundIds[sound] ?: return
        val isReady = synchronized(loaded) { id in loaded }
        if (!isReady) return
        val volume = when (sound) {
            ConversationSound.MESSAGE_SENT -> 0.85f
            ConversationSound.MESSAGE_RECEIVED -> 0.75f
            ConversationSound.PROMPT_ARRIVED -> 0.80f
        }
        soundPool.play(id, volume, volume, 1, 0, 1.0f)
    }

    fun release() {
        soundPool.release()
    }
}
