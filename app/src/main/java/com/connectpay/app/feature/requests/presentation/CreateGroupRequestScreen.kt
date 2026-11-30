package com.connectpay.app.feature.requests.presentation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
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
import com.connectpay.app.ui.components.LoadingState
import com.connectpay.app.ui.components.PrimaryButton
import com.connectpay.app.ui.components.UserAvatar

@Composable
fun CreateGroupRequestScreen(
    viewModel: CreateGroupRequestViewModel,
    onBack: () -> Unit,
    onCreated: (requestId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Scaffold(
        modifier = modifier,
        topBar = { ConnectPayTopBar(title = "Request Money", onBack = onBack) },
    ) { padding ->
        if (state.isLoading) {
            LoadingState(modifier = Modifier.padding(padding))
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
            Text(
                text = "Group: ${state.groupTitle}",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )

            ConnectPayTextField(
                value = state.description,
                onValueChange = viewModel::updateDescription,
                label = "Payment Description",
                placeholder = "e.g. Team Dinner, Cab Split",
                imeAction = ImeAction.Next,
                enabled = !state.isSubmitting,
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Split Mode", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    RequestMode.entries.forEach { mode ->
                        FilterChip(
                            selected = state.mode == mode,
                            onClick = { viewModel.setMode(mode) },
                            label = { Text(mode.label) },
                        )
                    }
                }
                Text(
                    text = if (state.mode == RequestMode.EQUAL_SPLIT) {
                        "Total amount is divided equally to the exact paisa among selected members."
                    } else {
                        "Set a target total. Members can contribute any amount up to the remaining target."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            ConnectPayTextField(
                value = state.totalAmountInput,
                onValueChange = viewModel::updateTotalAmount,
                label = if (state.mode == RequestMode.EQUAL_SPLIT) "Total Amount (₹)" else "Target Amount (₹)",
                placeholder = "e.g. 1200.00",
                keyboardType = KeyboardType.Decimal,
                imeAction = ImeAction.Done,
                enabled = !state.isSubmitting,
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Select Participants", style = MaterialTheme.typography.titleSmall)
                state.members.forEach { member ->
                    val checked = member.uid in state.selectedMemberIds
                    val shareMinor = state.equalSplitPreview[member.uid]
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !state.isSubmitting) {
                                viewModel.toggleMember(member.uid)
                            },
                        shape = MaterialTheme.shapes.small,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { viewModel.toggleMember(member.uid) },
                            )
                            UserAvatar(displayName = member.username, photoUrl = member.photoUrl, size = 36.dp)
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(member.username, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    member.email,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (checked && shareMinor != null) {
                                Text(
                                    text = MoneyFormatter.format(shareMinor),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            }

            state.errorMessage?.let { err ->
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
                text = "Generate QR Payment Request (10 min)",
                loading = state.isSubmitting,
                onClick = { viewModel.submit(onCreated) },
            )
        }
    }
}
