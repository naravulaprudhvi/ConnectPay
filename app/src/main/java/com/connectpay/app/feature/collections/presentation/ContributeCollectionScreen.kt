package com.connectpay.app.feature.collections.presentation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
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
import com.connectpay.app.feature.collections.domain.model.CollectionStatus
import com.connectpay.app.ui.components.ConnectPayTextField
import com.connectpay.app.ui.components.ConnectPayTopBar
import com.connectpay.app.ui.components.ErrorState
import com.connectpay.app.ui.components.LoadingState
import com.connectpay.app.ui.components.PrimaryButton
import com.connectpay.app.ui.components.StatusBadge
import com.connectpay.app.ui.theme.LocalConnectPayColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ContributeCollectionScreen(
    viewModel: ContributeCollectionViewModel,
    onBack: () -> Unit,
    onOpenCollectionDetail: (collectionId: String) -> Unit,
    onViewTransactions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val semantic = LocalConnectPayColors.current

    Scaffold(
        modifier = modifier,
        topBar = { ConnectPayTopBar(title = "Group Collection Payment", onBack = onBack) },
    ) { padding ->
        when {
            state.isLoading -> LoadingState(modifier = Modifier.padding(padding))
            state.loadError != null -> ErrorState(
                message = state.loadError!!,
                onRetry = viewModel::load,
                modifier = Modifier.padding(padding),
            )
            state.completedTransactionId != null -> {
                val col = state.details!!.collection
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
                    Text("Contribution Confirmed", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        text = MoneyFormatter.format(state.paidAmountMinor ?: 0L),
                        style = MaterialTheme.typography.displaySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text("Collection: ${col.title}", style = MaterialTheme.typography.titleSmall)
                            Text("Organizer: ${col.creatorName}", style = MaterialTheme.typography.bodySmall)
                            Text(
                                text = "Demo Wallet — Simulated Test Transaction",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = "Transaction ID: ${state.completedTransactionId}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    PrimaryButton(
                        text = "View Collection Dashboard",
                        onClick = { onOpenCollectionDetail(col.id) },
                    )
                    OutlinedButton(
                        onClick = onViewTransactions,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("View Transaction History")
                    }
                }
            }
            else -> {
                val details = state.details ?: return@Scaffold
                val col = details.collection
                val status = col.effectiveStatus()
                val progress = if (col.targetAmountMinor > 0L) {
                    (col.collectedAmountMinor.toFloat() / col.targetAmountMinor.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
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
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(col.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                StatusBadge(
                                    text = status.label,
                                    containerColor = if (status == CollectionStatus.ACTIVE) semantic.warningContainer else semantic.dangerContainer,
                                    contentColor = if (status == CollectionStatus.ACTIVE) semantic.warning else semantic.danger,
                                )
                            }
                            Text(
                                text = "Organizer: ${col.creatorName} · ${col.category}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(col.description, style = MaterialTheme.typography.bodyMedium)
                            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                            HorizontalDivider()
                            MetricLine("Target Amount", MoneyFormatter.format(col.targetAmountMinor))
                            MetricLine("Collected So Far", MoneyFormatter.format(col.collectedAmountMinor))
                            MetricLine("Remaining Target", MoneyFormatter.format(col.remainingAmountMinor))
                            MetricLine(
                                "Your Demo Balance",
                                state.wallet?.let { MoneyFormatter.format(it.balanceMinor, it.currencyCode) } ?: "Loading...",
                            )
                        }
                    }

                    if (!details.canContribute && details.blockReason != null) {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        ) {
                            Text(
                                text = details.blockReason,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(14.dp),
                            )
                        }
                    } else {
                        ConnectPayTextField(
                            value = state.amountInput,
                            onValueChange = viewModel::updateAmount,
                            label = "Contribution Amount (₹)",
                            placeholder = "Up to ${MoneyFormatter.format(col.remainingAmountMinor)}",
                            keyboardType = KeyboardType.Decimal,
                            imeAction = ImeAction.Next,
                            errorText = state.amountError,
                            enabled = !state.isSubmitting,
                        )

                        val quickAmounts = buildList {
                            col.suggestedAmountMinor?.let { sug ->
                                val major = sug / 100
                                val paise = (sug % 100).toString().padStart(2, '0')
                                add("$major.$paise")
                            }
                            addAll(listOf("100.00", "250.00", "500.00", "1000.00"))
                        }.distinct()

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            quickAmounts.forEach { preset ->
                                AssistChip(
                                    onClick = { viewModel.updateAmount(preset) },
                                    label = { Text("₹$preset") },
                                )
                            }
                        }

                        ConnectPayTextField(
                            value = state.noteInput,
                            onValueChange = viewModel::updateNote,
                            label = "Note to organizer (optional)",
                            placeholder = "e.g. Best wishes!",
                            imeAction = ImeAction.Done,
                            enabled = !state.isSubmitting,
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Private contribution", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "Hide your name from other contributors",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = state.anonymousToOthers,
                                onCheckedChange = viewModel::toggleAnonymous,
                            )
                        }
                    }

                    state.submitError?.let { err ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        ) {
                            Text(
                                text = err,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    }

                    PrimaryButton(
                        text = "Review & Contribute",
                        loading = state.isSubmitting,
                        enabled = details.canContribute && status == CollectionStatus.ACTIVE,
                        onClick = viewModel::requestConfirmation,
                    )
                }
            }
        }
    }

    if (state.showConfirmDialog) {
        val col = state.details?.collection
        val amountMinor = MoneyFormatter.parseToMinorUnits(state.amountInput)
        val availableMinor = state.wallet?.balanceMinor
        if (col != null && amountMinor != null) {
            AlertDialog(
                onDismissRequest = viewModel::dismissConfirmation,
                title = { Text("Confirm Contribution") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Collection: ${col.title}", style = MaterialTheme.typography.titleSmall)
                        Text("Organizer: ${col.creatorName}", style = MaterialTheme.typography.bodySmall)
                        Text(
                            text = "Amount: ${MoneyFormatter.format(amountMinor)}",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        if (availableMinor != null) {
                            Text(
                                text = "Available Demo Balance: ${MoneyFormatter.format(availableMinor)}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Text(
                            text = "Debits your demo wallet atomically and updates the collection ledger.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                confirmButton = {
                    Button(onClick = viewModel::confirmContribution) {
                        Text("Confirm & Pay")
                    }
                },
                dismissButton = {
                    TextButton(onClick = viewModel::dismissConfirmation) { Text("Cancel") }
                },
            )
        }
    }
}

@Composable
private fun MetricLine(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleSmall)
    }
}
