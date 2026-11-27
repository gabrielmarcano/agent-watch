package com.gabriel.agentwatch.mobile.ui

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.gabriel.agentwatch.approval.morePermissionOptions
import com.gabriel.agentwatch.approval.permissionButtons
import com.gabriel.agentwatch.mobile.R
import com.gabriel.agentwatch.mobile.ui.theme.bubbleNestedCardColor
import com.gabriel.agentwatch.mobile.ui.theme.warningAccent
import com.gabriel.agentwatch.model.PendingPrompt
import com.gabriel.agentwatch.model.PromptOption
import com.gabriel.agentwatch.ui.logic.tailPreview

private const val SCREEN_TAIL_LINES = 12
private const val SIDE_BY_SIDE_MAX_CHARS = 14
private val PromptActionShape = RoundedCornerShape(14.dp)

/**
 * The prompt waiting for an answer, as the chat shows it: an inline MD3 card inside the agent's
 * bubble, answered in place (android/ARCHITECTURE.md §4b — roles decide the buttons, never
 * positions; the primary Allow only maps to `allow_once`; `allow_always` asks for confirmation; an
 * `unknown` prompt shows its screen tail and offers only Cancel).
 */
@Composable
fun PromptPanel(
    prompt: PendingPrompt,
    locked: Boolean,
    onOption: (PromptOption) -> Unit,
    onCancel: () -> Unit
) {
    val isQuestion = prompt.kind == "question"
    val badgeAccent = if (isQuestion) MaterialTheme.colorScheme.primary else warningAccent()
    val badgeIcon = when (prompt.kind) {
        "permission" -> Icons.Rounded.Shield
        "question" -> Icons.AutoMirrored.Rounded.HelpOutline
        else -> Icons.Rounded.Terminal
    }
    val badgeLabel = stringResource(
        when (prompt.kind) {
            "permission" -> R.string.prompt_permission
            "question" -> R.string.prompt_question
            else -> R.string.prompt_unknown
        }
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        PromptHeaderBadge(icon = badgeIcon, label = badgeLabel, accent = badgeAccent)

        if (prompt.title.isNotBlank()) {
            Text(
                text = linkifiedText(prompt.title),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface
            )
        }

        prompt.detail?.takeIf { it.isNotBlank() }?.let { detail ->
            PromptCodeBox(detail)
        }

        when (prompt.kind) {
            "permission" -> PermissionActions(prompt, locked, onOption, onCancel)
            "question" -> QuestionActions(prompt, locked, onOption)
            else -> UnknownPromptActions(prompt, locked, onCancel)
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
    onOption: (PromptOption) -> Unit
) {
    // A question's options are its answers; Cancel is never offered for one.
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        prompt.options.forEach { option ->
            PromptOptionCard(
                option = option,
                locked = locked,
                onClick = { onOption(option) }
            )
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
