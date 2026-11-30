package com.connectpay.app.feature.notifications.presentation

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.connectpay.app.core.common.DateTimeFormatter
import com.connectpay.app.core.common.UiState
import com.connectpay.app.feature.notifications.data.FcmTokenManager
import com.connectpay.app.feature.notifications.data.NotificationDiagnostics
import com.connectpay.app.feature.notifications.data.NotificationHelper
import com.connectpay.app.feature.notifications.data.NotificationPermissionHelper
import com.connectpay.app.feature.notifications.data.OneSignalManager
import com.connectpay.app.feature.notifications.domain.model.AppNotification
import com.connectpay.app.feature.notifications.domain.model.NotificationType
import com.connectpay.app.ui.components.ConnectPayTopBar
import com.connectpay.app.ui.components.EmptyState
import com.connectpay.app.ui.components.UiStateHost
import com.connectpay.app.ui.theme.LocalConnectPayColors
import kotlinx.coroutines.launch

@Composable
fun NotificationsScreen(
    viewModel: NotificationsViewModel,
    tokenManager: FcmTokenManager,
    oneSignalManager: OneSignalManager? = null,
    currentUserId: String?,
    onBack: () -> Unit,
    onOpenChat: (conversationId: String) -> Unit,
    onOpenTransactions: () -> Unit,
    onOpenGroupRequest: (requestId: String) -> Unit,
    onOpenContacts: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var hasPermission by remember {
        mutableStateOf(NotificationPermissionHelper.hasNotificationPermission(context))
    }
    var canAskRuntime by remember {
        mutableStateOf(NotificationPermissionHelper.canRequestRuntimePermission(context))
    }
    var showDiagnostics by remember { mutableStateOf(false) }
    var diagRefreshTrigger by remember { mutableStateOf(0) }
    var testResultMessage by remember { mutableStateOf<String?>(null) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasPermission = NotificationPermissionHelper.hasNotificationPermission(context)
                canAskRuntime = NotificationPermissionHelper.canRequestRuntimePermission(context)
                oneSignalManager?.refreshStatus()
                diagRefreshTrigger++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasPermission = granted
        canAskRuntime = NotificationPermissionHelper.canRequestRuntimePermission(context)
        if (granted) {
            oneSignalManager?.onOsPermissionGranted()
        }
        diagRefreshTrigger++
    }

    val items = (state as? UiState.Success)?.data.orEmpty()
    val hasUnread = items.any { !it.isRead }

    Scaffold(
        modifier = modifier,
        topBar = {
            ConnectPayTopBar(
                title = "Notifications",
                onBack = onBack,
                actions = {
                    IconButton(onClick = { diagRefreshTrigger++; showDiagnostics = true }) {
                        Icon(Icons.Default.BugReport, contentDescription = "Notification Diagnostics")
                    }
                    if (hasUnread) {
                        IconButton(onClick = viewModel::markAllAsRead) {
                            Icon(Icons.Default.DoneAll, contentDescription = "Mark all read")
                        }
                    }
                },
            )
        },
    ) { padding ->
        UiStateHost(state = state, onRetry = viewModel::retry, modifier = Modifier.padding(padding)) { list ->
            Column(modifier = Modifier.fillMaxSize()) {
                if (!hasPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                Icons.Default.NotificationsActive,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Enable push notifications", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "ConnectPay uses notifications to alert you about new messages, transfers, and QR payment requests.",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            if (canAskRuntime) {
                                FilledTonalButton(
                                    onClick = {
                                        NotificationPermissionHelper.markPermissionRequested(context)
                                        permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    },
                                ) {
                                    Text("Allow")
                                }
                            } else {
                                OutlinedButton(
                                    onClick = {
                                        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                        }
                                        context.startActivity(intent)
                                    },
                                ) {
                                    Text("Settings")
                                }
                            }
                        }
                    }
                }

                if (list.isEmpty()) {
                    EmptyState(
                        title = "You're all caught up",
                        message = "Payment confirmations, group payment requests, and account updates appear here. Chat messages stay organized in Chats.",
                        icon = Icons.Default.Notifications,
                        actionLabel = "Run notification check",
                        onAction = { diagRefreshTrigger++; showDiagnostics = true },
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(list, key = { it.id }) { notification ->
                            NotificationItemCard(
                                notification = notification,
                                onClick = {
                                    if (!notification.isRead) viewModel.markAsRead(notification.id)
                                    when (notification.type) {
                                        NotificationType.NEW_MESSAGE,
                                        NotificationType.GROUP_MESSAGE,
                                        -> notification.relatedId?.let(onOpenChat)

                                        NotificationType.PAYMENT_REQUEST_CREATED,
                                        NotificationType.PAYMENT_REQUEST_PAID,
                                        NotificationType.PAYMENT_REQUEST_EXPIRED,
                                        -> notification.relatedId?.let(onOpenGroupRequest)

                                        NotificationType.MONEY_RECEIVED,
                                        NotificationType.PAYMENT_SENT,
                                        NotificationType.PAYMENT_FAILED,
                                        -> onOpenTransactions()

                                        NotificationType.FRIEND_REQUEST,
                                        NotificationType.FRIEND_REQUEST_ACCEPTED,
                                        -> onOpenContacts()

                                        NotificationType.ACCOUNT_ACTIVITY -> Unit
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showDiagnostics) {
        val report = remember(diagRefreshTrigger) {
            NotificationDiagnostics.inspect(context, tokenManager, oneSignalManager)
        }
        AlertDialog(
            onDismissRequest = { showDiagnostics = false; testResultMessage = null },
            title = { Text("Notification Diagnostics") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        "Runtime Permission: ${if (report.runtimePermissionGranted) "Granted" else "Denied"}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        "App Notifications: ${if (report.appNotificationsEnabled) "Enabled" else "Blocked by OS"}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        "Do Not Disturb: ${report.dndModeName}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        "FCM Token: ${report.fcmTokenPrefix ?: "Not registered yet"}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        text = if (!report.oneSignalConfigured) {
                            "OneSignal: Not configured (set ONESIGNAL_APP_ID)"
                        } else if (report.oneSignalOptedIn) {
                            "OneSignal: Subscribed (${report.oneSignalSubscriptionPrefix ?: "active"})"
                        } else {
                            "OneSignal: Configured (not opted in yet)"
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        "Chat Push Backend: ${report.chatBackendStatus}",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (report.chatBackendConfigured) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                    )
                    HorizontalDivider()
                    Text("Notification Channels", style = MaterialTheme.typography.titleSmall)
                    report.channels.forEach { ch ->
                        Text(
                            text = "• ${ch.name}: ${NotificationDiagnostics.importanceLabel(ch.importance)} | Sound=${ch.soundEnabled} | Vib=${ch.vibrationEnabled}",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (ch.isHeadsUpCapable) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.error
                            },
                        )
                    }
                    testResultMessage?.let {
                        Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                val posted = NotificationHelper.showNotification(
                                    context = context,
                                    notificationId = "diag_test_${System.currentTimeMillis()}",
                                    type = NotificationType.MONEY_RECEIVED,
                                    title = "ConnectPay Test Pop-up",
                                    body = "Heads-up notifications are configured on ${NotificationHelper.channelFor(NotificationType.MONEY_RECEIVED)}.",
                                )
                                testResultMessage = if (posted) {
                                    "Test heads-up notification posted."
                                } else {
                                    "Suppressed: check permission/OS notification settings."
                                }
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Test Alert")
                        }
                        OutlinedButton(
                            onClick = {
                                val uid = currentUserId
                                if (uid == null) {
                                    testResultMessage = "Sign in first to register an FCM token."
                                } else {
                                    scope.launch {
                                        tokenManager.syncCurrentToken(uid).fold(
                                            onSuccess = {
                                                diagRefreshTrigger++
                                                testResultMessage = "FCM token synced."
                                            },
                                            onFailure = { e ->
                                                testResultMessage = "Token sync failed: ${e.message}"
                                            },
                                        )
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Sync FCM")
                        }
                    }
                    Button(
                        onClick = {
                            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            }
                            context.startActivity(intent)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Open Android Notification Settings")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDiagnostics = false; testResultMessage = null }) {
                    Text("Close")
                }
            },
        )
    }
}

@Composable
private fun NotificationItemCard(
    notification: AppNotification,
    onClick: () -> Unit,
) {
    val semantic = LocalConnectPayColors.current
    val (icon, bg, fg) = when (notification.type) {
        NotificationType.NEW_MESSAGE -> Triple(
            Icons.AutoMirrored.Filled.Chat,
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.primary,
        )
        NotificationType.GROUP_MESSAGE -> Triple(
            Icons.Default.Group,
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.primary,
        )
        NotificationType.MONEY_RECEIVED -> Triple(
            Icons.AutoMirrored.Filled.CallReceived,
            semantic.successContainer,
            semantic.success,
        )
        NotificationType.PAYMENT_SENT -> Triple(
            Icons.AutoMirrored.Filled.CallMade,
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.secondary,
        )
        NotificationType.PAYMENT_FAILED -> Triple(
            Icons.Default.ErrorOutline,
            semantic.dangerContainer,
            semantic.danger,
        )
        NotificationType.PAYMENT_REQUEST_CREATED -> Triple(
            Icons.Default.QrCode2,
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.primary,
        )
        NotificationType.PAYMENT_REQUEST_PAID -> Triple(
            Icons.AutoMirrored.Filled.CallReceived,
            semantic.successContainer,
            semantic.success,
        )
        NotificationType.PAYMENT_REQUEST_EXPIRED -> Triple(
            Icons.Default.Schedule,
            semantic.warningContainer,
            semantic.warning,
        )
        NotificationType.FRIEND_REQUEST -> Triple(
            Icons.Default.PersonAdd,
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.primary,
        )
        NotificationType.FRIEND_REQUEST_ACCEPTED -> Triple(
            Icons.Default.People,
            semantic.successContainer,
            semantic.success,
        )
        NotificationType.ACCOUNT_ACTIVITY -> Triple(
            Icons.Default.AccountBalanceWallet,
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.secondary,
        )
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = MaterialTheme.shapes.small,
        colors = CardDefaults.cardColors(
            containerColor = if (notification.isRead) {
                MaterialTheme.colorScheme.surface
            } else {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
            },
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(shape = CircleShape, color = bg, modifier = Modifier.size(40.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(20.dp))
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = notification.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = if (notification.isRead) FontWeight.Medium else FontWeight.Bold,
                    )
                    if (!notification.isRead) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary),
                        )
                    }
                }
                Text(
                    text = notification.body,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = DateTimeFormatter.formatRelativeOrShort(notification.createdAtMillis),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
