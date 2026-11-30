package com.connectpay.app.feature.scanner.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.connectpay.app.core.common.MoneyFormatter
import com.connectpay.app.feature.requests.domain.model.RequestMode
import com.connectpay.app.ui.components.ConnectPayTextField
import com.connectpay.app.ui.components.ConnectPayTopBar
import com.connectpay.app.ui.components.ErrorState
import com.connectpay.app.ui.components.LoadingState
import com.connectpay.app.ui.components.PrimaryButton
import com.connectpay.app.ui.components.StatusBadge
import com.connectpay.app.ui.theme.LocalConnectPayColors
import java.util.concurrent.TimeUnit

@Composable
fun PaymentConfirmationScreen(
    viewModel: PaymentConfirmationViewModel,
    onBack: () -> Unit,
    onViewTransactions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val semantic = LocalConnectPayColors.current

    Scaffold(
        modifier = modifier,
        topBar = { ConnectPayTopBar(title = "Confirm Payment", onBack = onBack) },
    ) { padding ->
        when {
            state.isLoading -> LoadingState(modifier = Modifier.padding(padding))
            state.loadError != null -> ErrorState(
                message = state.loadError!!,
                onRetry = viewModel::loadDetails,
                modifier = Modifier.padding(padding),
            )
            state.completedTransactionId != null -> {
                val details = state.details!!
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
                    Text("Group Payment Confirmed", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        text = MoneyFormatter.format(state.paidAmountMinor ?: 0L),
                        style = MaterialTheme.typography.displaySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text("Paid to: ${details.creatorName}", style = MaterialTheme.typography.bodyMedium)
                            Text("Group: ${details.groupTitle}", style = MaterialTheme.typography.bodySmall)
                            Text("For: ${details.description}", style = MaterialTheme.typography.bodySmall)
                            Text(
                                text = "Transaction ID: ${state.completedTransactionId}",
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
            }
            else -> {
                val details = state.details ?: return@Scaffold
                val expired = details.isExpired || state.remainingMillis == 0L
                val mins = TimeUnit.MILLISECONDS.toMinutes(state.remainingMillis)
                val secs = TimeUnit.MILLISECONDS.toSeconds(state.remainingMillis) % 60
                val countdown = String.format("%02d:%02d", mins, secs)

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
                                Text("Payment Details", style = MaterialTheme.typography.titleMedium)
                                StatusBadge(
                                    text = if (expired) "Expired" else "Expires in $countdown",
                                    containerColor = if (expired) semantic.dangerContainer else semantic.warningContainer,
                                    contentColor = if (expired) semantic.danger else semantic.warning,
                                )
                            }
                            HorizontalDivider()
                            DetailRow("Recipient", details.creatorName)
                            DetailRow("Group", details.groupTitle)
                            DetailRow("Description", details.description)
                            DetailRow("Mode", details.mode.label)
                            DetailRow("Remaining Target", MoneyFormatter.format(details.remainingAmountMinor))
                            DetailRow(
                                "Your Balance",
                                state.wallet?.let { MoneyFormatter.format(it.balanceMinor, it.currencyCode) } ?: "Loading...",
                            )
                        }
                    }

                    if (details.mode == RequestMode.EQUAL_SPLIT && details.expectedAmountMinor != null) {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = "Your Equal Split Share",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                                Text(
                                    text = MoneyFormatter.format(details.expectedAmountMinor),
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                            }
                        }
                        state.amountError?.let {
                            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                    } else {
                        ConnectPayTextField(
                            value = state.amountInput,
                            onValueChange = viewModel::updateAmountInput,
                            label = "Your Contribution (₹)",
                            placeholder = "Max ${MoneyFormatter.format(details.remainingAmountMinor)}",
                            keyboardType = KeyboardType.Decimal,
                            imeAction = ImeAction.Done,
                            errorText = state.amountError,
                            enabled = !state.isSubmitting && !expired,
                        )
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
                        text = "Confirm & Pay",
                        loading = state.isSubmitting,
                        enabled = details.canPay && !expired,
                        onClick = viewModel::confirmAndPay,
                    )
                    OutlinedButton(
                        onClick = onBack,
                        enabled = !state.isSubmitting,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Cancel")
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleSmall)
    }
}
