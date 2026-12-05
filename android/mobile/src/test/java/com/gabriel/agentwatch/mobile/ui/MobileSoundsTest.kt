package com.gabriel.agentwatch.mobile.ui

import com.gabriel.agentwatch.data.InMemoryKeyValueStore
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MobileSoundsTest {

    @Test
    fun soundPrefsDefaultsOnAndPersistsAcrossInstances() {
        val store = InMemoryKeyValueStore()
        val first = SoundPrefs(store)
        assertTrue(first.conversationTones)

        first.conversationTones = false
        assertFalse(first.conversationTones)

        val second = SoundPrefs(store)
        assertFalse(second.conversationTones)
    }

    @Test
    fun soundGateRespectsToggleRingerModeAndPerSoundCooldown() {
        var now = 1_000L
        val gate = SoundGate(minIntervalMs = 180L, clock = { now })

        // Disabled or non-normal ringer mode (vibrate/silent) always blocks playback.
        assertFalse(gate.tryAcquire(ConversationSound.MESSAGE_SENT, enabled = false, ringerNormal = true))
        assertFalse(gate.tryAcquire(ConversationSound.MESSAGE_SENT, enabled = true, ringerNormal = false))

        // First play succeeds; rapid repeat within cooldown is throttled.
        assertTrue(gate.tryAcquire(ConversationSound.MESSAGE_SENT, enabled = true, ringerNormal = true))
        now += 50L
        assertFalse(gate.tryAcquire(ConversationSound.MESSAGE_SENT, enabled = true, ringerNormal = true))

        // Different sound is not blocked by MESSAGE_SENT's cooldown.
        assertTrue(gate.tryAcquire(ConversationSound.MESSAGE_RECEIVED, enabled = true, ringerNormal = true))

        // Once cooldown elapses, MESSAGE_SENT can play again.
        now += 150L
        assertTrue(gate.tryAcquire(ConversationSound.MESSAGE_SENT, enabled = true, ringerNormal = true))
    }
}
