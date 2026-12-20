package com.gabriel.agentwatch.mobile.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.gabriel.agentwatch.mobile.MobileApplication
import com.gabriel.agentwatch.mobile.R
import com.gabriel.agentwatch.mobile.ui.logic.ComposerAction
import com.gabriel.agentwatch.mobile.ui.logic.MAX_WAVEFORM_BARS
import com.gabriel.agentwatch.mobile.ui.logic.SpeechIntentConfig
import com.gabriel.agentwatch.mobile.ui.logic.VOICE_LANGUAGE_AUTO
import com.gabriel.agentwatch.mobile.ui.logic.VoiceDictationReducer
import com.gabriel.agentwatch.mobile.ui.logic.VoiceDictationState
import com.gabriel.agentwatch.mobile.ui.logic.VoiceDragAction
import com.gabriel.agentwatch.mobile.ui.logic.VoiceError
import com.gabriel.agentwatch.mobile.ui.logic.VoiceMode
import com.gabriel.agentwatch.mobile.ui.logic.buildVoiceLanguageOptions
import com.gabriel.agentwatch.mobile.ui.logic.classifyVoiceDrag
import com.gabriel.agentwatch.mobile.ui.logic.composerActionFor
import com.gabriel.agentwatch.mobile.ui.logic.formatVoiceDuration
import com.gabriel.agentwatch.mobile.ui.logic.resolveSpeechIntentConfig
import com.gabriel.agentwatch.mobile.ui.logic.voiceLanguageBadge
import com.gabriel.agentwatch.mobile.ui.theme.agentBubbleColor
import com.gabriel.agentwatch.mobile.ui.theme.chatCanvasColor
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val QUICK_TAP_LOCK_MS = 260L
private const val RELEASE_FINALIZE_TIMEOUT_MS = 550L

/**
 * Refined MD3 chat composer with a morphing Mic/Send action button and WhatsApp-style voice
 * dictation (hold to talk, slide left to cancel, slide up or quick-tap to lock into a hands-free
 * tray with live waveform, timer, pause/resume, delete, and send).
 */
@Composable
fun ChatComposer(
    draftState: TextFieldState,
    onDraftEdited: () -> Unit,
    busy: Boolean,
    waiting: Boolean,
    error: String?,
    onSendDraft: () -> Unit,
    onSendVoiceText: (String) -> Unit
) {
    val context = LocalContext.current
    val voicePrefs = remember(context) { MobileApplication.voicePrefs(context) }
    val hapticView = rememberHapticView()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    var voice by remember { mutableStateOf(VoiceDictationState()) }
    var dragX by remember { mutableFloatStateOf(0f) }
    var dragY by remember { mutableFloatStateOf(0f) }
    var pendingHoldSend by remember { mutableStateOf(false) }
    var releaseTimeoutJob by remember { mutableStateOf<Job?>(null) }
    var languageSheetOpen by remember { mutableStateOf(false) }

    val latestVoice by rememberUpdatedState(voice)
    val latestOnSendVoice by rememberUpdatedState(onSendVoiceText)
    val latestOnDraftEdited by rememberUpdatedState(onDraftEdited)

    LaunchedEffect(draftState) {
        snapshotFlow { draftState.text.toString() }
            .drop(1)
            .collect {
                if (latestVoice.error != null) voice = latestVoice.copy(error = null)
                latestOnDraftEdited()
            }
    }

    fun finishAndSend(stateSnapshot: VoiceDictationState) {
        releaseTimeoutJob?.cancel()
        releaseTimeoutJob = null
        pendingHoldSend = false
        val (text, next) = VoiceDictationReducer.consumeForSend(stateSnapshot)
        voice = next
        if (text != null) {
            MobileHaptics.send(hapticView)
            latestOnSendVoice(text)
        } else {
            voice = VoiceDictationState(mode = VoiceMode.IDLE, error = VoiceError.NO_SPEECH)
        }
    }

    val bridge = rememberSpeechBridge(
        selectedLanguageTag = voicePrefs.languageTag,
        onPartial = { text ->
            voice = VoiceDictationReducer.onPartialResult(latestVoice, text)
        },
        onFinal = { text ->
            val updated = VoiceDictationReducer.onFinalResult(latestVoice, text)
            if (pendingHoldSend) {
                finishAndSend(updated)
            } else {
                voice = updated
            }
        },
        onRms = { rms ->
            voice = VoiceDictationReducer.onAmplitude(latestVoice, rms)
        },
        onLanguageDetected = { tag ->
            voice = VoiceDictationReducer.onLanguageDetected(latestVoice, tag)
        },
        onError = { err ->
            if (pendingHoldSend) {
                finishAndSend(latestVoice)
            } else {
                voice = VoiceDictationReducer.onRecognizerError(latestVoice, err)
            }
        }
    )

    fun startDictation(lockedImmediately: Boolean, languageTag: String = voicePrefs.languageTag) {
        if (waiting || busy) return
        if (!bridge.isAvailable()) {
            voice = VoiceDictationState(mode = VoiceMode.IDLE, error = VoiceError.UNAVAILABLE)
            return
        }
        releaseTimeoutJob?.cancel()
        pendingHoldSend = false
        dragX = 0f
        dragY = 0f
        val started = VoiceDictationReducer.startHolding(latestVoice)
        voice = if (lockedImmediately) VoiceDictationReducer.lock(started) else started
        MobileHaptics.tick(hapticView)
        bridge.startListening(languageTag)
    }

    fun cancelDictation() {
        releaseTimeoutJob?.cancel()
        pendingHoldSend = false
        dragX = 0f
        dragY = 0f
        bridge.cancel()
        voice = VoiceDictationReducer.cancel()
    }

    fun pauseDictation() {
        MobileHaptics.tick(hapticView)
        bridge.stopListening()
        voice = VoiceDictationReducer.pause(latestVoice)
    }

    fun resumeDictation(languageTag: String = voicePrefs.languageTag) {
        if (!bridge.isAvailable()) {
            voice = VoiceDictationState(mode = VoiceMode.IDLE, error = VoiceError.UNAVAILABLE)
            return
        }
        MobileHaptics.tick(hapticView)
        voice = VoiceDictationReducer.resume(latestVoice)
        bridge.startListening(languageTag)
    }

    fun switchVoiceLanguage(newTag: String) {
        voicePrefs.languageTag = newTag
        val current = latestVoice
        if (current.mode == VoiceMode.LOCKED_RECORDING) {
            bridge.cancel()
            val paused = VoiceDictationReducer.pause(current).copy(detectedLanguage = null)
            voice = VoiceDictationReducer.resume(paused)
            bridge.startListening(newTag)
        } else {
            voice = current.copy(detectedLanguage = null)
        }
    }

    fun sendLockedDictation() {
        bridge.stopListening()
        finishAndSend(latestVoice)
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startDictation(lockedImmediately = true)
        } else {
            voice = VoiceDictationState(mode = VoiceMode.IDLE, error = VoiceError.PERMISSION_DENIED)
        }
    }

    fun hasAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    // Cancel active recording if a blocking prompt arrives mid-dictation.
    LaunchedEffect(waiting) {
        if (waiting && voice.mode != VoiceMode.IDLE) cancelDictation()
    }

    // Smooth 100ms elapsed-time ticker while actively listening.
    LaunchedEffect(voice.mode) {
        if (voice.mode == VoiceMode.HOLDING || voice.mode == VoiceMode.LOCKED_RECORDING) {
            while (true) {
                delay(100L)
                voice = VoiceDictationReducer.onTick(voice, 100L)
            }
        }
    }

    val voiceErrorText = voice.error?.let { stringResource(voiceErrorRes(it)) }
    val bannerError = error ?: voiceErrorText
    val isLocked = voice.mode == VoiceMode.LOCKED_RECORDING || voice.mode == VoiceMode.LOCKED_PAUSED

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (isLocked) MaterialTheme.colorScheme.surfaceContainer else chatCanvasColor())
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
    ) {
        AnimatedVisibility(visible = bannerError != null && !isLocked) {
            bannerError?.let { message ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Filled.Warning,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.error
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = message,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    if (error != null) {
                        TextButton(onClick = onSendDraft) { Text(stringResource(R.string.update_retry)) }
                    }
                }
            }
        }

        if (isLocked) {
            val autoLabel = stringResource(R.string.voice_lang_auto)
            LockedVoiceTray(
                voice = voice,
                languageBadge = voiceLanguageBadge(
                    selectedTag = voicePrefs.languageTag,
                    detectedTag = voice.detectedLanguage,
                    autoLabel = autoLabel
                ),
                canSend = !busy && !waiting && voice.transcript.isNotBlank(),
                onLanguageClick = {
                    MobileHaptics.tick(hapticView)
                    languageSheetOpen = true
                },
                onDelete = {
                    MobileHaptics.reject(hapticView)
                    cancelDictation()
                },
                onTogglePause = {
                    if (voice.mode == VoiceMode.LOCKED_RECORDING) pauseDictation() else resumeDictation()
                },
                onSend = ::sendLockedDictation
            )
        } else {
            val cancelThresholdPx = with(density) { 88.dp.toPx() }
            val lockThresholdPx = with(density) { 68.dp.toPx() }
            val action by remember(draftState) {
                derivedStateOf { composerActionFor(draftState.text) }
            }
            val isHolding = voice.mode == VoiceMode.HOLDING

            // Floating lock affordance above the mic button while holding.
            Box(Modifier.fillMaxWidth()) {
                androidx.compose.animation.AnimatedVisibility(
                    visible = isHolding,
                    enter = slideInVertically { it / 2 } + fadeIn(),
                    exit = slideOutVertically { it / 2 } + fadeOut(),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 12.dp, bottom = 64.dp)
                ) {
                    LockHintPill(progress = (-dragY / lockThresholdPx).coerceIn(0f, 1f))
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp),
                        shape = RoundedCornerShape(26.dp),
                        color = agentBubbleColor(),
                        border = BorderStroke(
                            0.5.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                        ),
                        shadowElevation = 0.dp
                    ) {
                        if (isHolding) {
                            HoldingStatusStrip(
                                elapsedMs = voice.elapsedMs,
                                transcript = voice.transcript,
                                dragX = dragX,
                                cancelProgress = (-dragX / cancelThresholdPx).coerceIn(0f, 1f)
                            )
                        } else {
                            ComposerTextInput(
                                draftState = draftState,
                                placeholder = stringResource(
                                    if (waiting) R.string.chat_answer_first else R.string.chat_composer_hint
                                )
                            )
                        }
                    }

                    Spacer(Modifier.width(6.dp))

                    ComposerActionButton(
                        action = action,
                        enabled = !busy && !waiting,
                        holding = isHolding,
                        onSendClick = onSendDraft,
                        modifier = if (action == ComposerAction.MIC && !busy && !waiting) {
                            Modifier.pointerInput(cancelThresholdPx, lockThresholdPx) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    if (!hasAudioPermission()) {
                                        permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                        return@awaitEachGesture
                                    }
                                    val downTime = System.currentTimeMillis()
                                    startDictation(lockedImmediately = false)
                                    var totalX = 0f
                                    var totalY = 0f
                                    var resolved = false

                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!change.pressed) break
                                        val delta = change.position - change.previousPosition
                                        totalX += delta.x
                                        totalY += delta.y
                                        dragX = totalX.coerceAtMost(0f)
                                        dragY = totalY.coerceAtMost(0f)
                                        change.consume()

                                        when (classifyVoiceDrag(totalX, totalY, cancelThresholdPx, lockThresholdPx)) {
                                            VoiceDragAction.CANCEL -> {
                                                MobileHaptics.reject(hapticView)
                                                cancelDictation()
                                                resolved = true
                                                break
                                            }
                                            VoiceDragAction.LOCK -> {
                                                MobileHaptics.gestureThreshold(hapticView)
                                                dragX = 0f
                                                dragY = 0f
                                                voice = VoiceDictationReducer.lock(latestVoice)
                                                resolved = true
                                                break
                                            }
                                            VoiceDragAction.NONE -> Unit
                                        }
                                    }

                                    if (!resolved && latestVoice.mode == VoiceMode.HOLDING) {
                                        dragX = 0f
                                        dragY = 0f
                                        val holdDuration = System.currentTimeMillis() - downTime
                                        if (holdDuration < QUICK_TAP_LOCK_MS) {
                                            voice = VoiceDictationReducer.lock(latestVoice)
                                        } else {
                                            pendingHoldSend = true
                                            bridge.stopListening()
                                            releaseTimeoutJob = scope.launch {
                                                delay(RELEASE_FINALIZE_TIMEOUT_MS)
                                                if (pendingHoldSend) finishAndSend(latestVoice)
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            Modifier
                        }
                    )
                }
            }
        }
    }

    if (languageSheetOpen) {
        VoiceLanguageSheet(
            selectedTag = voicePrefs.languageTag,
            onSelect = { tag ->
                languageSheetOpen = false
                MobileHaptics.tick(hapticView)
                switchVoiceLanguage(tag)
            },
            onDismiss = { languageSheetOpen = false }
        )
    }
}

@Composable
private fun ComposerTextInput(
    draftState: TextFieldState,
    placeholder: String
) {
    BasicTextField(
        state = draftState,
        modifier = Modifier.fillMaxWidth(),
        textStyle = MaterialTheme.typography.bodyLarge.copy(
            color = MaterialTheme.colorScheme.onSurface
        ),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 1, maxHeightInLines = 5),
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Sentences,
            autoCorrectEnabled = true,
            keyboardType = KeyboardType.Text,
            imeAction = ImeAction.Default
        ),
        decorator = { innerTextField ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (draftState.text.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                innerTextField()
            }
        }
    )
}

@Composable
private fun ComposerActionButton(
    action: ComposerAction,
    enabled: Boolean,
    holding: Boolean,
    onSendClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sendInteraction = remember { MutableInteractionSource() }
    val sendPressed by sendInteraction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = when {
            holding -> 1.18f
            action == ComposerAction.SEND && sendPressed && enabled -> 0.88f
            else -> 1f
        },
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "composer-action-scale"
    )
    val micLabel = stringResource(R.string.voice_dictate)
    val sendLabel = stringResource(R.string.send)

    val containerColor = if (enabled) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.surfaceContainerHighest
    }
    val contentColor = if (enabled) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
    }

    // One stable container keeps AnimatedContent mounted across Mic <-> Send transitions so the
    // morph animation plays smoothly when typing begins and right after tapping Send.
    Box(
        modifier = modifier
            .size(48.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(containerColor)
            .then(
                if (action == ComposerAction.SEND) {
                    Modifier.clickable(
                        enabled = enabled,
                        interactionSource = sendInteraction,
                        indication = ripple(bounded = true),
                        role = Role.Button,
                        onClickLabel = sendLabel,
                        onClick = onSendClick
                    )
                } else {
                    Modifier.semantics {
                        contentDescription = micLabel
                        role = Role.Button
                    }
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        MorphingActionIcon(
            action = action,
            sendLabel = sendLabel,
            micLabel = micLabel,
            tint = contentColor
        )
    }
}

@Composable
private fun MorphingActionIcon(
    action: ComposerAction,
    sendLabel: String,
    micLabel: String,
    tint: androidx.compose.ui.graphics.Color
) {
    AnimatedContent(
        targetState = action,
        transitionSpec = {
            (scaleIn(
                initialScale = 0.55f,
                animationSpec = spring(dampingRatio = 0.68f, stiffness = 560f)
            ) + fadeIn(tween(110))) togetherWith (scaleOut(
                targetScale = 0.55f,
                animationSpec = tween(90)
            ) + fadeOut(tween(90)))
        },
        label = "composer-action-icon"
    ) { mode ->
        if (mode == ComposerAction.SEND) {
            Icon(
                Icons.AutoMirrored.Filled.Send,
                contentDescription = sendLabel,
                tint = tint,
                modifier = Modifier.size(21.dp)
            )
        } else {
            Icon(
                Icons.Filled.Mic,
                contentDescription = micLabel,
                tint = tint,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

@Composable
private fun HoldingStatusStrip(
    elapsedMs: Long,
    transcript: String,
    dragX: Float,
    cancelProgress: Float
) {
    val pulse = rememberInfiniteTransition(label = "rec-dot")
    val dotAlpha by pulse.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(550), RepeatMode.Reverse),
        label = "rec-dot-alpha"
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(9.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.error.copy(alpha = dotAlpha))
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = formatVoiceDuration(elapsedMs),
            style = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.width(12.dp))
        Row(
            modifier = Modifier
                .weight(1f)
                .offset { IntOffset((dragX * 0.28f).roundToInt(), 0) },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End
        ) {
            if (transcript.isNotBlank() && cancelProgress < 0.35f) {
                Text(
                    text = transcript,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            } else {
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                    contentDescription = null,
                    tint = if (cancelProgress > 0.6f) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = stringResource(
                        if (cancelProgress > 0.6f) R.string.voice_release_cancel else R.string.voice_slide_cancel
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (cancelProgress > 0.6f) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun LockHintPill(progress: Float) {
    val active = progress >= 0.7f
    Surface(
        shape = RoundedCornerShape(50),
        color = if (active) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        shadowElevation = 4.dp
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Icon(
                Icons.Filled.Lock,
                contentDescription = stringResource(R.string.voice_lock_hint),
                tint = if (active) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(18.dp)
            )
            Icon(
                Icons.Filled.KeyboardArrowUp,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(14.dp)
            )
        }
    }
}

@Composable
private fun LockedVoiceTray(
    voice: VoiceDictationState,
    languageBadge: String,
    canSend: Boolean,
    onLanguageClick: () -> Unit,
    onDelete: () -> Unit,
    onTogglePause: () -> Unit,
    onSend: () -> Unit
) {
    val recording = voice.mode == VoiceMode.LOCKED_RECORDING
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Timer + live waveform + language switcher pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = formatVoiceDuration(voice.elapsedMs),
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Medium
                    ),
                    color = MaterialTheme.colorScheme.onSurface
                )
                VoiceWaveform(
                    amplitudes = voice.amplitudes,
                    recording = recording,
                    modifier = Modifier
                        .weight(1f)
                        .height(28.dp)
                )
                Surface(
                    onClick = onLanguageClick,
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            Icons.Filled.Language,
                            contentDescription = stringResource(R.string.voice_lang_title),
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = languageBadge,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1
                        )
                    }
                }
            }

            // Live transcript preview so the user sees the exact prompt before sending
            Text(
                text = voice.transcript.ifBlank {
                    stringResource(if (recording) R.string.voice_listening else R.string.voice_paused)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (voice.transcript.isNotBlank()) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            // Bottom control row: Delete · Pause/Resume · Send
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                FilledTonalIconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(44.dp),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                    )
                ) {
                    Icon(
                        Icons.Outlined.Delete,
                        contentDescription = stringResource(R.string.voice_delete),
                        modifier = Modifier.size(20.dp)
                    )
                }

                Surface(
                    onClick = onTogglePause,
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            if (recording) Icons.Filled.Pause else Icons.Filled.Mic,
                            contentDescription = null,
                            tint = if (recording) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(if (recording) R.string.voice_pause else R.string.voice_resume),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium)
                        )
                    }
                }

                FilledIconButton(
                    onClick = onSend,
                    enabled = canSend,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Send,
                        contentDescription = stringResource(R.string.send),
                        modifier = Modifier.size(21.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun VoiceWaveform(
    amplitudes: List<Float>,
    recording: Boolean,
    modifier: Modifier = Modifier
) {
    val activeColor = MaterialTheme.colorScheme.primary
    val idleColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
    Canvas(modifier = modifier) {
        val barCount = MAX_WAVEFORM_BARS
        val slot = size.width / barCount
        val barWidth = (slot * 0.55f).coerceAtLeast(2.dp.toPx())
        val radius = CornerRadius(barWidth / 2f)
        val padded = List(barCount) { idx ->
            val offset = idx - (barCount - amplitudes.size)
            if (offset in amplitudes.indices) amplitudes[offset] else 0.12f
        }
        padded.forEachIndexed { i, amp ->
            val h = (size.height * amp).coerceAtLeast(3.dp.toPx())
            val x = i * slot + (slot - barWidth) / 2f
            val y = (size.height - h) / 2f
            val hasData = i >= barCount - amplitudes.size
            drawRoundRect(
                color = if (hasData && recording) activeColor else idleColor,
                topLeft = Offset(x, y),
                size = Size(barWidth, h),
                cornerRadius = radius
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceLanguageSheet(
    selectedTag: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val autoLabel = stringResource(R.string.voice_lang_auto)
    val options = remember(context, selectedTag, autoLabel) {
        buildVoiceLanguageOptions(
            deviceLanguages = discoverDeviceVoiceLanguages(context),
            selectedTag = selectedTag,
            autoLabel = autoLabel
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp)
        ) {
            Text(
                text = stringResource(R.string.voice_lang_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp)
            )
            Text(
                text = stringResource(R.string.voice_lang_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 12.dp)
            )
            LazyColumn(modifier = Modifier.fillMaxWidth()) {
                items(options, key = { it.tag }) { option ->
                    val selected = option.tag.equals(selectedTag, ignoreCase = true)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(option.tag) }
                            .padding(horizontal = 24.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = option.label,
                                style = MaterialTheme.typography.bodyLarge,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal
                            )
                            if (option.tag == VOICE_LANGUAGE_AUTO) {
                                Text(
                                    text = stringResource(R.string.voice_lang_auto_hint),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (selected) {
                            Icon(
                                Icons.Filled.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

private class SpeechBridge(
    private val isAvailableFn: () -> Boolean,
    private val startFn: (String) -> Unit,
    private val stopFn: () -> Unit,
    private val cancelFn: () -> Unit
) {
    fun isAvailable(): Boolean = isAvailableFn()
    fun startListening(languageTag: String) = startFn(languageTag)
    fun stopListening() = stopFn()
    fun cancel() = cancelFn()
}

private fun buildSpeechIntent(config: SpeechIntentConfig): Intent =
    Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(
            RecognizerIntent.EXTRA_LANGUAGE_MODEL,
            RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
        )
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        config.primaryLanguage?.let { putExtra(RecognizerIntent.EXTRA_LANGUAGE, it) }
        config.languagePreference?.let { putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, it) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            if (config.enableLanguageDetection) {
                putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true)
            }
            if (config.enableLanguageSwitch) {
                putExtra(
                    RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH,
                    RecognizerIntent.LANGUAGE_SWITCH_BALANCED
                )
            }
            if (config.allowedSwitchLanguages.isNotEmpty()) {
                val allowed = ArrayList(config.allowedSwitchLanguages)
                putStringArrayListExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES,
                    allowed
                )
                putStringArrayListExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES,
                    allowed
                )
            }
        }
    }

@Composable
private fun rememberSpeechBridge(
    selectedLanguageTag: String,
    onPartial: (String) -> Unit,
    onFinal: (String) -> Unit,
    onRms: (Float) -> Unit,
    onLanguageDetected: (String) -> Unit,
    onError: (VoiceError) -> Unit
): SpeechBridge {
    val context = LocalContext.current
    val latestLanguageTag by rememberUpdatedState(selectedLanguageTag)
    val latestPartial by rememberUpdatedState(onPartial)
    val latestFinal by rememberUpdatedState(onFinal)
    val latestRms by rememberUpdatedState(onRms)
    val latestLanguageDetected by rememberUpdatedState(onLanguageDetected)
    val latestError by rememberUpdatedState(onError)

    val holder = remember(context) { arrayOfNulls<SpeechRecognizer>(1) }
    val pendingFallbackConfig = remember(context) { arrayOfNulls<SpeechIntentConfig>(1) }

    fun ensureRecognizer(): SpeechRecognizer {
        holder[0]?.let { return it }
        return SpeechRecognizer.createSpeechRecognizer(context).also { sr ->
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) {
                    latestRms(rmsdB)
                }
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onError(error: Int) {
                    val languageSwitchUnsupported = error == SpeechRecognizer.ERROR_CLIENT ||
                        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && (
                            error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                                error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE
                            ))
                    val fallback = pendingFallbackConfig[0]
                    if (languageSwitchUnsupported && fallback != null) {
                        pendingFallbackConfig[0] = null
                        runCatching {
                            sr.cancel()
                            sr.startListening(buildSpeechIntent(fallback))
                        }.onFailure {
                            latestError(VoiceError.RECOGNIZER_ERROR)
                        }
                        return
                    }
                    pendingFallbackConfig[0] = null
                    val mapped = when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH,
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> VoiceError.NO_SPEECH
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> VoiceError.PERMISSION_DENIED
                        else -> VoiceError.RECOGNIZER_ERROR
                    }
                    latestError(mapped)
                }
                override fun onResults(results: Bundle?) {
                    pendingFallbackConfig[0] = null
                    val best = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        .orEmpty()
                    latestFinal(best)
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        .orEmpty()
                    if (partial.isNotBlank()) latestPartial(partial)
                }
                override fun onLanguageDetection(results: Bundle) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        val detected = results.getString(SpeechRecognizer.DETECTED_LANGUAGE)
                        if (!detected.isNullOrBlank()) {
                            latestLanguageDetected(detected)
                        }
                    }
                }
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            holder[0] = sr
        }
    }

    DisposableEffect(context) {
        onDispose {
            pendingFallbackConfig[0] = null
            runCatching {
                holder[0]?.cancel()
                holder[0]?.destroy()
            }
            holder[0] = null
        }
    }

    return remember(context) {
        SpeechBridge(
            isAvailableFn = { SpeechRecognizer.isRecognitionAvailable(context) },
            startFn = { languageTag ->
                runCatching {
                    val sr = ensureRecognizer()
                    sr.cancel()
                    val deviceLanguages = discoverDeviceVoiceLanguages(context)
                    val effectiveTag = languageTag.ifBlank { latestLanguageTag }
                    val config = resolveSpeechIntentConfig(
                        selectedTag = effectiveTag,
                        deviceLanguages = deviceLanguages,
                        sdkInt = Build.VERSION.SDK_INT
                    )
                    // If the device's recognizer rejects API 34 language-switch extras (for example
                    // when an offline pack is missing), fall back once without those extras.
                    pendingFallbackConfig[0] = if (config.enableLanguageSwitch) {
                        SpeechIntentConfig(primaryLanguage = config.primaryLanguage)
                    } else {
                        null
                    }
                    sr.startListening(buildSpeechIntent(config))
                }.onFailure {
                    pendingFallbackConfig[0] = null
                    latestError(VoiceError.UNAVAILABLE)
                }
            },
            stopFn = { runCatching { holder[0]?.stopListening() } },
            cancelFn = {
                pendingFallbackConfig[0] = null
                runCatching { holder[0]?.cancel() }
            }
        )
    }
}

@StringRes
private fun voiceErrorRes(error: VoiceError): Int = when (error) {
    VoiceError.PERMISSION_DENIED -> R.string.voice_err_permission
    VoiceError.UNAVAILABLE -> R.string.voice_err_unavailable
    VoiceError.NO_SPEECH -> R.string.voice_err_no_speech
    VoiceError.RECOGNIZER_ERROR -> R.string.voice_err_generic
}
