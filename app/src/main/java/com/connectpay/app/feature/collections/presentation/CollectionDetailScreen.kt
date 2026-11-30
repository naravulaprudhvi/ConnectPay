package com.connectpay.app.feature.collections.presentation

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.connectpay.app.core.common.DateTimeFormatter
import com.connectpay.app.core.common.MoneyFormatter
import com.connectpay.app.feature.collections.data.QrShareHelper
import com.connectpay.app.feature.collections.domain.model.CollectionContribution
import com.connectpay.app.feature.collections.domain.model.CollectionStatus
import com.connectpay.app.feature.requests.data.QrCodeHelper
import com.connectpay.app.ui.components.ConnectPayTopBar
import com.connectpay.app.ui.components.PrimaryButton
import com.connectpay.app.ui.components.StatusBadge
import com.connectpay.app.ui.components.UiStateHost
import com.connectpay.app.ui.theme.LocalConnectPayColors

@Composable
fun CollectionDetailScreen(
    viewModel: CollectionDetailViewModel,
    onBack: () -> Unit,
    onContribute: (collectionId: String, qrToken: String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val semantic = LocalConnectPayColors.current

    var feedbackMessage by remember { mutableStateOf<String?>(null) }
    var showCancelDialog by remember { mutableStateOf(false) }

    Scaffold(
        modifier = modifier,
        topBar = { ConnectPayTopBar(title = "Group Collection", onBack = onBack) },
    ) { padding ->
        UiStateHost(state = state, onRetry = viewModel::retry, modifier = Modifier.padding(padding)) { data ->
            val col = data.collection
            val status = col.effectiveStatus()
            val qrBitmap = remember(col.qrPayload) {
                QrCodeHelper.generateQrBitmap(col.qrPayload, sizePx = 560)
            }
            val qrToken = remember(col.qrPayload) {
                (QrCodeHelper.parseQrTarget(col.qrPayload) as? com.connectpay.app.feature.requests.data.ScannedQrTarget.Collection)?.qrToken
            }
            val (statusLabel, badgeBg, badgeFg) = when (status) {
                CollectionStatus.ACTIVE -> Triple("Active", semantic.warningContainer, semantic.warning)
                CollectionStatus.COMPLETED -> Triple("Completed", semantic.successContainer, semantic.success)
                CollectionStatus.EXPIRED -> Triple("Expired", semantic.dangerContainer, semantic.danger)
                CollectionStatus.CANCELLED -> Triple("Cancelled", semantic.dangerContainer, semantic.danger)
            }
            val progress = if (col.targetAmountMinor > 0L) {
                (col.collectedAmountMinor.toFloat() / col.targetAmountMinor.toFloat()).coerceIn(0f, 1f)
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
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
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
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(col.title, style = MaterialTheme.typography.titleLarge)
                                    Text(
                                        text = "${col.category} · Organizer: ${col.creatorName}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                StatusBadge(text = statusLabel, containerColor = badgeBg, contentColor = badgeFg)
                            }

                            Text(
                                text = col.description,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.fillMaxWidth(),
                            )

                            if (qrBitmap != null) {
                                Image(
                                    bitmap = qrBitmap.asImageBitmap(),
                                    contentDescription = "Collection QR Code",
                                    modifier = Modifier
                                        .size(216.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(Color.White)
                                        .padding(10.dp),
                                )
                            }

                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = col.shareUrl,
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    IconButton(
                                        onClick = {
                                            clipboard.setText(AnnotatedString(col.qrPayload))
                                            feedbackMessage = "Collection link copied to clipboard."
                                        },
                                        modifier = Modifier.size(28.dp),
                                    ) {
                                        Icon(Icons.Default.ContentCopy, contentDescription = "Copy link", modifier = Modifier.size(16.dp))
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedButton(
                                    modifier = Modifier.weight(1f),
                                    enabled = qrBitmap != null,
                                    onClick = {
                                        val bmp = qrBitmap ?: return@OutlinedButton
                                        val ok = QrShareHelper.shareQrBitmap(
                                            context = context,
                                            bitmap = bmp,
                                            title = col.title,
                                            caption = "Contribute to ${col.title} (${MoneyFormatter.format(col.targetAmountMinor)} target) on ConnectPay: ${col.qrPayload}",
                                        )
                                        if (!ok) {
                                            QrShareHelper.shareTextLink(
                                                context = context,
                                                title = col.title,
                                                text = "Contribute to ${col.title} on ConnectPay: ${col.qrPayload}",
                                            )
                                        }
                                    },
                                ) {
                                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Share QR")
                                }
                                OutlinedButton(
                                    modifier = Modifier.weight(1f),
                                    enabled = qrBitmap != null,
                                    onClick = {
                                        val bmp = qrBitmap ?: return@OutlinedButton
                                        val saved = QrShareHelper.saveQrToPictures(context, bmp, "ConnectPay_${col.title}")
                                        feedbackMessage = if (saved) {
                                            "Saved QR image to Pictures/ConnectPay."
                                        } else {
                                            "Could not save QR image."
                                        }
                                    },
                                ) {
                                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Save QR")
                                }
                            }

                            feedbackMessage?.let { msg ->
                                Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }

                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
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
                                CollectionMetric("Target", MoneyFormatter.format(col.targetAmountMinor))
                                CollectionMetric("Collected", MoneyFormatter.format(col.collectedAmountMinor))
                                CollectionMetric("Remaining", MoneyFormatter.format(col.remainingAmountMinor))
                            }
                            LinearProgressIndicator(
                                progress = { progress },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "${col.contributorCount} contributor${if (col.contributorCount == 1) "" else "s"} · ${col.contributionCount} contribution${if (col.contributionCount == 1) "" else "s"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = "Deadline: ${DateTimeFormatter.formatRelativeOrShort(col.expiresAtMillis)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (status == CollectionStatus.EXPIRED) semantic.danger else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (col.suggestedAmountMinor != null) {
                                Text(
                                    text = "Suggested contribution: ${MoneyFormatter.format(col.suggestedAmountMinor)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }

                data.actionError?.let { err ->
                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        ) {
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    }
                }

                if (data.canContribute) {
                    item {
                        PrimaryButton(
                            text = if (col.suggestedAmountMinor != null) {
                                "Contribute (Suggested ${MoneyFormatter.format(col.suggestedAmountMinor)})"
                            } else {
                                "Contribute Now"
                            },
                            onClick = { onContribute(col.id, qrToken) },
                        )
                    }
                } else if (data.isCreator && status == CollectionStatus.ACTIVE) {
                    item {
                        OutlinedButton(
                            onClick = { showCancelDialog = true },
                            enabled = !data.isCancelling,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = semantic.danger),
                            border = BorderStroke(1.dp, semantic.danger.copy(alpha = 0.55f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Default.Cancel, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (data.isCancelling) "Cancelling..." else "Cancel Collection")
                        }
                    }
                }

                item {
                    val ledgerTitle = if (data.isCreator) {
                        "All Contributions (${data.contributions.size})"
                    } else {
                        "Your Contributions & Receipts (${data.contributions.size})"
                    }
                    Text(ledgerTitle, style = MaterialTheme.typography.titleMedium)
                }

                if (!data.isCreator) {
                    item {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Default.VerifiedUser,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = "Privacy protected: only the organizer can see the full contributor list. You see your own receipts.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                if (data.contributions.isEmpty()) {
                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        ) {
                            Text(
                                text = if (data.isCreator) {
                                    "No contributions recorded yet. Share the QR code or collection link to begin collecting."
                                } else {
                                    "You have not contributed to this collection yet."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                } else {
                    items(data.contributions, key = { it.id }) { contrib ->
                        ContributionCard(contribution = contrib, showName = data.isCreator)
                    }
                }
            }
        }
    }

    if (showCancelDialog) {
        AlertDialog(
            onDismissRequest = { showCancelDialog = false },
            title = { Text("Cancel Group Collection?") },
            text = {
                Text(
                    "Once cancelled, no new contributions or QR payments will be accepted. Past contributions remain safely recorded.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    onClick = {
                        showCancelDialog = false
                        viewModel.cancelCollection()
                    },
                ) {
                    Text("Cancel Collection")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCancelDialog = false }) { Text("Keep Active") }
            },
        )
    }
}

@Composable
private fun CollectionMetric(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun ContributionCard(
    contribution: CollectionContribution,
    showName: Boolean,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = if (showName) contribution.contributorName else "Your Contribution",
                    style = MaterialTheme.typography.titleSmall,
                )
                if (!contribution.note.isNullOrBlank()) {
                    Text(
                        text = contribution.note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = "${DateTimeFormatter.formatRelativeOrShort(contribution.createdAtMillis)} · Tx ${contribution.transactionId.take(10)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = MoneyFormatter.format(contribution.amountMinor),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}
