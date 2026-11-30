package com.connectpay.app.feature.collections.presentation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.connectpay.app.core.common.MoneyFormatter
import com.connectpay.app.feature.collections.domain.model.CollectionStatus
import com.connectpay.app.feature.collections.domain.model.GroupCollection
import com.connectpay.app.ui.components.ConnectPayTextField
import com.connectpay.app.ui.components.ConnectPayTopBar
import com.connectpay.app.ui.components.EmptyState
import com.connectpay.app.ui.components.StatusBadge
import com.connectpay.app.ui.components.UiStateHost
import com.connectpay.app.ui.theme.LocalConnectPayColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CollectionsHubScreen(
    viewModel: CollectionsHubViewModel,
    onBack: () -> Unit,
    onCreateCollection: () -> Unit,
    onScanQr: () -> Unit,
    onOpenCollectionDetail: (collectionId: String) -> Unit,
    onOpenContribute: (collectionId: String, qrToken: String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Scaffold(
        modifier = modifier,
        topBar = {
            ConnectPayTopBar(
                title = "Group Collections",
                onBack = onBack,
                actions = {
                    IconButton(onClick = onScanQr) {
                        Icon(Icons.Default.QrCodeScanner, contentDescription = "Scan Collection QR")
                    }
                    IconButton(onClick = onCreateCollection) {
                        Icon(Icons.Default.Add, contentDescription = "New Collection")
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = onCreateCollection,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) {
                Icon(Icons.Default.Add, contentDescription = "Create Group Collection")
            }
        },
    ) { padding ->
        UiStateHost(state = state, onRetry = viewModel::retry, modifier = Modifier.padding(padding)) { data ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
            ) {
                ConnectPayTextField(
                    value = data.lookupInput,
                    onValueChange = viewModel::updateLookupInput,
                    label = "Open collection by link or ID",
                    placeholder = "Paste connectpay://collect?... or collection ID",
                    imeAction = ImeAction.Go,
                    onImeAction = {
                        viewModel.openByLinkOrId { id, token, canPay ->
                            if (canPay) onOpenContribute(id, token) else onOpenCollectionDetail(id)
                        }
                    },
                    errorText = data.lookupError,
                    enabled = !data.isLookingUp,
                    trailingIcon = {
                        if (data.isLookingUp) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else if (data.lookupInput.isNotBlank()) {
                            IconButton(
                                onClick = {
                                    viewModel.openByLinkOrId { id, token, canPay ->
                                        if (canPay) onOpenContribute(id, token) else onOpenCollectionDetail(id)
                                    }
                                },
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "Open collection")
                            }
                        }
                    },
                    modifier = Modifier.padding(top = 10.dp),
                )

                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CollectionFilter.entries.forEach { f ->
                        FilterChip(
                            selected = data.filter == f,
                            onClick = { viewModel.setFilter(f) },
                            label = { Text(f.label) },
                        )
                    }
                }

                if (data.collections.isEmpty()) {
                    EmptyState(
                        title = "No Group Collections yet",
                        message = "Create a collection for trips, college events, birthdays, or donations with a scannable QR code.",
                        icon = Icons.Default.Groups,
                        actionLabel = "Create Collection",
                        onAction = onCreateCollection,
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 80.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(data.collections, key = { it.id }) { collection ->
                            GroupCollectionCard(
                                collection = collection,
                                isCreator = collection.creatorId == data.currentUserId,
                                onClick = { onOpenCollectionDetail(collection.id) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupCollectionCard(
    collection: GroupCollection,
    isCreator: Boolean,
    onClick: () -> Unit,
) {
    val semantic = LocalConnectPayColors.current
    val effectiveStatus = collection.effectiveStatus()
    val (statusLabel, badgeBg, badgeFg) = when (effectiveStatus) {
        CollectionStatus.ACTIVE -> Triple("Active", semantic.warningContainer, semantic.warning)
        CollectionStatus.COMPLETED -> Triple("Completed", semantic.successContainer, semantic.success)
        CollectionStatus.EXPIRED -> Triple("Expired", semantic.dangerContainer, semantic.danger)
        CollectionStatus.CANCELLED -> Triple("Cancelled", semantic.dangerContainer, semantic.danger)
    }
    val progress = if (collection.targetAmountMinor > 0L) {
        (collection.collectedAmountMinor.toFloat() / collection.targetAmountMinor.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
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
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = collection.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = buildString {
                            append(collection.category)
                            append(" · ")
                            append(if (isCreator) "Organized by you" else "By ${collection.creatorName}")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                StatusBadge(text = statusLabel, containerColor = badgeBg, contentColor = badgeFg)
            }

            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth(),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${MoneyFormatter.format(collection.collectedAmountMinor)} raised of ${MoneyFormatter.format(collection.targetAmountMinor)}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = "${collection.contributorCount} contributor${if (collection.contributorCount == 1) "" else "s"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
