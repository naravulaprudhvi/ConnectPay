package com.connectpay.app.feature.home.presentation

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.People
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.connectpay.app.core.common.DateTimeFormatter
import com.connectpay.app.feature.home.domain.model.HomeDashboard
import com.connectpay.app.ui.components.ConnectPayTopBar
import com.connectpay.app.ui.components.SectionHeader
import com.connectpay.app.ui.components.TransactionRow
import com.connectpay.app.ui.components.UiStateHost
import com.connectpay.app.ui.components.UserAvatar
import com.connectpay.app.ui.components.WalletBalanceCard

@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onOpenNotifications: () -> Unit,
    onOpenTransactions: () -> Unit,
    onOpenSendMoney: () -> Unit,
    onOpenContacts: () -> Unit,
    onOpenChat: (conversationId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val unreadCount = (state as? com.connectpay.app.core.common.UiState.Success<HomeDashboard>)
        ?.data?.unreadNotificationCount ?: 0

    Scaffold(
        modifier = modifier,
        topBar = {
            ConnectPayTopBar(
                title = "ConnectPay",
                actions = {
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
        },
    ) { padding ->
        UiStateHost(
            state = state,
            onRetry = viewModel::retry,
            modifier = Modifier.padding(padding),
        ) { dashboard ->
            HomeDashboardContent(
                dashboard = dashboard,
                onOpenSendMoney = onOpenSendMoney,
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
    onOpenSendMoney: () -> Unit,
    onOpenTransactions: () -> Unit,
    onOpenContacts: () -> Unit,
    onOpenChat: (String) -> Unit,
) {
    val currentUid = dashboard.currentUser?.uid.orEmpty()
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = if (dashboard.currentUser != null) {
                        "Hello, ${dashboard.currentUser.username}"
                    } else if (dashboard.isPreviewMode) {
                        "Preview Mode"
                    } else {
                        "Welcome to ConnectPay"
                    },
                    style = MaterialTheme.typography.headlineSmall,
                )
                Text(
                    text = "Chat securely and transfer simulated demo funds.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        item {
            WalletBalanceCard(
                balanceMinor = dashboard.wallet?.balanceMinor ?: if (dashboard.isPreviewMode) 100_000L else 0L,
                currencyCode = dashboard.wallet?.currencyCode ?: "DEMO",
                actions = {
                    FilledTonalButton(
                        onClick = onOpenSendMoney,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = Color.White,
                            contentColor = MaterialTheme.colorScheme.primary,
                        ),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Send")
                    }
                    OutlinedButton(
                        onClick = onOpenTransactions,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                    ) {
                        Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("History")
                    }
                },
            )
        }

        item {
            SectionHeader(
                title = "Recent Conversations",
                actionLabel = "Find people",
                onAction = onOpenContacts,
            )
        }

        if (dashboard.recentConversations.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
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
                                "Find a registered user in Contacts to start chatting.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        FilledTonalButton(onClick = onOpenContacts) {
                            Icon(Icons.Default.People, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Contacts")
                        }
                    }
                }
            }
        } else {
            items(dashboard.recentConversations, key = { it.id }) { conversation ->
                val otherUid = conversation.participantIds.firstOrNull { it != currentUid }
                val otherUser = otherUid?.let { dashboard.userDirectory[it] }
                val displayName = otherUser?.username ?: "ConnectPay User"
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenChat(conversation.id) },
                    shape = MaterialTheme.shapes.small,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        UserAvatar(displayName = displayName, photoUrl = otherUser?.photoUrl)
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = displayName,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = conversation.lastMessagePreview ?: "Tap to start chatting",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = DateTimeFormatter.formatRelativeOrShort(conversation.updatedAtMillis),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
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
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                    ) {
                        Text(
                            text = "No transactions yet. Send simulated funds to see permanent ledger records here.",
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
