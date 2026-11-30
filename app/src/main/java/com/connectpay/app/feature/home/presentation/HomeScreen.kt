package com.connectpay.app.feature.home.presentation

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.connectpay.app.core.common.DateTimeFormatter
import com.connectpay.app.core.common.UiState
import com.connectpay.app.feature.chat.domain.model.ConversationType
import com.connectpay.app.feature.home.domain.model.HomeDashboard
import com.connectpay.app.feature.notifications.data.BatteryOptimizationHelper
import com.connectpay.app.ui.components.ConnectPayWordmark
import com.connectpay.app.ui.components.SectionHeader
import com.connectpay.app.ui.components.TransactionRow
import com.connectpay.app.ui.components.UiStateHost
import com.connectpay.app.ui.components.UserAvatar
import com.connectpay.app.ui.components.WalletBalanceCard

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onOpenNotifications: () -> Unit,
    onOpenTransactions: () -> Unit,
    onOpenSendMoney: () -> Unit,
    onOpenScanPay: () -> Unit,
    onOpenContacts: () -> Unit,
    onOpenChat: (conversationId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val unreadCount = (state as? UiState.Success<HomeDashboard>)
        ?.data?.unreadNotificationCount ?: 0

    Scaffold(
        modifier = modifier,
        topBar = {
            Column {
                TopAppBar(
                    title = { ConnectPayWordmark(logoSize = 30.dp) },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                    ),
                    actions = {
                        IconButton(onClick = onOpenScanPay) {
                            Icon(Icons.Default.QrCodeScanner, contentDescription = "Scan & Pay")
                        }
                        IconButton(onClick = onOpenNotifications) {
                            BadgedBox(
                                badge = {
                                    if (unreadCount > 0) {
                                        Badge { Text(unreadCount.coerceAtMost(99).toString()) }
                                    }
                                },
                            ) {
                                Icon(Icons.Default.Notifications, contentDescription = "Notifications")
                            }
                        }
                    },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
            }
        },
    ) { padding ->
        UiStateHost(
            state = state,
            onRetry = viewModel::retry,
            modifier = Modifier.padding(padding),
        ) { dashboard ->
            HomeDashboardContent(
                dashboard = dashboard,
                onRetryWalletInit = viewModel::retryWalletInitialization,
                onOpenSendMoney = onOpenSendMoney,
                onOpenScanPay = onOpenScanPay,
                onOpenTransactions = onOpenTransactions,
                onOpenContacts = onOpenContacts,
                onOpenChat = onOpenChat,
            )
        }
    }
}

@Composable
private fun HomeDashboardContent(
    dashboard: HomeDashboard,
    onRetryWalletInit: () -> Unit,
    onOpenSendMoney: () -> Unit,
    onOpenScanPay: () -> Unit,
    onOpenTransactions: () -> Unit,
    onOpenContacts: () -> Unit,
    onOpenChat: (String) -> Unit,
) {
    val currentUid = dashboard.currentUser?.uid.orEmpty()
    val context = LocalContext.current
    var runtimeNotifGranted by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var systemNotifEnabled by remember {
        mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled())
    }
    var batteryOptimizationIgnored by remember {
        mutableStateOf(BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context))
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                runtimeNotifGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
                systemNotifEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
                batteryOptimizationIgnored = BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        runtimeNotifGranted = granted
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = if (dashboard.currentUser != null) {
                        "Welcome back, ${dashboard.currentUser.username}"
                    } else if (dashboard.isPreviewMode) {
                        "Preview Mode"
                    } else {
                        "Welcome to ConnectPay"
                    },
                    style = MaterialTheme.typography.headlineSmall,
                )
                Text(
                    text = "Simulated payments, group QR requests & messaging",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (!runtimeNotifGranted || !systemNotifEnabled) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                Icons.Default.NotificationsOff,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                            Text(
                                text = "Notifications are disabled",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                        Text(
                            text = "Enable notification permission in Android settings to receive heads-up popups for messages, transfers, and QR payment requests.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!runtimeNotifGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                FilledTonalButton(
                                    onClick = { permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                                ) {
                                    Text("Allow")
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                    }
                                    context.startActivity(intent)
                                },
                            ) {
                                Text("Android Settings")
                            }
                        }
                    }
                }
            }
        }

        if (runtimeNotifGranted && systemNotifEnabled && !batteryOptimizationIgnored) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Allow unrestricted background alerts",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        Text(
                            text = "Disable battery optimization for ConnectPay so incoming messages and payments arrive immediately when the app is in the background.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        FilledTonalButton(
                            onClick = { BatteryOptimizationHelper.requestExemption(context) },
                        ) {
                            Text("Allow Unrestricted")
                        }
                    }
                }
            }
        }

        item {
            WalletBalanceCard(
                balanceMinor = dashboard.wallet?.balanceMinor,
                currencyCode = dashboard.wallet?.currencyCode ?: "INR",
                isInitializing = dashboard.isInitializingWallet,
                errorText = dashboard.walletInitError,
                actions = {
                    FilledTonalButton(
                        onClick = onOpenSendMoney,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = Color.White,
                            contentColor = MaterialTheme.colorScheme.primary,
                        ),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Send", maxLines = 1, softWrap = false)
                    }
                    FilledTonalButton(
                        onClick = onOpenScanPay,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = Color.White.copy(alpha = 0.16f),
                            contentColor = Color.White,
                        ),
                    ) {
                        Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Scan QR", maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(
                        onClick = onOpenTransactions,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.45f)),
                    ) {
                        Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Ledger", maxLines = 1, softWrap = false)
                    }
                },
            )
        }

        dashboard.walletInitError?.let { initError ->
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = initError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onRetryWalletInit) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Retry")
                        }
                    }
                }
            }
        }

        item {
            val chatSectionTitle = if (dashboard.totalUnreadChatMessages > 0) {
                "Recent Conversations (${dashboard.totalUnreadChatMessages} unread)"
            } else {
                "Recent Conversations"
            }
            SectionHeader(
                title = chatSectionTitle,
                actionLabel = "Contacts & Groups",
                onAction = onOpenContacts,
            )
        }

        if (dashboard.recentConversations.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Chat,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text("No chats yet", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Find a user or create a group in Contacts to start chatting and splitting bills.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        FilledTonalButton(onClick = onOpenContacts) {
                            Icon(Icons.Default.People, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Open")
                        }
                    }
                }
            }
        } else {
            items(dashboard.recentConversations, key = { it.id }) { conversation ->
                val isGroup = conversation.type == ConversationType.GROUP
                val otherUid = if (isGroup) null else conversation.participantIds.firstOrNull { it != currentUid }
                val otherUser = otherUid?.let { dashboard.userDirectory[it] }
                val displayName = if (isGroup) {
                    conversation.title ?: "Group Chat"
                } else {
                    otherUser?.username ?: "ConnectPay User"
                }
                val unreadCount = conversation.unreadCountFor(currentUid)
                val previewPrefix = if (conversation.lastMessageSenderId == currentUid) "You: " else ""
                val previewText = conversation.lastMessagePreview?.let { "$previewPrefix$it" }
                    ?: "Tap to start chatting"
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenChat(conversation.id) },
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (isGroup) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.size(44.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.Group,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        } else {
                            UserAvatar(displayName = displayName, photoUrl = otherUser?.photoUrl)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = displayName,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = if (unreadCount > 0) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = previewText,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = if (unreadCount > 0) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (unreadCount > 0) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Column(
                            horizontalAlignment = Alignment.End,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = DateTimeFormatter.formatRelativeOrShort(conversation.updatedAtMillis),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (unreadCount > 0) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                            if (unreadCount > 0) {
                                Badge {
                                    Text(if (unreadCount > 99) "99+" else unreadCount.toString())
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            SectionHeader(
                title = "Recent Transactions",
                actionLabel = "See all",
                onAction = onOpenTransactions,
            )
        }

        if (dashboard.recentTransactions.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                    ) {
                        Text(
                            text = "No transactions yet. Your initial ₹5,000 demo credit and transfers will appear here.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        } else {
            items(dashboard.recentTransactions, key = { it.id }) { tx ->
                val counterpartyId = if (tx.senderId == currentUid) tx.receiverId else tx.senderId
                val counterpartyName = dashboard.userDirectory[counterpartyId]?.username ?: "ConnectPay User"
                TransactionRow(
                    transaction = tx,
                    currentUserId = currentUid,
                    counterpartyName = counterpartyName,
                    onClick = onOpenTransactions,
                )
            }
        }
    }
}
