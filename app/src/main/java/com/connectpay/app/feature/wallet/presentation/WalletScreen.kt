package com.connectpay.app.feature.wallet.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.connectpay.app.ui.components.ConnectPayTopBar
import com.connectpay.app.ui.components.EmptyState
import com.connectpay.app.ui.components.SectionHeader
import com.connectpay.app.ui.components.TransactionRow
import com.connectpay.app.ui.components.UiStateHost
import com.connectpay.app.ui.components.WalletBalanceCard

@Composable
fun WalletScreen(
    viewModel: WalletViewModel,
    onSendMoney: () -> Unit,
    onOpenTransactions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    Scaffold(modifier = modifier, topBar = { ConnectPayTopBar(title = "Wallet") }) { padding ->
        UiStateHost(state = state, onRetry = viewModel::retry, modifier = Modifier.padding(padding)) { data ->
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item {
                    WalletBalanceCard(
                        balanceMinor = data.wallet?.balanceMinor,
                        currencyCode = data.wallet?.currencyCode ?: "DEMO",
                        actions = {
                            FilledTonalButton(
                                onClick = onSendMoney,
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = Color.White,
                                    contentColor = MaterialTheme.colorScheme.primary,
                                ),
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Send money")
                            }
                            OutlinedButton(
                                onClick = onOpenTransactions,
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                            ) {
                                Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Ledger")
                            }
                        },
                    )
                }

                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                    ) {
                        androidx.compose.foundation.layout.Row(
                            modifier = Modifier.padding(14.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.VerifiedUser,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                            Text(
                                text = "All transfers run atomically on Cloud Functions with idempotency protection. Transaction records are never deleted.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                    }
                }

                item {
                    SectionHeader(
                        title = "Recent Activity",
                        actionLabel = "View all",
                        onAction = onOpenTransactions,
                    )
                }

                if (data.recentTransactions.isEmpty()) {
                    item {
                        EmptyState(
                            title = "No transfers yet",
                            message = "Send simulated DEMO funds to another registered user to record your first transaction.",
                            icon = Icons.Default.AccountBalanceWallet,
                            actionLabel = "Send money",
                            onAction = onSendMoney,
                        )
                    }
                } else {
                    items(data.recentTransactions, key = { it.id }) { tx ->
                        val counterpartyId = if (tx.senderId == data.currentUserId) tx.receiverId else tx.senderId
                        val counterpartyName = data.userDirectory[counterpartyId]?.username ?: "ConnectPay User"
                        TransactionRow(
                            transaction = tx,
                            currentUserId = data.currentUserId,
                            counterpartyName = counterpartyName,
                            onClick = onOpenTransactions,
                        )
                    }
                }
            }
        }
    }
}
