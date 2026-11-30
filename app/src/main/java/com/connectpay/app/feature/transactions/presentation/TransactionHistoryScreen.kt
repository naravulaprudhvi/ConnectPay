package com.connectpay.app.feature.transactions.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.connectpay.app.core.common.DateTimeFormatter
import com.connectpay.app.core.common.MoneyFormatter
import com.connectpay.app.feature.transactions.domain.model.WalletTransaction
import com.connectpay.app.ui.components.ConnectPayTopBar
import com.connectpay.app.ui.components.EmptyState
import com.connectpay.app.ui.components.TransactionRow
import com.connectpay.app.ui.components.UiStateHost

@Composable
fun TransactionHistoryScreen(
    viewModel: TransactionsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var selectedTx by remember { mutableStateOf<WalletTransaction?>(null) }

    Scaffold(
        modifier = modifier,
        topBar = { ConnectPayTopBar(title = "Transactions", onBack = onBack) },
    ) { padding ->
        UiStateHost(state = state, onRetry = viewModel::retry, modifier = Modifier.padding(padding)) { data ->
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TransactionFilter.entries.forEach { filter ->
                        FilterChip(
                            selected = data.filter == filter,
                            onClick = { viewModel.setFilter(filter) },
                            label = { Text(filter.label) },
                        )
                    }
                }

                if (data.transactions.isEmpty()) {
                    EmptyState(
                        title = "No transactions found",
                        message = "Completed simulated transfers are permanently preserved in this ledger.",
                        icon = Icons.AutoMirrored.Filled.ReceiptLong,
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(data.transactions, key = { it.id }) { tx ->
                            val counterpartyId = if (tx.senderId == data.currentUserId) tx.receiverId else tx.senderId
                            val counterpartyName = data.userDirectory[counterpartyId]?.username ?: "ConnectPay User"
                            TransactionRow(
                                transaction = tx,
                                currentUserId = data.currentUserId,
                                counterpartyName = counterpartyName,
                                onClick = { selectedTx = tx },
                            )
                        }
                    }
                }
            }

            selectedTx?.let { tx ->
                val direction = when {
                    tx.senderId == "SYSTEM_DEMO" -> "Demo Wallet Credit (Test Funds)"
                    tx.senderId == data.currentUserId -> "Sent"
                    else -> "Received"
                }
                val senderName = if (tx.senderId == "SYSTEM_DEMO") {
                    "ConnectPay Demo Reserve"
                } else {
                    data.userDirectory[tx.senderId]?.username ?: tx.senderId
                }
                val receiverName = data.userDirectory[tx.receiverId]?.username ?: tx.receiverId
                AlertDialog(
                    onDismissRequest = { selectedTx = null },
                    title = { Text("Transaction Receipt") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Amount: ${MoneyFormatter.format(tx.amountMinor)}", style = MaterialTheme.typography.titleMedium)
                            Text("Direction: $direction")
                            Text("Type: ${tx.type.name}")
                            Text("Status: ${tx.status.name}")
                            Text("From: $senderName")
                            Text("To: $receiverName")
                            if (!tx.description.isNullOrBlank()) {
                                Text("Reference: ${tx.description}")
                            }
                            Text("Time: ${DateTimeFormatter.formatFull(tx.createdAtMillis)}")
                            Text(
                                text = "Transaction ID: ${tx.id}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = if (tx.isTestTransaction) {
                                    "Simulated Test Transaction · Permanent demo ledger record."
                                } else {
                                    "Permanent ledger record (never auto-deleted)."
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { selectedTx = null }) { Text("Close") }
                    },
                )
            }
        }
    }
}
