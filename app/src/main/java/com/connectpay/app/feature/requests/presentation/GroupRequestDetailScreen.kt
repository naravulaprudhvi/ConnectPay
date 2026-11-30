package com.connectpay.app.feature.requests.presentation

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.connectpay.app.core.common.DateTimeFormatter
import com.connectpay.app.core.common.MoneyFormatter
import com.connectpay.app.feature.requests.data.QrCodeHelper
import com.connectpay.app.feature.requests.domain.model.ParticipantPaymentStatus
import com.connectpay.app.feature.requests.domain.model.RequestStatus
import com.connectpay.app.ui.components.ConnectPayTopBar
import com.connectpay.app.ui.components.PrimaryButton
import com.connectpay.app.ui.components.StatusBadge
import com.connectpay.app.ui.components.UiStateHost
import com.connectpay.app.ui.theme.LocalConnectPayColors
import java.util.concurrent.TimeUnit

@Composable
fun GroupRequestDetailScreen(
    viewModel: GroupRequestDetailViewModel,
    onBack: () -> Unit,
    onPayNow: (requestId: String, expectedAmountMinor: Long?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val semantic = LocalConnectPayColors.current

    Scaffold(
        modifier = modifier,
        topBar = { ConnectPayTopBar(title = "Group Payment Request", onBack = onBack) },
    ) { padding ->
        UiStateHost(state = state, onRetry = viewModel::retry, modifier = Modifier.padding(padding)) { data ->
            val req = data.request
            val qrBitmap = remember(req.qrPayload) {
                QrCodeHelper.generateQrBitmap(req.qrPayload, sizePx = 560)
            }
            val effectiveStatus = when {
                req.status == RequestStatus.COMPLETED -> RequestStatus.COMPLETED
                data.isExpiredByClock || req.status == RequestStatus.EXPIRED -> RequestStatus.EXPIRED
                else -> RequestStatus.ACTIVE
            }

            val mins = TimeUnit.MILLISECONDS.toMinutes(data.remainingMillis)
            val secs = TimeUnit.MILLISECONDS.toSeconds(data.remainingMillis) % 60
            val countdownText = String.format("%02d:%02d", mins, secs)

            val progress = if (req.totalAmountMinor > 0L) {
                (req.collectedAmountMinor.toFloat() / req.totalAmountMinor.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(req.description, style = MaterialTheme.typography.titleLarge)
                                val (badgeText, bg, fg) = when (effectiveStatus) {
                                    RequestStatus.COMPLETED -> Triple("Completed", semantic.successContainer, semantic.success)
                                    RequestStatus.EXPIRED -> Triple("Expired", semantic.dangerContainer, semantic.danger)
                                    RequestStatus.ACTIVE -> Triple("Active", semantic.warningContainer, semantic.warning)
                                }
                                StatusBadge(text = badgeText, containerColor = bg, contentColor = fg)
                            }

                            Text(
                                text = "${req.groupTitle} · Requested by ${req.creatorName} (${req.mode.label})",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.fillMaxWidth(),
                            )

                            if (qrBitmap != null) {
                                Image(
                                    bitmap = qrBitmap.asImageBitmap(),
                                    contentDescription = "Payment Request QR Code",
                                    modifier = Modifier
                                        .size(210.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(Color.White)
                                        .padding(8.dp),
                                )
                            }

                            if (effectiveStatus == RequestStatus.ACTIVE) {
                                Text(
                                    text = "Expires in $countdownText (at ${DateTimeFormatter.formatMessageTime(req.expiresAtMillis)})",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            } else if (effectiveStatus == RequestStatus.EXPIRED) {
                                Text(
                                    text = "Expired at ${DateTimeFormatter.formatFull(req.expiresAtMillis)}. Payments are closed.",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = semantic.danger,
                                )
                            }
                        }
                    }
                }

                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                SummaryMetric("Requested", MoneyFormatter.format(req.totalAmountMinor))
                                SummaryMetric("Collected", MoneyFormatter.format(req.collectedAmountMinor))
                                SummaryMetric("Remaining", MoneyFormatter.format(req.remainingAmountMinor))
                            }
                            LinearProgressIndicator(
                                progress = { progress },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }

                if (data.canCurrentUserPay) {
                    item {
                        PrimaryButton(
                            text = if (data.expectedShareMinor != null) {
                                "Pay My Share (${MoneyFormatter.format(data.expectedShareMinor)})"
                            } else {
                                "Contribute Now"
                            },
                            onClick = { onPayNow(req.id, data.expectedShareMinor) },
                        )
                    }
                }

                item {
                    val paidCount = req.participants.count { it.status == ParticipantPaymentStatus.PAID }
                    Text(
                        text = "Participants ($paidCount/${req.participants.size} paid)",
                        style = MaterialTheme.typography.titleMedium,
                    )
                }

                items(req.participants, key = { it.uid }) { participant ->
                    val resolvedStatus = if (participant.status == ParticipantPaymentStatus.PENDING &&
                        effectiveStatus == RequestStatus.EXPIRED
                    ) {
                        ParticipantPaymentStatus.EXPIRED
                    } else {
                        participant.status
                    }
                    val (statusLabel, bg, fg) = when (resolvedStatus) {
                        ParticipantPaymentStatus.PAID -> Triple("Paid", semantic.successContainer, semantic.success)
                        ParticipantPaymentStatus.PENDING -> Triple("Pending", semantic.warningContainer, semantic.warning)
                        ParticipantPaymentStatus.EXPIRED -> Triple("Expired", semantic.dangerContainer, semantic.danger)
                    }

                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.small,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(participant.username, style = MaterialTheme.typography.titleSmall)
                                val detail = when {
                                    resolvedStatus == ParticipantPaymentStatus.PAID ->
                                        "Paid ${MoneyFormatter.format(participant.paidAmountMinor)}"
                                    participant.expectedAmountMinor != null ->
                                        "Share: ${MoneyFormatter.format(participant.expectedAmountMinor)}"
                                    else -> "Flexible contribution"
                                }
                                Text(
                                    text = detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(Modifier.size(8.dp))
                            StatusBadge(text = statusLabel, containerColor = bg, contentColor = fg)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SummaryMetric(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleSmall)
    }
}
