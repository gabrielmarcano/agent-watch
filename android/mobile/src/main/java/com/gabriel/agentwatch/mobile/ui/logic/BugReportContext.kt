package com.gabriel.agentwatch.mobile.ui.logic

import com.gabriel.agentwatch.model.AgentState
import com.gabriel.agentwatch.model.HistoryItem
import com.google.gson.Gson

/**
 * Full diagnostic snapshot attached to an internal bug report (`POST /v1/bug-reports`).
 * Never includes authentication tokens (AGENTS.md §3).
 */
data class BugReportContextSnapshot(
    val app_version: String,
    val app_version_code: Int,
    val android_sdk: Int,
    val device_model: String,
    val screen: String,
    val stale: Boolean,
    val host_online: Boolean,
    val herdr_online: Boolean,
    val last_error: String?,
    val active_agent: AgentState?,
    val recent_history: List<HistoryItem>,
    val pending_messages: List<String>
)

private val reportGson = Gson()

fun buildBugReportContextJson(
    appVersion: String,
    appVersionCode: Int,
    androidSdk: Int,
    deviceModel: String,
    screen: String,
    stale: Boolean,
    hostOnline: Boolean,
    herdrOnline: Boolean,
    lastError: String?,
    activeAgent: AgentState?,
    recentHistory: List<HistoryItem> = emptyList(),
    pendingMessages: List<String> = emptyList()
): String {
    val snapshot = BugReportContextSnapshot(
        app_version = appVersion,
        app_version_code = appVersionCode,
        android_sdk = androidSdk,
        device_model = deviceModel,
        screen = screen,
        stale = stale,
        host_online = hostOnline,
        herdr_online = herdrOnline,
        last_error = lastError,
        active_agent = activeAgent,
        recent_history = recentHistory.take(5),
        pending_messages = pendingMessages.take(10)
    )
    return reportGson.toJson(snapshot)
}
