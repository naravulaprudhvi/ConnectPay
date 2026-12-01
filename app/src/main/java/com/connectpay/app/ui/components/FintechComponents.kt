package com.connectpay.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.connectpay.app.core.common.DateTimeFormatter
import com.connectpay.app.core.common.MoneyFormatter
import com.connectpay.app.feature.transactions.domain.model.TransactionStatus
import com.connectpay.app.feature.transactions.domain.model.TransactionType
import com.connectpay.app.feature.transactions.domain.model.WalletTransaction
import com.connectpay.app.ui.theme.LocalConnectPayColors

@Composable
fun UserAvatar(
    displayName: String,
    photoUrl: String?,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
) {
    val semantic = LocalConnectPayColors.current
    val initial = displayName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(semantic.avatarBg),
        contentAlignment = Alignment.Center,
    ) {
        if (!photoUrl.isNullOrBlank()) {
            AsyncImage(
                model = photoUrl,
                contentDescription = displayName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        } else {
            Text(
                text = initial,
                color = Color.White,
                style = if (size >= 56.dp) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
fun WalletBalanceCard(
    balanceMinor: Long?,
    currencyCode: String,
    modifier: Modifier = Modifier,
    isInitializing: Boolean = false,
    errorText: String? = null,
    subtitle: String = "DEMO WALLET — TEST FUNDS",
    actions: @Composable RowScope.() -> Unit = {},
) {
    val semantic = LocalConnectPayColors.current
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, semantic.walletBorder),
        colors = CardDefaults.cardColors(containerColor = semantic.walletSurface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = Color.White.copy(alpha = 0.12f),
                ) {
                    Text(
                        text = subtitle,
                        color = Color.White.copy(alpha = 0.9f),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                Icon(
                    imageVector = Icons.Default.AccountBalanceWallet,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.8f),
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Available balance",
                    color = Color.White.copy(alpha = 0.78f),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = when {
                        balanceMinor != null -> MoneyFormatter.format(balanceMinor, currencyCode)
                        isInitializing -> "Initializing..."
                        errorText != null -> "Unavailable"
                        else -> "Loading..."
                    },
                    color = Color.White,
                    style = MaterialTheme.typography.displaySmall,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                content = actions,
            )
        }
    }
}

@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = title, style = MaterialTheme.typography.titleMedium)
        if (actionLabel != null && onAction != null) {
            TextButton(onClick = onAction) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
fun StatusBadge(
    text: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = containerColor,
    ) {
        Text(
            text = text,
            color = contentColor,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@Composable
fun TransactionRow(
    transaction: WalletTransaction,
    currentUserId: String,
    counterpartyName: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val semantic = LocalConnectPayColors.current
    val isDemoCredit = transaction.type == TransactionType.DEMO_CREDIT
    val isOutgoing = !isDemoCredit && transaction.senderId == currentUserId
    val signedAmount = if (isOutgoing) -transaction.amountMinor else transaction.amountMinor
    val (statusText, badgeBg, badgeFg) = when (transaction.status) {
        TransactionStatus.COMPLETED -> Triple("Completed", semantic.successContainer, semantic.success)
        TransactionStatus.PENDING -> Triple("Pending", semantic.warningContainer, semantic.warning)
        TransactionStatus.FAILED -> Triple("Failed", semantic.dangerContainer, semantic.danger)
    }
    val titleText = when {
        isDemoCredit -> transaction.description?.takeIf { it.isNotBlank() } ?: "Demo Wallet Credit"
        transaction.type == TransactionType.PRO_SUBSCRIPTION ->
            transaction.description?.takeIf { it.isNotBlank() } ?: "ConnectPay Pro (Demo)"
        transaction.type == TransactionType.GROUP_COLLECTION_CONTRIBUTION && isOutgoing ->
            transaction.description?.takeIf { it.isNotBlank() } ?: "Collection payment to $counterpartyName"
        transaction.type == TransactionType.GROUP_COLLECTION_CONTRIBUTION ->
            "Collection contribution from $counterpartyName"
        transaction.type == TransactionType.GROUP_REQUEST_PAYMENT && isOutgoing ->
            "Group request paid to $counterpartyName"
        transaction.type == TransactionType.GROUP_REQUEST_PAYMENT ->
            "Group payment from $counterpartyName"
        isOutgoing -> "Sent to $counterpartyName"
        else -> "Received from $counterpartyName"
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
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
            Surface(
                shape = CircleShape,
                color = if (isOutgoing) semantic.dangerContainer else semantic.successContainer,
                modifier = Modifier.size(38.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isOutgoing) {
                            Icons.AutoMirrored.Filled.CallMade
                        } else {
                            Icons.AutoMirrored.Filled.CallReceived
                        },
                        contentDescription = null,
                        tint = if (isOutgoing) semantic.danger else semantic.success,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = titleText,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitleNote = buildString {
                    append(DateTimeFormatter.formatRelativeOrShort(transaction.createdAtMillis))
                    if (!transaction.description.isNullOrBlank() && !isDemoCredit &&
                        transaction.type != TransactionType.GROUP_COLLECTION_CONTRIBUTION
                    ) {
                        append(" · ")
                        append(transaction.description)
                    }
                    if (transaction.isTestTransaction) {
                        append(" · Test Funds")
                    }
                }
                Text(
                    text = subtitleNote,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                    text = MoneyFormatter.format(signedAmount, includeSign = true),
                    style = MaterialTheme.typography.titleSmall,
                    color = if (isOutgoing) MaterialTheme.colorScheme.onSurface else semantic.success,
                )
                StatusBadge(text = statusText, containerColor = badgeBg, contentColor = badgeFg)
            }
        }
    }
}
