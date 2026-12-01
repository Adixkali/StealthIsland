package com.stealthisland.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stealthisland.app.core.NotificationAnimationStyle
import com.stealthisland.app.core.NotificationAppOption
import com.stealthisland.app.core.NotificationDisplayStyle
import com.stealthisland.app.core.NotificationPreferences
import com.stealthisland.app.core.NotificationPrivacyMode
import com.stealthisland.app.core.NotificationQueueBehavior

private val ApocalypseSurface = Color(0xFF171417)
private val ApocalypseSurfaceRaised = Color(0xFF21191F)
private val ApocalypseBorder = Color(0xFF49323C)
private val ApocalypseAccent = Color(0xFF7A1E3A)
private val ApocalypsePink = Color(0xFFD78A9B)
private val ApocalypseText = Color(0xFFF5F0F2)
private val ApocalypseMuted = Color(0xFFB9A7AD)

@Composable
fun NotificationCustomizationPanel(
    preferences: NotificationPreferences,
    availableApps: List<NotificationAppOption>,
    blockedPackages: Set<String>,
    onAppEnabledChange: (String, Boolean) -> Unit,
    onChange: (NotificationPreferences) -> Unit
) {
    var appSearch by remember { mutableStateOf("") }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(ApocalypseSurface, RoundedCornerShape(22.dp))
            .border(1.dp, ApocalypseBorder, RoundedCornerShape(22.dp))
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("NOTIFICATION EXPERIENCE", color = ApocalypsePink, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.6.sp)
            Text("Make it yours", color = ApocalypseText, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Text("Private, local presentation controls. These settings never change the music player.", color = ApocalypseMuted, fontSize = 10.sp, lineHeight = 15.sp)
        }

        ChoiceSection(
            title = "DISPLAY STYLE",
            subtitle = "Choose how much detail appears when a notification arrives.",
            values = listOf(
                "Compact" to NotificationDisplayStyle.COMPACT,
                "Expanded" to NotificationDisplayStyle.EXPANDED,
                "Minimal" to NotificationDisplayStyle.MINIMAL
            ),
            selected = preferences.displayStyle,
            onSelected = { onChange(preferences.copy(displayStyle = it)) }
        )

        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text("DISPLAY DURATION", color = ApocalypseText, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.9.sp)
            Text("${preferences.durationSeconds} seconds per queued notification", color = ApocalypseMuted, fontSize = 10.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf(2, 3, 5, 7, 10).forEach { seconds ->
                    val selected = preferences.durationSeconds == seconds
                    Text(
                        text = "${seconds}s",
                        modifier = Modifier
                            .weight(1f)
                            .height(32.dp)
                            .background(
                                if (selected) ApocalypseAccent.copy(alpha = 0.30f) else ApocalypseSurfaceRaised,
                                RoundedCornerShape(10.dp)
                            )
                            .border(
                                1.dp,
                                if (selected) ApocalypsePink.copy(alpha = 0.65f) else ApocalypseBorder,
                                RoundedCornerShape(10.dp)
                            )
                            .clickable { onChange(preferences.copy(durationSeconds = seconds)) }
                            .padding(vertical = 8.dp),
                        color = if (selected) ApocalypsePink else ApocalypseMuted,
                        fontSize = 9.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
            }
            Text("Or drag for a custom duration from 2 to 10 seconds.", color = ApocalypseMuted, fontSize = 9.sp)
            Slider(
                value = preferences.durationSeconds.toFloat(),
                onValueChange = { onChange(preferences.copy(durationSeconds = it.toInt().coerceIn(2, 10))) },
                valueRange = 2f..10f,
                steps = 7,
                colors = androidx.compose.material3.SliderDefaults.colors(
                    thumbColor = ApocalypsePink,
                    activeTrackColor = ApocalypseAccent,
                    inactiveTrackColor = Color(0xFF45343B)
                )
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("2 SEC", color = ApocalypseMuted, fontSize = 8.sp)
                Text("10 SEC", color = ApocalypseMuted, fontSize = 8.sp)
            }
        }

        ChoiceSection(
            title = "QUEUE BEHAVIOUR",
            subtitle = "How simultaneous arrivals are ordered.",
            values = listOf(
                "Arrival" to NotificationQueueBehavior.ARRIVAL_ORDER,
                "Priority" to NotificationQueueBehavior.PRIORITY_FIRST,
                "App groups" to NotificationQueueBehavior.GROUP_BY_APP,
                "Smart" to NotificationQueueBehavior.SMART_GROUPING
            ),
            selected = preferences.queueBehavior,
            onSelected = { onChange(preferences.copy(queueBehavior = it)) }
        )

        ChoiceSection(
            title = "PRIVACY",
            subtitle = "Control which notification details may appear on the island.",
            values = listOf(
                "Full preview" to NotificationPrivacyMode.FULL_PREVIEW,
                "Hide content" to NotificationPrivacyMode.HIDE_CONTENT,
                "App only" to NotificationPrivacyMode.APP_ONLY,
                "Hide sender" to NotificationPrivacyMode.HIDE_SENDER
            ),
            selected = preferences.privacyMode,
            onSelected = { onChange(preferences.copy(privacyMode = it)) }
        )

        ChoiceSection(
            title = "ANIMATION STYLE",
            subtitle = "Choose how notification content enters and leaves. The camera morph remains Stealth Island's signature.",
            values = listOf(
                "Slide" to NotificationAnimationStyle.SMOOTH_SLIDE,
                "Liquid" to NotificationAnimationStyle.LIQUID_MORPH,
                "Fade" to NotificationAnimationStyle.FADE,
                "Spring" to NotificationAnimationStyle.SPRING,
                "Minimal" to NotificationAnimationStyle.MINIMAL
            ),
            selected = preferences.animationStyle,
            onSelected = { onChange(preferences.copy(animationStyle = it)) }
        )

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("APPLICATION MANAGEMENT", color = ApocalypseText, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.9.sp)
            Text("Choose which installed apps may present notifications on the island. This does not disable Android notifications.", color = ApocalypseMuted, fontSize = 10.sp, lineHeight = 14.sp)
            androidx.compose.material3.OutlinedTextField(
                value = appSearch,
                onValueChange = { appSearch = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Search apps", fontSize = 10.sp) },
                colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = ApocalypsePink,
                    unfocusedBorderColor = ApocalypseBorder,
                    focusedTextColor = ApocalypseText,
                    unfocusedTextColor = ApocalypseText
                )
            )
            if (availableApps.isEmpty()) {
                Text("No launchable apps found. You can still manage package names in the advanced filter above.", color = ApocalypseMuted, fontSize = 10.sp)
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 264.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    availableApps
                        .filter { app ->
                            appSearch.isBlank() || app.label.contains(appSearch, ignoreCase = true) ||
                                app.packageName.contains(appSearch, ignoreCase = true)
                        }
                        .forEach { app ->
                            val enabled = app.packageName !in blockedPackages
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 2.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                    Text(app.label, color = ApocalypseText, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                                    Text(app.packageName, color = ApocalypseMuted, fontSize = 8.sp, maxLines = 1)
                                }
                                Switch(
                                    checked = enabled,
                                    onCheckedChange = { onAppEnabledChange(app.packageName, it) },
                                    colors = androidx.compose.material3.SwitchDefaults.colors(
                                        checkedThumbColor = ApocalypseText,
                                        checkedTrackColor = ApocalypseAccent,
                                        uncheckedThumbColor = ApocalypseMuted,
                                        uncheckedTrackColor = Color(0xFF393137)
                                    )
                                )
                            }
                        }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("PRIORITY MANAGEMENT", color = ApocalypseText, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.9.sp)
            Text("Disable a category without blocking the whole application.", color = ApocalypseMuted, fontSize = 10.sp)
            PreferenceToggle("Calls", "Incoming and ongoing calls", preferences.callsEnabled) { onChange(preferences.copy(callsEnabled = it)) }
            PreferenceToggle("Alarms", "Alarm and timer notifications", preferences.alarmsEnabled) { onChange(preferences.copy(alarmsEnabled = it)) }
            PreferenceToggle("Messages", "Messaging conversations", preferences.messagesEnabled) { onChange(preferences.copy(messagesEnabled = it)) }
            PreferenceToggle("App notifications", "Social, work and other apps", preferences.appNotificationsEnabled) { onChange(preferences.copy(appNotificationsEnabled = it)) }
            PreferenceToggle("System alerts", "Critical Android alerts", preferences.systemAlertsEnabled) { onChange(preferences.copy(systemAlertsEnabled = it)) }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(ApocalypseSurfaceRaised, RoundedCornerShape(16.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text("LIVE PREVIEW", color = ApocalypsePink, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("◉", color = ApocalypsePink, fontSize = 18.sp)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("WhatsApp  ·  NOW", color = ApocalypseMuted, fontSize = 8.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        when (preferences.privacyMode) {
                            NotificationPrivacyMode.APP_ONLY -> "New activity"
                            NotificationPrivacyMode.HIDE_SENDER -> "Are you free for a quick call?"
                            NotificationPrivacyMode.HIDE_CONTENT -> "Message preview hidden"
                            NotificationPrivacyMode.FULL_PREVIEW -> "Aditya  ·  Are you free for a quick call?"
                        },
                        color = ApocalypseText,
                        fontSize = 10.sp,
                        maxLines = 2
                    )
                }
                Text("${preferences.durationSeconds}s", color = ApocalypsePink, fontSize = 8.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun <T> ChoiceSection(
    title: String,
    subtitle: String,
    values: List<Pair<String, T>>,
    selected: T,
    onSelected: (T) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text(title, color = ApocalypseText, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.9.sp)
        Text(subtitle, color = ApocalypseMuted, fontSize = 10.sp, lineHeight = 14.sp)
        // Two rows of compact equal-height options avoid the cramped, overlapping settings chips
        // that would result from squeezing every selection into a single horizontal strip.
        values.chunked(3).forEach { rowValues ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                rowValues.forEach { (label, value) ->
                    val isSelected = value == selected
                    Text(
                        text = label,
                        modifier = Modifier
                            .weight(1f)
                            .height(34.dp)
                            .background(if (isSelected) ApocalypseAccent.copy(alpha = 0.30f) else ApocalypseSurfaceRaised, RoundedCornerShape(12.dp))
                            .border(1.dp, if (isSelected) ApocalypsePink.copy(alpha = 0.65f) else ApocalypseBorder, RoundedCornerShape(12.dp))
                            .clickable { onSelected(value) }
                            .padding(horizontal = 5.dp, vertical = 9.dp),
                        color = if (isSelected) ApocalypsePink else ApocalypseMuted,
                        fontSize = 9.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1
                    )
                }
                repeat(3 - rowValues.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun PreferenceToggle(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = ApocalypseText, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = ApocalypseMuted, fontSize = 9.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = androidx.compose.material3.SwitchDefaults.colors(
                checkedThumbColor = ApocalypseText,
                checkedTrackColor = ApocalypseAccent,
                uncheckedThumbColor = ApocalypseMuted,
                uncheckedTrackColor = Color(0xFF393137)
            )
        )
    }
}
