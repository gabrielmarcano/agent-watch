package com.gabriel.agentwatch.mobile

import android.app.Application
import android.content.Context
import com.gabriel.agentwatch.mobile.push.MobileNotifications
import com.gabriel.agentwatch.mobile.ui.MobileChatState
import com.gabriel.agentwatch.mobile.ui.MobileSounds
import com.gabriel.agentwatch.mobile.ui.SharedPrefsChatStateStorage
import com.gabriel.agentwatch.mobile.ui.SoundPrefs
import com.gabriel.agentwatch.mobile.ui.VoicePrefs
import com.gabriel.agentwatch.mobile.ui.logic.OutboxDispatcher
import com.gabriel.agentwatch.mobile.ui.logic.RelayPromptTransport
import com.gabriel.agentwatch.model.AgentKey
import com.gabriel.agentwatch.network.AgentsUpdate
import com.gabriel.agentwatch.network.RelayObservers
import com.gabriel.agentwatch.network.RelayRepository
import com.gabriel.agentwatch.network.UiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Creates the notification channels once per process; the FCM service may start without the activity. */
class MobileApplication : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var chatState: MobileChatState
        private set

    lateinit var outboxDispatcher: OutboxDispatcher
        private set

    lateinit var soundPrefs: SoundPrefs
        private set

    lateinit var sounds: MobileSounds
        private set

    lateinit var voicePrefs: VoicePrefs
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        chatState = testChatState ?: MobileChatState(SharedPrefsChatStateStorage(this))
        outboxDispatcher = OutboxDispatcher(
            chatState = chatState,
            transport = RelayPromptTransport,
            scope = appScope
        )
        soundPrefs = SoundPrefs(this)
        sounds = MobileSounds(this, soundPrefs)
        voicePrefs = VoicePrefs(this)

        RelayRepository.observers = object : RelayObservers {
            override fun onAgentsUpdated(context: Context, update: AgentsUpdate) {
                MobileNotifications.dismissStale(context, update)
            }

            override fun onState(context: Context, state: UiState, pinned: AgentKey?) {
                outboxDispatcher.onRelayState(state)
            }

            override fun onAuthCleared(context: Context) {
                MobileNotifications.cancelAll(context)
                chatState.clearAll()
            }
        }

        MobileNotifications.ensure(this)
    }

    companion object {
        private var instance: MobileApplication? = null

        fun get(): MobileApplication =
            instance ?: error("MobileApplication not initialized")

        var testChatState: MobileChatState? = null

        fun chatState(context: Context): MobileChatState =
            testChatState ?: (context.applicationContext as? MobileApplication)?.chatState
                ?: MobileChatState(SharedPrefsChatStateStorage(context))

        fun outboxDispatcher(context: Context): OutboxDispatcher? =
            (context.applicationContext as? MobileApplication)?.outboxDispatcher

        fun soundPrefs(context: Context): SoundPrefs =
            (context.applicationContext as? MobileApplication)?.soundPrefs ?: SoundPrefs(context)

        fun sounds(context: Context): MobileSounds? =
            (context.applicationContext as? MobileApplication)?.sounds

        fun voicePrefs(context: Context): VoicePrefs =
            (context.applicationContext as? MobileApplication)?.voicePrefs ?: VoicePrefs(context)
    }
}
