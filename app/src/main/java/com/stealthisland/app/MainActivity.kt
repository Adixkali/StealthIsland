package com.stealthisland.app

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import com.stealthisland.app.core.IslandEvent
import com.stealthisland.app.core.IslandEventBus
import com.stealthisland.app.core.IslandEventCoordinator
import com.stealthisland.app.core.IslandEventKind
import com.stealthisland.app.core.IslandServiceState
import com.stealthisland.app.core.NotificationPreferences
import com.stealthisland.app.core.NotificationAppOption
import com.stealthisland.app.ui.NotificationCustomizationPanel
import com.stealthisland.app.service.IslandOverlayService

class MainActivity : ComponentActivity() {
    private var overlayPermission by mutableStateOf(false)
    private var notificationAccess by mutableStateOf(false)
    private var postNotificationsPermission by mutableStateOf(true)
    private var topOffset by mutableIntStateOf(4)
    private var notificationBlacklistText by mutableStateOf("")
    private var notificationPreferences by mutableStateOf(NotificationPreferences())
    private var notificationApps by mutableStateOf<List<NotificationAppOption>>(emptyList())
    private var blockedNotificationPackages by mutableStateOf<Set<String>>(emptySet())
    private lateinit var notificationPermissionLauncher: ActivityResultLauncher<String>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.i(TAG, "onCreate; savedInstanceState=${savedInstanceState != null}")
        notificationPermissionLauncher =
            registerForActivityResult(ActivityResultContracts.RequestPermission()) {
                refreshState()
            }
        IslandEventBus.initialize(this)
        refreshState()
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFFBFCBDA),
                    onPrimary = Color(0xFF10151C),
                    background = Color(0xFF080A0D),
                    surface = Color(0xFF11151B),
                    onSurface = Color(0xFFE8ECF2),
                    secondary = Color(0xFF8593A4)
                )
            ) {
                CompositionLocalProvider(
                    LocalTextStyle provides LocalTextStyle.current.copy(
                        fontFamily = FontFamily.SansSerif
                    )
                ) {
                    StealthHome(
                        overlayPermission = overlayPermission,
                        notificationAccess = notificationAccess,
                        postNotificationsPermission = postNotificationsPermission,
                        serviceState = IslandEventBus.serviceState,
                        topOffset = topOffset,
                        notificationBlacklistText = notificationBlacklistText,
                        notificationPreferences = notificationPreferences,
                        notificationApps = notificationApps,
                        blockedNotificationPackages = blockedNotificationPackages,
                        onNotificationAppEnabledChange = ::setNotificationAppEnabled,
                        onNotificationPreferencesChange = ::saveNotificationPreferences,
                        onOverlayPermission = ::openOverlaySettings,
                        onNotificationAccess = ::openNotificationSettings,
                        onRequestNotificationPermission = ::requestNotificationPermission,
                        onBlacklistTextChange = { notificationBlacklistText = it },
                        onSaveNotificationBlacklist = ::saveNotificationBlacklist,
                        onActivate = ::startIsland,
                        onStop = ::stopIsland,
                        onPreview = ::showPreview,
                        onOffsetChange = ::changeOffset
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        Log.i(TAG, "onResume")
        refreshState()
    }

    override fun onPause() {
        Log.i(TAG, "onPause")
        super.onPause()
    }

    override fun onDestroy() {
        Log.i(TAG, "onDestroy; changingConfigurations=$isChangingConfigurations")
        super.onDestroy()
    }

    private fun refreshState() {
        try {
            overlayPermission = Settings.canDrawOverlays(this)
            notificationAccess =
                NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
            postNotificationsPermission = Build.VERSION.SDK_INT < 33 ||
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        } catch (error: RuntimeException) {
            Log.e(TAG, "Unable to refresh permission state", error)
        }
        topOffset = IslandEventBus.topOffsetDp
        blockedNotificationPackages = IslandEventBus.getNotificationBlacklist(this)
        notificationBlacklistText = blockedNotificationPackages.sorted().joinToString(", ")
        notificationPreferences = IslandEventBus.notificationPreferences
        loadLaunchableNotificationApps()
    }

    private fun openOverlaySettings() {
        val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
        try {
            startActivity(intent)
        } catch (error: RuntimeException) {
            Log.e(TAG, "Unable to open overlay permission settings", error)
        }
    }

    private fun openNotificationSettings() {
        try {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        } catch (error: RuntimeException) {
            Log.e(TAG, "Unable to open notification access settings", error)
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 && !postNotificationsPermission) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun saveNotificationBlacklist(value: String) {
        val packages = value.split(',', '\n')
            .map(String::trim)
            .filter(String::isNotEmpty)
            .toSet()
        IslandEventBus.setNotificationBlacklist(this, packages)
        notificationBlacklistText = packages.sorted().joinToString(", ")
    }

    private fun saveNotificationPreferences(updated: NotificationPreferences) {
        IslandEventBus.updateNotificationPreferences(this, updated)
        notificationPreferences = IslandEventBus.notificationPreferences
    }

    private fun setNotificationAppEnabled(packageName: String, enabled: Boolean) {
        val updated = blockedNotificationPackages.toMutableSet().apply {
            if (enabled) remove(packageName) else add(packageName)
        }.toSet()
        IslandEventBus.setNotificationBlacklist(this, updated)
        blockedNotificationPackages = updated
        notificationBlacklistText = updated.sorted().joinToString(", ")
    }

    /** Query only apps with launcher activities; no broad QUERY_ALL_PACKAGES permission is used. */
    @Suppress("DEPRECATION")
    private fun loadLaunchableNotificationApps() {
        try {
            val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            notificationApps = packageManager.queryIntentActivities(launcherIntent, 0)
                .asSequence()
                .mapNotNull { resolveInfo ->
                    val packageName = resolveInfo.activityInfo?.packageName ?: return@mapNotNull null
                    if (packageName == this.packageName) return@mapNotNull null
                    val label = resolveInfo.loadLabel(packageManager)?.toString()?.trim().orEmpty()
                    NotificationAppOption(
                        packageName = packageName,
                        label = label.ifBlank { packageName.substringAfterLast('.') }
                    )
                }
                .distinctBy { it.packageName }
                .sortedBy { it.label.lowercase() }
                .toList()
        } catch (error: RuntimeException) {
            Log.e(TAG, "Unable to enumerate launchable apps for notification settings", error)
            notificationApps = emptyList()
        }
    }

    private fun startIsland() {
        if (!Settings.canDrawOverlays(this)) {
            openOverlaySettings()
            return
        }
        if (IslandEventBus.serviceState == IslandServiceState.OVERLAY_ATTACHED ||
            IslandEventBus.serviceState == IslandServiceState.STARTING ||
            IslandEventBus.serviceState == IslandServiceState.RUNNING) {
            return
        }
        IslandEventBus.updateServiceState(IslandServiceState.STARTING)
        try {
            val intent = Intent(this, IslandOverlayService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
        } catch (error: RuntimeException) {
            Log.e(TAG, "Unable to start overlay service", error)
            IslandEventBus.updateServiceState(IslandServiceState.FAILED)
        }
    }

    private fun stopIsland() {
        try {
            IslandEventBus.clearEvent()
            if (IslandEventBus.serviceState == IslandServiceState.STOPPED) return
            startService(
                Intent(this, IslandOverlayService::class.java)
                    .setAction(IslandOverlayService.ACTION_STOP)
            )
        } catch (error: RuntimeException) {
            Log.e(TAG, "Unable to stop overlay service", error)
            IslandEventBus.updateServiceState(IslandServiceState.FAILED)
        }
    }

    private fun showPreview() {
        if (!Settings.canDrawOverlays(this)) {
            openOverlaySettings()
            return
        }
        if (!IslandEventBus.serviceActive) startIsland()
        IslandEventBus.postTemporary(
            IslandEvent(
                id = IslandEventBus.nextId(),
                key = "preview-${System.currentTimeMillis()}",
                kind = IslandEventKind.DEMO,
                source = "STEALTH ISLAND",
                title = "A smoother entrance.",
                body = "Tap to expand or collapse the island preview.",
                priority = IslandEventCoordinator.DEMO_PRIORITY,
                durationMs = 5_000L
            )
        )
    }

    private fun changeOffset(value: Int) {
        IslandEventBus.setTopOffset(this, value)
        topOffset = value
        if (IslandEventBus.serviceActive) {
            startService(
                Intent(this, IslandOverlayService::class.java)
                    .setAction(IslandOverlayService.ACTION_SET_POSITION)
                    .putExtra(IslandOverlayService.EXTRA_TOP_OFFSET, value)
            )
        }
    }

    companion object {
        private const val TAG = "StealthIsland"
    }
}

@Composable
private fun StealthHome(
    overlayPermission: Boolean,
    notificationAccess: Boolean,
    postNotificationsPermission: Boolean,
    serviceState: IslandServiceState,
    topOffset: Int,
    notificationBlacklistText: String,
    notificationPreferences: NotificationPreferences,
    notificationApps: List<NotificationAppOption>,
    blockedNotificationPackages: Set<String>,
    onNotificationAppEnabledChange: (String, Boolean) -> Unit,
    onNotificationPreferencesChange: (NotificationPreferences) -> Unit,
    onOverlayPermission: () -> Unit,
    onNotificationAccess: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onBlacklistTextChange: (String) -> Unit,
    onSaveNotificationBlacklist: (String) -> Unit,
    onActivate: () -> Unit,
    onStop: () -> Unit,
    onPreview: () -> Unit,
    onOffsetChange: (Int) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF080A0D))
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 30.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Text("STEALTH / ISLAND", color = Color(0xFFF0F3F7), fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
        Text("PERSONAL SYSTEM OVERLAY  ·  0.1.0 ALPHA", color = Color(0xFF758294), fontSize = 9.sp, letterSpacing = 1.4.sp)

        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF12171E)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            when (serviceState) {
                                IslandServiceState.STARTING -> "ISLAND STARTING"
                                IslandServiceState.RUNNING -> "ATTACHING ISLAND"
                                IslandServiceState.OVERLAY_ATTACHED -> "ISLAND ONLINE"
                                IslandServiceState.FAILED -> "ISLAND FAILED"
                                IslandServiceState.STOPPED -> "ISLAND DORMANT"
                            },
                            color = Color(0xFFE9EDF3),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.1.sp
                        )
                        Text(
                            when (serviceState) {
                                IslandServiceState.STARTING -> "Starting the foreground service"
                                IslandServiceState.RUNNING -> "Foreground service running; attaching overlay"
                                IslandServiceState.OVERLAY_ATTACHED -> "Overlay is attached and ready"
                                IslandServiceState.FAILED -> "Activation failed. Check device logs and retry."
                                IslandServiceState.STOPPED -> "Enable the overlay to begin"
                            },
                            color = Color(0xFF8793A2),
                            fontSize = 11.sp
                        )
                    }
                    Switch(
                        checked = serviceState == IslandServiceState.OVERLAY_ATTACHED,
                        onCheckedChange = { if (it) onActivate() else onStop() }
                    )
                }
                Button(
                    onClick = if (
                        serviceState == IslandServiceState.RUNNING ||
                        serviceState == IslandServiceState.OVERLAY_ATTACHED
                    ) onStop else onActivate,
                    enabled = serviceState != IslandServiceState.STARTING,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDCE4EE), contentColor = Color(0xFF111821))
                ) {
                    Text(
                        when (serviceState) {
                            IslandServiceState.STARTING -> "STARTING..."
                            IslandServiceState.RUNNING -> "ATTACHING..."
                            IslandServiceState.OVERLAY_ATTACHED -> "DISABLE ISLAND"
                            IslandServiceState.FAILED -> "RETRY ACTIVATION"
                            IslandServiceState.STOPPED -> "ACTIVATE ISLAND"
                        },
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                }
                OutlinedButton(onClick = onPreview, modifier = Modifier.fillMaxWidth()) {
                    Text("PLAY ANIMATION PREVIEW", letterSpacing = 0.7.sp)
                }
            }
        }

        Text("ACCESS & PERMISSIONS", color = Color(0xFFAAB5C3), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
        PermissionRow("Display over other apps", "Allows the island to appear above other applications.", overlayPermission, onOverlayPermission)
        PermissionRow(
            "Notification access",
            if (notificationAccess) "Notification and media access is enabled on this device."
            else "Optional. Enable to show notification previews and media sessions.",
            notificationAccess,
            onNotificationAccess
        )
        PermissionRow(
            "Post notifications",
            if (postNotificationsPermission) "Allows Android to show the ongoing service notification."
            else "Optional for activation; allow it to show the ongoing service notification.",
            postNotificationsPermission,
            onRequestNotificationPermission
        )
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF11151B)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "NOTIFICATION FILTER",
                    color = Color(0xFFE3E8EF),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
                Text(
                    "Application management: enter one or more app package names to disable their island previews. Separate names with commas; filtering stays on this device.",
                    color = Color(0xFF8793A2),
                    fontSize = 10.sp,
                    lineHeight = 15.sp
                )
                OutlinedTextField(
                    value = notificationBlacklistText,
                    onValueChange = onBlacklistTextChange,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = false,
                    minLines = 1,
                    maxLines = 3,
                    placeholder = { Text("com.example.app") }
                )
                OutlinedButton(
                    onClick = { onSaveNotificationBlacklist(notificationBlacklistText) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("SAVE FILTER")
                }
            }
        }

        NotificationCustomizationPanel(
            preferences = notificationPreferences,
            availableApps = notificationApps,
            blockedPackages = blockedNotificationPackages,
            onAppEnabledChange = onNotificationAppEnabledChange,
            onChange = onNotificationPreferencesChange
        )

        Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFF11151B)), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("POSITION CALIBRATION", color = Color(0xFFE3E8EF), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Text("Vertical offset: $topOffset dp", color = Color(0xFF9BA7B5), fontSize = 11.sp)
                Slider(value = topOffset.toFloat(), onValueChange = { onOffsetChange(it.toInt()) }, valueRange = 0f..24f, steps = 23)
                Text("Adjust after checking the camera alignment on your OPPO. Changes apply immediately while the island is active.", color = Color(0xFF748191), fontSize = 10.sp, lineHeight = 15.sp)
            }
        }

        Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFF10141A)), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("STEALTH GLASS", color = Color(0xFFE3E8EF), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                Text("Deep charcoal glass · restrained highlights · rectangular geometry · spring-driven motion", color = Color(0xFF8793A2), fontSize = 11.sp, lineHeight = 16.sp)
                Text("LOCAL-FIRST  ·  NO INTERNET PERMISSION", color = Color(0xFF6F8295), fontSize = 9.sp, letterSpacing = 1.sp)
            }
        }
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun PermissionRow(title: String, description: String, granted: Boolean, onClick: () -> Unit) {
    Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFF11151B)), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(15.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, color = Color(0xFFE3E8EF), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text(description, color = Color(0xFF7F8B9A), fontSize = 10.sp, lineHeight = 14.sp)
            }
            OutlinedButton(onClick = onClick) {
                Text(if (granted) "READY" else "GRANT", fontSize = 9.sp, letterSpacing = 0.4.sp)
            }
        }
    }
}
