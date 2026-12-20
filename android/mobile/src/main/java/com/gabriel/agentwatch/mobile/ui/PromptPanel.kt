package com.gabriel.agentwatch.mobile.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gabriel.agentwatch.approval.morePermissionOptions
import com.gabriel.agentwatch.approval.permissionButtons
import com.gabriel.agentwatch.mobile.R
import com.gabriel.agentwatch.mobile.ui.theme.bubbleNestedCardColor
import com.gabriel.agentwatch.mobile.ui.theme.warningAccent
import com.gabriel.agentwatch.model.AgentStep
import com.gabriel.agentwatch.model.PendingPrompt
import com.gabriel.agentwatch.model.PromptOption
import com.gabriel.agentwatch.ui.logic.tailPreview

private const val SCREEN_TAIL_LINES = 12
private const val SIDE_BY_SIDE_MAX_CHARS = 14
private val PromptActionShape = RoundedCornerShape(14.dp)

/**
 * The prompt waiting for an answer, as the chat shows it: an inline MD3 card inside the agent's
 * bubble, answered in place (android/ARCHITECTURE.md §4b, §5d, ADR-0004, ADR-0008 — roles decide
 * the buttons, never positions; the primary Allow only maps to `allow_once`; `allow_always` asks
 * for confirmation; `question` renders wizard step pills when present, wrapped detail text,
 * select-then-submit radio and checkbox cards, optional Back navigation, and Cancel; `auth`
 * supports remote method selection, opening an OAuth URL, and masked code paste; `unknown` shows
 * its screen tail and offers only Cancel).
 */
@Composable
fun PromptPanel(
    prompt: PendingPrompt,
    locked: Boolean,
    onOption: (PromptOption) -> Unit,
    onCancel: () -> Unit,
    machineName: String = "",
    onMultiSelect: (List<String>) -> Unit = {},
    onAuthText: (String) -> Unit = {},
    onNavigateBack: () -> Unit = {}
) {
    val badgeAccent = when (prompt.kind) {
        "question", "auth" -> MaterialTheme.colorScheme.primary
        else -> warningAccent()
    }
    val badgeIcon = when (prompt.kind) {
        "permission" -> Icons.Rounded.Shield
        "question" -> Icons.AutoMirrored.Rounded.HelpOutline
        "auth" -> Icons.Rounded.Key
        else -> Icons.Rounded.Terminal
    }
    val badgeLabel = stringResource(
        when (prompt.kind) {
            "permission" -> R.string.prompt_permission
            "question" -> R.string.prompt_question
            "auth" -> R.string.prompt_auth
            else -> R.string.prompt_unknown
        }
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PromptHeaderBadge(icon = badgeIcon, label = badgeLabel, accent = badgeAccent)
            prompt.step?.takeIf { it.isNotBlank() }?.let { step ->
                Text(
                    text = step,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(bubbleNestedCardColor())
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }

        if (prompt.steps.size >= 2) {
            PromptStepStrip(
                steps = prompt.steps,
                promptKey = prompt.fingerprint
            )
        }

        if (prompt.title.isNotBlank()) {
            Text(
                text = linkifiedText(prompt.title),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface
            )
        }

        prompt.detail?.takeIf { it.isNotBlank() }?.let { detail ->
            when (prompt.kind) {
                "auth" -> Text(
                    text = detail,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                "question" -> PromptDetailCard(detail)
                else -> PromptCodeBox(detail)
            }
        }

        when (prompt.kind) {
            "permission" -> PermissionActions(prompt, locked, onOption, onCancel)
            "question" -> QuestionActions(prompt, locked, onOption, onMultiSelect, onNavigateBack, onCancel)
            "auth" -> AuthActions(prompt, locked, machineName, onOption, onAuthText, onCancel)
            else -> UnknownPromptActions(prompt, locked, onCancel)
        }
    }
}

@Composable
private fun PromptStepStrip(steps: List<AgentStep>, promptKey: String) {
    val listState = rememberLazyListState()
    val activeIdx = steps.indexOfFirst { it.status == "in_progress" }
    LaunchedEffect(promptKey, activeIdx) {
        if (activeIdx >= 0) {
            listState.animateScrollToItem((activeIdx - 1).coerceAtLeast(0))
        }
    }

    LazyRow(
        state = listState,
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        itemsIndexed(steps, key = { idx, step -> "$idx-${step.title}" }) { _, step ->
            val isDone = step.status == "done"
            val isActive = step.status == "in_progress"
            val containerColor = when {
                isActive -> MaterialTheme.colorScheme.primaryContainer
                isDone -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
                else -> bubbleNestedCardColor()
            }
            val contentColor = when {
                isActive -> MaterialTheme.colorScheme.onPrimaryContainer
                isDone -> MaterialTheme.colorScheme.onSurface
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            val border = when {
                isActive -> BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary)
                isDone -> BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f))
                else -> BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
            }

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = containerColor,
                contentColor = contentColor,
                border = border
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    when {
                        isDone -> Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(13.dp)
                        )
                        isActive -> Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                        )
                    }
                    Text(
                        text = step.title,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

internal data class PromptSummaryRow(val key: String, val value: String)

internal fun parsePromptSummaryRows(detail: String): List<PromptSummaryRow>? {
    val lines = detail.lines().map { it.trim() }.filter { it.isNotEmpty() }
    if (lines.isEmpty()) return null
    val rows = mutableListOf<PromptSummaryRow>()
    for (line in lines) {
        val colon = line.indexOf(':')
        if (colon <= 0 || colon > 32) return null
        val key = line.substring(0, colon).trim()
        val value = line.substring(colon + 1).trim()
        if (key.isEmpty() || value.isEmpty()) return null
        rows.add(PromptSummaryRow(key, value))
    }
    return rows
}

@Composable
private fun PromptDetailCard(detail: String) {
    val shape = RoundedCornerShape(12.dp)
    val summaryRows = remember(detail) { parsePromptSummaryRows(detail) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bubbleNestedCardColor())
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f), shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (summaryRows != null) {
            summaryRows.forEach { row ->
                val isEmpty = row.value.equals("Not answered", ignoreCase = true)
                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        text = row.key,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = row.value,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontWeight = if (isEmpty) FontWeight.Normal else FontWeight.Medium
                        ),
                        color = if (isEmpty) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        }
                    )
                }
            }
        } else {
            Text(
                text = linkifiedText(detail),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun PromptHeaderBadge(icon: ImageVector, label: String, accent: Color) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(accent.copy(alpha = 0.14f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(14.dp)
        )
        Text(
            text = label,
            color = accent,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)
        )
    }
}

@Composable
private fun PromptCodeBox(text: String) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bubbleNestedCardColor())
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f), shape)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(
            text = text,
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun PermissionActions(
    prompt: PendingPrompt,
    locked: Boolean,
    onOption: (PromptOption) -> Unit,
    onCancel: () -> Unit
) {
    val buttons = permissionButtons(prompt)
    val deny = buttons.deny
    val allow = buttons.allow
    val denyLabel = deny?.label?.takeIf { it.isNotBlank() }
        ?: stringResource(if (deny != null) R.string.deny else R.string.cancel_prompt)
    val allowLabel = allow?.label?.takeIf { it.isNotBlank() } ?: stringResource(R.string.allow)
    val sideBySide = allow != null &&
        denyLabel.length <= SIDE_BY_SIDE_MAX_CHARS &&
        allowLabel.length <= SIDE_BY_SIDE_MAX_CHARS

    val denyInteraction = remember { MutableInteractionSource() }
    val onDenyClick: () -> Unit = { if (deny != null) onOption(deny) else onCancel() }

    if (sideBySide) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // The positive action sits on the right, and only "allow_once" ever fills it.
            OutlinedButton(
                onClick = onDenyClick,
                enabled = !locked,
                shape = PromptActionShape,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 11.dp),
                interactionSource = denyInteraction,
                modifier = Modifier.weight(1f).pressScale(denyInteraction, 0.95f)
            ) {
                Text(denyLabel, textAlign = TextAlign.Center, maxLines = 2)
            }
            val allowInteraction = remember { MutableInteractionSource() }
            Button(
                onClick = { onOption(allow) },
                enabled = !locked,
                shape = PromptActionShape,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 11.dp),
                interactionSource = allowInteraction,
                modifier = Modifier.weight(1f).pressScale(allowInteraction, 0.95f)
            ) {
                Text(allowLabel, textAlign = TextAlign.Center, maxLines = 2)
            }
        }
    } else {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            allow?.let {
                val allowInteraction = remember { MutableInteractionSource() }
                Button(
                    onClick = { onOption(it) },
                    enabled = !locked,
                    shape = PromptActionShape,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    interactionSource = allowInteraction,
                    modifier = Modifier.fillMaxWidth().pressScale(allowInteraction, 0.97f)
                ) {
                    Text(allowLabel, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Start)
                }
            }
            OutlinedButton(
                onClick = onDenyClick,
                enabled = !locked,
                shape = PromptActionShape,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                interactionSource = denyInteraction,
                modifier = Modifier.fillMaxWidth().pressScale(denyInteraction, 0.97f)
            ) {
                Text(denyLabel, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Start)
            }
        }
    }

    val more = morePermissionOptions(prompt)
    if (more.isNotEmpty()) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = stringResource(R.string.more_options),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(top = 2.dp, start = 2.dp)
            )
            more.forEach { option ->
                PromptOptionCard(
                    option = option,
                    locked = locked,
                    onClick = { onOption(option) }
                )
            }
        }
    }
}

@Composable
private fun QuestionActions(
    prompt: PendingPrompt,
    locked: Boolean,
    onOption: (PromptOption) -> Unit,
    onMultiSelect: (List<String>) -> Unit,
    onNavigateBack: () -> Unit,
    onCancel: () -> Unit
) {
    if (prompt.multi_select) {
        var selected by remember(prompt.fingerprint) {
            mutableStateOf(prompt.options.filter { it.selected }.map { it.id }.toSet())
        }
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            prompt.options.forEach { option ->
                val checked = option.id in selected
                PromptCheckboxCard(
                    option = option,
                    checked = checked,
                    locked = locked,
                    onToggle = {
                        selected = if (checked) selected - option.id else selected + option.id
                    }
                )
            }
            QuestionActionBar(
                canGoBack = prompt.can_go_back,
                submitLabel = stringResource(R.string.prompt_submit),
                submitEnabled = !locked && selected.isNotEmpty(),
                locked = locked,
                onBack = onNavigateBack,
                onSubmit = {
                    val ordered = prompt.options.filter { it.id in selected }.map { it.id }
                    if (ordered.isNotEmpty()) onMultiSelect(ordered)
                }
            )
            SubtleCancelButton(locked = locked, onCancel = onCancel)
        }
        return
    }

    val selectableOptions = remember(prompt.options) {
        prompt.options.filter { it.role != "deny" }
    }
    val denyOption = remember(prompt.options) {
        prompt.options.firstOrNull { it.role == "deny" }
    }
    val effectiveCancel: () -> Unit = if (denyOption != null) {
        { onOption(denyOption) }
    } else {
        onCancel
    }

    // Final review / confirmation step (e.g. Claude's "Submit answers" + "Cancel"):
    // avoid a redundant single-item radio list and duplicate Cancel button.
    if (selectableOptions.size == 1 && denyOption != null) {
        val confirmOpt = selectableOptions.first()
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            QuestionActionBar(
                canGoBack = prompt.can_go_back,
                submitLabel = confirmOpt.label.ifBlank { stringResource(R.string.prompt_submit) },
                submitEnabled = !locked,
                locked = locked,
                onBack = onNavigateBack,
                onSubmit = { onOption(confirmOpt) }
            )
            SubtleCancelButton(
                label = denyOption.label.ifBlank { stringResource(R.string.cancel_prompt) },
                locked = locked,
                onCancel = effectiveCancel
            )
        }
        return
    }

    // Single-choice multiple-choice question: select locally first, then confirm with Submit.
    var selectedId by remember(prompt.fingerprint) {
        mutableStateOf(selectableOptions.firstOrNull { it.selected }?.id)
    }
    val selectedOption = selectableOptions.firstOrNull { it.id == selectedId }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        selectableOptions.forEach { option ->
            PromptRadioCard(
                option = option,
                selected = option.id == selectedId,
                locked = locked,
                onSelect = { selectedId = option.id }
            )
        }
        QuestionActionBar(
            canGoBack = prompt.can_go_back,
            submitLabel = stringResource(R.string.prompt_submit),
            submitEnabled = !locked && selectedOption != null,
            locked = locked,
            onBack = onNavigateBack,
            onSubmit = { selectedOption?.let(onOption) }
        )
        SubtleCancelButton(
            label = denyOption?.label?.takeIf { it.isNotBlank() } ?: stringResource(R.string.cancel_prompt),
            locked = locked,
            onCancel = effectiveCancel
        )
    }
}

@Composable
private fun QuestionActionBar(
    canGoBack: Boolean,
    submitLabel: String,
    submitEnabled: Boolean,
    locked: Boolean,
    onBack: () -> Unit,
    onSubmit: () -> Unit
) {
    val submitInteraction = remember { MutableInteractionSource() }
    if (canGoBack) {
        val backInteraction = remember { MutableInteractionSource() }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onBack,
                enabled = !locked,
                shape = PromptActionShape,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                interactionSource = backInteraction,
                modifier = Modifier.weight(0.42f).pressScale(backInteraction, 0.96f)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.back),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Button(
                onClick = onSubmit,
                enabled = submitEnabled,
                shape = PromptActionShape,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                interactionSource = submitInteraction,
                modifier = Modifier.weight(0.58f).pressScale(submitInteraction, 0.97f)
            ) {
                Text(
                    text = submitLabel,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    } else {
        Button(
            onClick = onSubmit,
            enabled = submitEnabled,
            shape = PromptActionShape,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            interactionSource = submitInteraction,
            modifier = Modifier.fillMaxWidth().pressScale(submitInteraction, 0.97f)
        ) {
            Text(submitLabel)
        }
    }
}

@Composable
private fun AuthActions(
    prompt: PendingPrompt,
    locked: Boolean,
    machineName: String,
    onOption: (PromptOption) -> Unit,
    onAuthText: (String) -> Unit,
    onCancel: () -> Unit
) {
    val context = LocalContext.current
    val authUrl = prompt.auth_url?.takeIf { it.isNotBlank() }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (prompt.options.isNotEmpty()) {
            prompt.options.forEach { option ->
                PromptOptionCard(
                    option = option,
                    locked = locked,
                    onClick = { onOption(option) }
                )
            }
        }

        if (authUrl != null) {
            val openInteraction = remember { MutableInteractionSource() }
            FilledTonalButton(
                onClick = {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(authUrl)))
                    }
                },
                enabled = !locked,
                shape = PromptActionShape,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                interactionSource = openInteraction,
                modifier = Modifier.fillMaxWidth().pressScale(openInteraction, 0.97f)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.auth_open_link))
            }
        }

        if (prompt.accepts_text) {
            var code by remember(prompt.fingerprint) { mutableStateOf("") }
            var revealed by remember(prompt.fingerprint) { mutableStateOf(false) }

            val submitCode: () -> Unit = {
                val trimmed = code.trim()
                if (!locked && trimmed.isNotEmpty()) {
                    code = ""
                    onAuthText(trimmed)
                }
            }

            OutlinedTextField(
                value = code,
                onValueChange = { code = it },
                enabled = !locked,
                singleLine = true,
                placeholder = { Text(stringResource(R.string.auth_code_hint)) },
                visualTransformation = if (revealed) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { revealed = !revealed }) {
                        Icon(
                            imageVector = if (revealed) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = stringResource(
                                if (revealed) R.string.auth_hide_code else R.string.auth_show_code
                            )
                        )
                    }
                },
                keyboardOptions = KeyboardOptions(
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(onDone = { submitCode() }),
                shape = PromptActionShape,
                modifier = Modifier.fillMaxWidth()
            )

            val submitInteraction = remember { MutableInteractionSource() }
            Button(
                onClick = submitCode,
                enabled = !locked && code.isNotBlank(),
                shape = PromptActionShape,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                interactionSource = submitInteraction,
                modifier = Modifier.fillMaxWidth().pressScale(submitInteraction, 0.97f)
            ) {
                Text(stringResource(R.string.auth_submit_code))
            }
        }

        if (prompt.options.isEmpty() && authUrl == null && !prompt.accepts_text) {
            Text(
                text = if (machineName.isNotBlank()) {
                    stringResource(R.string.auth_finish_on_machine, machineName)
                } else {
                    stringResource(R.string.auth_finish_on_device)
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
        }

        val cancelInteraction = remember { MutableInteractionSource() }
        OutlinedButton(
            onClick = onCancel,
            enabled = !locked,
            shape = PromptActionShape,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 11.dp),
            interactionSource = cancelInteraction,
            modifier = Modifier.fillMaxWidth().pressScale(cancelInteraction, 0.97f)
        ) {
            Text(stringResource(R.string.cancel_prompt))
        }
    }
}

@Composable
private fun SubtleCancelButton(
    locked: Boolean,
    onCancel: () -> Unit,
    label: String = stringResource(R.string.cancel_prompt)
) {
    TextButton(
        onClick = onCancel,
        enabled = !locked,
        shape = PromptActionShape,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = label,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun PromptRadioCard(
    option: PromptOption,
    selected: Boolean,
    locked: Boolean,
    onSelect: () -> Unit
) {
    val interaction = remember(option.id) { MutableInteractionSource() }
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.78f)
    } else {
        bubbleNestedCardColor()
    }
    val contentColor = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val border = BorderStroke(
        width = if (selected) 1.5.dp else 1.dp,
        color = if (selected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.75f)
        } else {
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
        }
    )

    Surface(
        onClick = onSelect,
        enabled = !locked,
        shape = PromptActionShape,
        color = containerColor,
        contentColor = contentColor,
        border = border,
        interactionSource = interaction,
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(interaction, 0.97f)
            .alpha(if (locked) 0.55f else 1f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .border(
                        width = if (selected) 2.dp else 1.5.dp,
                        color = if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                        },
                        shape = CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (selected) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = option.label,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = contentColor
                )
                option.description?.takeIf { it.isNotBlank() }?.let { desc ->
                    Text(
                        text = desc,
                        style = MaterialTheme.typography.bodySmall,
                        color = contentColor.copy(alpha = 0.76f)
                    )
                }
            }
        }
    }
}

@Composable
private fun PromptCheckboxCard(
    option: PromptOption,
    checked: Boolean,
    locked: Boolean,
    onToggle: () -> Unit
) {
    val interaction = remember(option.id) { MutableInteractionSource() }
    val containerColor = if (checked) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.78f)
    } else {
        bubbleNestedCardColor()
    }
    val contentColor = if (checked) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val border = BorderStroke(
        width = if (checked) 1.5.dp else 1.dp,
        color = if (checked) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.75f)
        } else {
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
        }
    )

    Surface(
        onClick = onToggle,
        enabled = !locked,
        shape = PromptActionShape,
        color = containerColor,
        contentColor = contentColor,
        border = border,
        interactionSource = interaction,
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(interaction, 0.97f)
            .alpha(if (locked) 0.55f else 1f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (checked) MaterialTheme.colorScheme.primary else Color.Transparent)
                    .border(
                        width = 1.5.dp,
                        color = if (checked) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                        },
                        shape = RoundedCornerShape(6.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (checked) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = option.label,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = contentColor
                )
                option.description?.takeIf { it.isNotBlank() }?.let { desc ->
                    Text(
                        text = desc,
                        style = MaterialTheme.typography.bodySmall,
                        color = contentColor.copy(alpha = 0.76f)
                    )
                }
            }
        }
    }
}

@Composable
private fun PromptOptionCard(
    option: PromptOption,
    locked: Boolean,
    onClick: () -> Unit
) {
    val isDeny = option.role == "deny"
    val interaction = remember(option.id) { MutableInteractionSource() }
    val containerColor = if (isDeny) {
        bubbleNestedCardColor()
    } else {
        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f)
    }
    val contentColor = if (isDeny) {
        MaterialTheme.colorScheme.onSurfaceVariant
    } else {
        MaterialTheme.colorScheme.onSecondaryContainer
    }
    val border = if (isDeny) {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
    } else {
        null
    }

    Surface(
        onClick = onClick,
        enabled = !locked,
        shape = PromptActionShape,
        color = containerColor,
        contentColor = contentColor,
        border = border,
        interactionSource = interaction,
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(interaction, 0.97f)
            .alpha(if (locked) 0.55f else 1f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (isDeny) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = null,
                    tint = contentColor.copy(alpha = 0.75f),
                    modifier = Modifier.size(18.dp)
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(18.dp)
                        .border(1.5.dp, contentColor.copy(alpha = 0.45f), CircleShape)
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = option.label,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = contentColor
                )
                option.description?.takeIf { it.isNotBlank() }?.let { desc ->
                    Text(
                        text = desc,
                        style = MaterialTheme.typography.bodySmall,
                        color = contentColor.copy(alpha = 0.76f)
                    )
                }
            }
            if (!isDeny) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = contentColor.copy(alpha = 0.55f),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun UnknownPromptActions(prompt: PendingPrompt, locked: Boolean, onCancel: () -> Unit) {
    prompt.raw_tail?.takeIf { it.isNotBlank() }?.let {
        PromptCodeBox(tailPreview(it, SCREEN_TAIL_LINES).text)
    }
    Text(
        text = stringResource(R.string.answer_on_device),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall
    )
    val cancelInteraction = remember { MutableInteractionSource() }
    OutlinedButton(
        onClick = onCancel,
        enabled = !locked,
        shape = PromptActionShape,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 11.dp),
        interactionSource = cancelInteraction,
        modifier = Modifier.fillMaxWidth().pressScale(cancelInteraction, 0.97f)
    ) {
        Text(stringResource(R.string.cancel_prompt))
    }
}
