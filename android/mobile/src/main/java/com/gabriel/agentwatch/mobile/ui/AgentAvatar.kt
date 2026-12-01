package com.gabriel.agentwatch.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.gabriel.agentwatch.mobile.R
import com.gabriel.agentwatch.mobile.ui.theme.statusStyle
import com.gabriel.agentwatch.model.AgentState
import com.gabriel.agentwatch.ui.logic.agentBrand
import com.gabriel.agentwatch.ui.logic.shownStatus

/** Human-readable product name for an agent id (e.g. `agy` → `"Antigravity"`). */
internal fun agentDisplayName(kind: String): String = agentBrand(kind).name.ifBlank { kind }

/**
 * A chat's face: the agent type's mark (ARCHITECTURE.md §4b, `agentBrand`) in a circle, with the
 * agent's status as a dot. The dot never carries the status alone: the chat list repeats the status
 * word next to it.
 */
@Composable
fun AgentAvatar(
    agent: AgentState,
    size: Dp = 48.dp,
    ring: Color = MaterialTheme.colorScheme.background,
    modifier: Modifier = Modifier
) {
    val brand = remember(agent.agent) { agentBrand(agent.agent) }
    val style = statusStyle(agent.shownStatus())
    val name = brand.name.ifBlank { stringResource(R.string.agent_avatar) }
    val statusLabel = stringResource(style.label)
    val dot = size / 4

    Box(modifier.size(size)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(brand.icon),
                contentDescription = name,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(size * 0.62f)
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .size(dot)
                .background(style.accent, CircleShape)
                .border(2.dp, ring, CircleShape)
                .semantics { contentDescription = statusLabel }
        )
    }
}

/**
 * Stacked squircle avatar for a WhatsApp-Communities-style session family (parent + live
 * sub-sessions). Distinct from [AgentAvatar]'s circle so communities stand out at a glance.
 */
@Composable
fun CommunityAvatar(
    agent: AgentState,
    size: Dp = 50.dp,
    statusOverride: String? = null,
    ring: Color = MaterialTheme.colorScheme.background,
    modifier: Modifier = Modifier
) {
    val brand = remember(agent.agent) { agentBrand(agent.agent) }
    val style = statusStyle(statusOverride ?: agent.shownStatus())
    val name = brand.name.ifBlank { stringResource(R.string.agent_avatar) }
    val statusLabel = stringResource(style.label)
    val corner = (size.value * 0.28f).dp
    val shape = RoundedCornerShape(corner)
    val dot = size / 4

    Box(modifier.size(size)) {
        // Layered backing card suggesting stacked sub-sessions behind the main squircle.
        Box(
            modifier = Modifier
                .size(size * 0.86f)
                .align(Alignment.TopStart)
                .offset(x = (-2).dp, y = 2.dp)
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
        )
        Box(
            modifier = Modifier
                .size(size * 0.90f)
                .align(Alignment.CenterEnd)
                .clip(shape)
                .background(MaterialTheme.colorScheme.primaryContainer)
                .border(1.dp, ring, shape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(brand.icon),
                contentDescription = name,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(size * 0.52f)
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .size(dot)
                .background(style.accent, CircleShape)
                .border(2.dp, ring, CircleShape)
                .semantics { contentDescription = statusLabel }
        )
    }
}
