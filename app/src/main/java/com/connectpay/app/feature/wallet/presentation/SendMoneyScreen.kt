package com.connectpay.app.feature.wallet.presentation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.connectpay.app.core.common.MoneyFormatter
import com.connectpay.app.ui.components.ConnectPayTextField
import com.connectpay.app.ui.components.ConnectPayTopBar
import com.connectpay.app.ui.components.LoadingState
import com.connectpay.app.ui.components.PrimaryButton
import com.connectpay.app.ui.components.UserAvatar
import com.connectpay.app.ui.theme.LocalConnectPayColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SendMoneyScreen(
    viewModel: SendMoneyViewModel,
    onBack: () -> Unit,
    onViewTransactions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val semantic = LocalConnectPayColors.current

    Scaffold(
        modifier = modifier,
        topBar = { ConnectPayTopBar(title = "Send Money", onBack = onBack) },
    ) { padding ->
        if (state.isLoadingInitial) {
            LoadingState(modifier = Modifier.padding(padding))
            return@Scaffold
        }

        val receipt = state.receipt
        if (receipt != null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = semantic.success,
                    modifier = Modifier.size(64.dp),
                )
                Text("Payment Sent!", style = MaterialTheme.typography.headlineSmall)
                Text(
                    text = MoneyFormatter.format(receipt.amountMinor),
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("Recipient: ${receipt.recipient.username}", style = MaterialTheme.typography.bodyMedium)
                        Text("Email: ${receipt.recipient.email}", style = MaterialTheme.typography.bodySmall)
                        Text(
                            text = "Transaction ID: ${receipt.transactionId}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                PrimaryButton(text = "View Transaction History", onClick = onViewTransactions)
                OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) {
                    Text("Done")
                }
            }
            return@Scaffold
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Text(
                            "Available Balance",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Text(
                            text = state.wallet?.let { MoneyFormatter.format(it.balanceMinor, it.currencyCode) }
                                ?: "Unavailable",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                    Icon(
                        Icons.Default.SwapHoriz,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }

            ConnectPayTextField(
                value = state.amountInput,
                onValueChange = viewModel::updateAmount,
                label = "Amount (DEMO)",
                placeholder = "e.g. 25.00",
                keyboardType = KeyboardType.Decimal,
                imeAction = ImeAction.Done,
                errorText = state.amountError,
                enabled = !state.isSubmitting,
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf("10.00", "25.00", "50.00", "100.00").forEach { preset ->
                    AssistChip(
                        onClick = { viewModel.updateAmount(preset) },
                        label = { Text("$preset DEMO") },
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Select Recipient", style = MaterialTheme.typography.titleMedium)
                state.recipientError?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                if (state.contacts.isEmpty()) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Text(
                            text = "No other registered users available yet. Register another account to test transfers.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                } else {
                    state.contacts.forEach { user ->
                        val selected = state.selectedRecipient?.uid == user.uid
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !state.isSubmitting) {
                                    viewModel.selectRecipient(user)
                                },
                            shape = MaterialTheme.shapes.small,
                            colors = CardDefaults.cardColors(
                                containerColor = if (selected) {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                                } else {
                                    MaterialTheme.colorScheme.surface
                                },
                            ),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                UserAvatar(displayName = user.username, photoUrl = user.photoUrl, size = 40.dp)
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(user.username, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        user.email,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                RadioButton(
                                    selected = selected,
                                    onClick = { viewModel.selectRecipient(user) },
                                )
                            }
                        }
                    }
                }
            }

            state.submitError?.let { error ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                ) {
                    Text(
                        text = error,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            Spacer(Modifier.height(4.dp))
            PrimaryButton(
                text = "Review & Send",
                loading = state.isSubmitting,
                onClick = viewModel::requestConfirmation,
            )
        }
    }

    if (state.showConfirmDialog) {
        val recipient = state.selectedRecipient
        val amountMinor = MoneyFormatter.parseToMinorUnits(state.amountInput)
        if (recipient != null && amountMinor != null) {
            AlertDialog(
                onDismissRequest = viewModel::dismissConfirmation,
                title = { Text("Confirm Transfer") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Send ${MoneyFormatter.format(amountMinor)} to ${recipient.username}?")
                        Text(
                            text = "This simulated transfer executes atomically on the server and records an immutable ledger entry.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                confirmButton = {
                    Button(onClick = viewModel::confirmTransfer) {
                        Text("Confirm & Pay")
                    }
                },
                dismissButton = {
                    TextButton(onClick = viewModel::dismissConfirmation) {
                        Text("Cancel")
                    }
                },
            )
        }
    }
}
