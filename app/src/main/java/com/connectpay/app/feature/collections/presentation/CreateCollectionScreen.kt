package com.connectpay.app.feature.collections.presentation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.connectpay.app.feature.collections.domain.model.CollectionVisibility
import com.connectpay.app.ui.components.ConnectPayTextField
import com.connectpay.app.ui.components.ConnectPayTopBar
import com.connectpay.app.ui.components.PrimaryButton

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CreateCollectionScreen(
    viewModel: CreateCollectionViewModel,
    onBack: () -> Unit,
    onCreated: (collectionId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Scaffold(
        modifier = modifier,
        topBar = { ConnectPayTopBar(title = "New Group Collection", onBack = onBack) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ConnectPayTextField(
                value = state.title,
                onValueChange = viewModel::updateTitle,
                label = "Collection Title",
                placeholder = "e.g. College Event Donation",
                imeAction = ImeAction.Next,
                enabled = !state.isSubmitting,
            )

            ConnectPayTextField(
                value = state.description,
                onValueChange = viewModel::updateDescription,
                label = "Description",
                placeholder = "What is this collection raising funds for?",
                imeAction = ImeAction.Next,
                enabled = !state.isSubmitting,
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Category", style = MaterialTheme.typography.titleSmall)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    CreateCollectionViewModel.CATEGORIES.forEach { cat ->
                        FilterChip(
                            selected = state.category == cat,
                            onClick = { viewModel.updateCategory(cat) },
                            label = { Text(cat) },
                        )
                    }
                }
            }

            ConnectPayTextField(
                value = state.targetAmountInput,
                onValueChange = viewModel::updateTargetAmount,
                label = "Target Amount (₹)",
                placeholder = "e.g. 5000.00",
                keyboardType = KeyboardType.Decimal,
                imeAction = ImeAction.Next,
                enabled = !state.isSubmitting,
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf("500.00", "5000.00", "10000.00", "25000.00").forEach { preset ->
                    AssistChip(
                        onClick = { viewModel.updateTargetAmount(preset) },
                        label = { Text("₹$preset") },
                    )
                }
            }

            ConnectPayTextField(
                value = state.suggestedAmountInput,
                onValueChange = viewModel::updateSuggestedAmount,
                label = "Optional Suggested Contribution (₹)",
                placeholder = "Leave blank for any contribution amount",
                keyboardType = KeyboardType.Decimal,
                imeAction = ImeAction.Done,
                enabled = !state.isSubmitting,
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Collection Deadline", style = MaterialTheme.typography.titleSmall)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    DeadlinePreset.entries.forEach { preset ->
                        FilterChip(
                            selected = state.deadlinePreset == preset,
                            onClick = { viewModel.selectDeadline(preset) },
                            label = { Text(preset.label) },
                        )
                    }
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Visibility & Sharing", style = MaterialTheme.typography.titleSmall)
                    CollectionVisibility.entries.forEach { vis ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !state.isSubmitting) {
                                    viewModel.selectVisibility(vis)
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = state.visibility == vis,
                                onClick = { viewModel.selectVisibility(vis) },
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(vis.label, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    vis.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Keep contributor list private", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "Contributors see only their own receipts",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = state.hideContributorNamesFromOthers,
                            onCheckedChange = viewModel::togglePrivacy,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Limit to 1 contribution per account", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "Prevents accidental duplicate QR payments",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = state.preventDuplicateContributions,
                            onCheckedChange = viewModel::togglePreventDuplicate,
                        )
                    }
                }
            }

            if (state.knownContacts.isNotEmpty()) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text("Optional Invited Members", style = MaterialTheme.typography.titleSmall)
                        state.knownContacts.forEach { contact ->
                            val selected = contact.uid in state.selectedMemberIds
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { viewModel.toggleMember(contact.uid) },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = selected,
                                    onCheckedChange = { viewModel.toggleMember(contact.uid) },
                                )
                                Text(contact.username, style = MaterialTheme.typography.bodyMedium)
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
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            PrimaryButton(
                text = "Create Group Collection & QR",
                loading = state.isSubmitting,
                onClick = { viewModel.submit(onCreated) },
            )
        }
    }
}
