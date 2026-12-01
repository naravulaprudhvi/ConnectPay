package com.connectpay.app.feature.profile.presentation

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.connectpay.app.core.common.DateTimeFormatter
import com.connectpay.app.ui.components.ConnectPayTextField
import com.connectpay.app.ui.components.ConnectPayTopBar
import com.connectpay.app.ui.components.StatusBadge
import com.connectpay.app.ui.components.UiStateHost
import com.connectpay.app.ui.components.UserAvatar
import com.connectpay.app.ui.theme.LocalConnectPayColors

@Composable
fun ProfileScreen(
    viewModel: ProfileViewModel,
    onOpenSettings: () -> Unit,
    onOpenNotifications: () -> Unit,
    onOpenTransactions: () -> Unit,
    onOpenPro: () -> Unit = {},
    onLogout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    val semantic = LocalConnectPayColors.current

    var showEditNameDialog by remember { mutableStateOf(false) }
    var showLogoutDialog by remember { mutableStateOf(false) }
    var draftName by remember { mutableStateOf("") }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) viewModel.updatePhoto(uri)
    }

    Scaffold(modifier = modifier, topBar = { ConnectPayTopBar(title = "Profile") }) { padding ->
        UiStateHost(state = state, onRetry = viewModel::retry, modifier = Modifier.padding(padding)) { data ->
            val profile = data.profile
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(contentAlignment = Alignment.BottomEnd) {
                            UserAvatar(
                                displayName = profile?.username ?: "User",
                                photoUrl = profile?.photoUrl,
                                size = 84.dp,
                            )
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .size(28.dp)
                                    .clickable(enabled = !data.isUpdating && !data.isPreviewMode) {
                                        photoPicker.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                        )
                                    },
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    if (data.isUpdating) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp,
                                            color = MaterialTheme.colorScheme.onPrimary,
                                        )
                                    } else {
                                        Icon(
                                            Icons.Default.CameraAlt,
                                            contentDescription = "Change profile photo",
                                            tint = MaterialTheme.colorScheme.onPrimary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }
                        }

                        val isProActive = profile?.isProActive() == true
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = profile?.username ?: "ConnectPay User",
                                style = MaterialTheme.typography.titleLarge,
                            )
                            if (isProActive) {
                                StatusBadge(
                                    text = "PRO",
                                    containerColor = Color(0xFFFEF3C7),
                                    contentColor = Color(0xFF92400E),
                                )
                            }
                            if (profile != null && !data.isPreviewMode) {
                                IconButton(
                                    onClick = {
                                        draftName = profile.username
                                        showEditNameDialog = true
                                    },
                                ) {
                                    Icon(Icons.Default.Edit, contentDescription = "Edit username", modifier = Modifier.size(18.dp))
                                }
                            }
                        }

                        Text(
                            text = profile?.email ?: "",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        if (profile != null) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = "UID: ${profile.uid.take(12)}...",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                IconButton(
                                    onClick = { clipboard.setText(AnnotatedString(profile.uid)) },
                                    modifier = Modifier.size(24.dp),
                                ) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = "Copy UID", modifier = Modifier.size(14.dp))
                                }
                            }
                        }
                    }
                }

                data.feedbackMessage?.let { msg ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = if (data.isError) {
                                MaterialTheme.colorScheme.errorContainer
                            } else {
                                MaterialTheme.colorScheme.primaryContainer
                            },
                        ),
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (data.isError) {
                                MaterialTheme.colorScheme.onErrorContainer
                            } else {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            },
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    val proSubtitle = when {
                        profile?.isProActive() == true -> {
                            val rem = DateTimeFormatter.formatExpiryRemaining(profile.subscriptionExpiresAtMillis)
                            "Pro Active${rem?.let { " · $it" } ?: ""} · Manage or renew"
                        }
                        profile?.subscriptionExpiresAtMillis != null ->
                            "Expired · Renew for ₹1 (30 days)"
                        else -> "Upgrade for ₹1 · 30-day demo pass"
                    }
                    Column {
                        ProfileMenuRow(
                            icon = Icons.Default.WorkspacePremium,
                            title = "ConnectPay Pro",
                            subtitle = proSubtitle,
                            onClick = onOpenPro,
                        )
                        HorizontalDivider()
                        ProfileMenuRow(
                            icon = Icons.Default.Notifications,
                            title = "Notifications",
                            subtitle = "View alerts and message/payment history",
                            onClick = onOpenNotifications,
                        )
                        HorizontalDivider()
                        ProfileMenuRow(
                            icon = Icons.Default.History,
                            title = "Transaction History",
                            subtitle = "Permanent simulated ledger records",
                            onClick = onOpenTransactions,
                        )
                        HorizontalDivider()
                        ProfileMenuRow(
                            icon = Icons.Default.Settings,
                            title = "Settings",
                            subtitle = "Theme, notification privacy, account info",
                            onClick = onOpenSettings,
                        )
                    }
                }

                OutlinedButton(
                    onClick = { showLogoutDialog = true },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Log out")
                }
            }
        }
    }

    if (showEditNameDialog) {
        AlertDialog(
            onDismissRequest = { showEditNameDialog = false },
            title = { Text("Edit Username") },
            text = {
                ConnectPayTextField(
                    value = draftName,
                    onValueChange = { draftName = it },
                    label = "Username (3-30 chars)",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showEditNameDialog = false
                        viewModel.updateUsername(draftName)
                    },
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showEditNameDialog = false }) { Text("Cancel") }
            },
        )
    }

    if (showLogoutDialog) {
        AlertDialog(
            onDismissRequest = { showLogoutDialog = false },
            title = { Text("Log out?") },
            text = { Text("This device's push notification token will be detached from your account.") },
            confirmButton = {
                Button(
                    onClick = {
                        showLogoutDialog = false
                        onLogout()
                    },
                ) {
                    Text("Log out")
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutDialog = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun ProfileMenuRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
