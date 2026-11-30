package com.connectpay.app.feature.settings.presentation

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.connectpay.app.BuildConfig
import com.connectpay.app.core.preferences.ThemeMode
import com.connectpay.app.feature.notifications.data.BatteryOptimizationHelper
import com.connectpay.app.feature.notifications.data.OneSignalManager
import com.connectpay.app.feature.notifications.data.OneSignalStatus
import com.connectpay.app.ui.components.ConnectPayTopBar

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    oneSignalManager: OneSignalManager? = null,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val oneSignalStatus by (oneSignalManager?.status ?: kotlinx.coroutines.flow.MutableStateFlow(OneSignalStatus()))
        .collectAsStateWithLifecycle()
    val context = LocalContext.current
    var systemNotifGranted by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var batteryOptimizationIgnored by remember {
        mutableStateOf(BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context))
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                systemNotifGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
                batteryOptimizationIgnored = BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        modifier = modifier,
        topBar = { ConnectPayTopBar(title = "Settings", onBack = onBack) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("Appearance", style = MaterialTheme.typography.titleMedium)
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column {
                    ThemeMode.entries.forEachIndexed { index, mode ->
                        if (index > 0) HorizontalDivider()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { viewModel.setThemeMode(mode) }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(mode.label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            RadioButton(
                                selected = settings.themeMode == mode,
                                onClick = { viewModel.setThemeMode(mode) },
                            )
                        }
                    }
                }
            }

            Text("Notifications", style = MaterialTheme.typography.titleMedium)
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("System permission", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = if (systemNotifGranted) "Allowed" else "Blocked in Android settings",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(
                            onClick = {
                                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                    data = Uri.fromParts("package", context.packageName, null)
                                }
                                context.startActivity(intent)
                            },
                        ) {
                            Text("App settings")
                        }
                    }
                    HorizontalDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Background execution (Battery)", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = if (batteryOptimizationIgnored) {
                                    "Unrestricted (background alerts active)"
                                } else {
                                    "Optimized (may delay or block background alerts)"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (batteryOptimizationIgnored) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.error
                                },
                            )
                        }
                        TextButton(
                            onClick = { BatteryOptimizationHelper.requestExemption(context) },
                        ) {
                            Text(if (batteryOptimizationIgnored) "Battery settings" else "Allow")
                        }
                    }
                    HorizontalDivider()
                    SwitchRow(
                        title = "Private message notifications",
                        subtitle = "Alert when another user sends a direct message",
                        checked = settings.messageNotificationsEnabled,
                        onCheckedChange = viewModel::setMessageNotificationsEnabled,
                    )
                    HorizontalDivider()
                    SwitchRow(
                        title = "Group message notifications",
                        subtitle = "Alert when members post in group conversations",
                        checked = settings.groupNotificationsEnabled,
                        onCheckedChange = viewModel::setGroupNotificationsEnabled,
                    )
                    HorizontalDivider()
                    SwitchRow(
                        title = "Payment notifications",
                        subtitle = "Alert when money is received, sent, or fails",
                        checked = settings.paymentNotificationsEnabled,
                        onCheckedChange = viewModel::setPaymentNotificationsEnabled,
                    )
                    HorizontalDivider()
                    SwitchRow(
                        title = "Group payment request alerts",
                        subtitle = "Alert on new QR requests, member payments, and expiry",
                        checked = settings.requestNotificationsEnabled,
                        onCheckedChange = viewModel::setRequestNotificationsEnabled,
                    )
                    HorizontalDivider()
                    SwitchRow(
                        title = "Account activity alerts",
                        subtitle = "Alert on initial demo credit and account updates",
                        checked = settings.accountNotificationsEnabled,
                        onCheckedChange = viewModel::setAccountNotificationsEnabled,
                    )
                    HorizontalDivider()
                    SwitchRow(
                        title = "Show message preview",
                        subtitle = "Off by default to keep private message text out of lock-screen banners",
                        checked = settings.showMessagePreviewInNotifications,
                        onCheckedChange = viewModel::setShowMessagePreview,
                    )
                    if (oneSignalStatus.isConfigured && oneSignalManager != null) {
                        HorizontalDivider()
                        SwitchRow(
                            title = "OneSignal push subscription",
                            subtitle = if (oneSignalStatus.isPushOptedIn) {
                                "Subscribed on this device"
                            } else {
                                "Opted out of OneSignal push notifications"
                            },
                            checked = oneSignalStatus.isPushOptedIn,
                            onCheckedChange = { optIn -> oneSignalManager.setPushSubscriptionOptIn(optIn) },
                        )
                    }
                }
            }

            Text("Data & Retention", style = MaterialTheme.typography.titleMedium)
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "Chat Retention: ${BuildConfig.MESSAGE_RETENTION_DAYS} days",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = "Messages and shared chat photos are automatically deleted 15 days after server creation. Simulated wallet balances and transaction records are preserved permanently.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
