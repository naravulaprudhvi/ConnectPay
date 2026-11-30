package com.connectpay.app.feature.home.presentation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.PersonSearch
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.connectpay.app.feature.authentication.domain.model.UserProfile
import com.connectpay.app.ui.components.ConnectPayTextField
import com.connectpay.app.ui.components.ConnectPayTopBar
import com.connectpay.app.ui.components.EmptyState
import com.connectpay.app.ui.components.UiStateHost
import com.connectpay.app.ui.components.UserAvatar

@Composable
fun ContactsScreen(
    viewModel: ContactsViewModel,
    onOpenChat: (conversationId: String) -> Unit,
    onSendMoney: (receiverId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showCreateGroupDialog by remember { mutableStateOf(false) }
    var groupTitle by remember { mutableStateOf("") }
    var selectedGroupMembers by remember { mutableStateOf(setOf<String>()) }
    var selectedProfileUser by remember { mutableStateOf<UserProfile?>(null) }

    val uiData = (state as? com.connectpay.app.core.common.UiState.Success)?.data
    val groupMemberCandidates = remember(uiData?.users, uiData?.exactSearchMatch) {
        (uiData?.users.orEmpty() + listOfNotNull(uiData?.exactSearchMatch)).distinctBy { it.uid }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            ConnectPayTopBar(
                title = "Contacts",
                actions = {
                    if (groupMemberCandidates.isNotEmpty()) {
                        IconButton(onClick = { showCreateGroupDialog = true }) {
                            Icon(Icons.Default.GroupAdd, contentDescription = "Create Group Chat")
                        }
                    }
                },
            )
        },
    ) { padding ->
        UiStateHost(state = state, onRetry = viewModel::retry, modifier = Modifier.padding(padding)) { data ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
            ) {
                ConnectPayTextField(
                    value = data.query,
                    onValueChange = viewModel::updateQuery,
                    label = "Find user on ConnectPay",
                    placeholder = "Enter exact username or email",
                    leadingIcon = { Icon(Icons.Default.PersonSearch, contentDescription = null) },
                    trailingIcon = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (data.isSearchingUser) {
                                CircularProgressIndicator(
                                    modifier = Modifier
                                        .padding(end = 8.dp)
                                        .size(18.dp),
                                    strokeWidth = 2.dp,
                                )
                            } else if (data.query.isNotBlank()) {
                                IconButton(onClick = viewModel::searchExactUser) {
                                    Icon(Icons.Default.Search, contentDescription = "Search exact user")
                                }
                            }
                            if (data.query.isNotEmpty()) {
                                IconButton(onClick = { viewModel.updateQuery("") }) {
                                    Icon(Icons.Default.Clear, contentDescription = "Clear search")
                                }
                            }
                        }
                    },
                    imeAction = ImeAction.Search,
                    onImeAction = viewModel::searchExactUser,
                    errorText = data.searchError,
                    modifier = Modifier.padding(top = 10.dp, bottom = 6.dp),
                )

                if (data.query.trim().length >= 2) {
                    Button(
                        onClick = viewModel::searchExactUser,
                        enabled = !data.isSearchingUser,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 10.dp),
                    ) {
                        if (data.isSearchingUser) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("Searching...")
                        } else {
                            Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Find User")
                        }
                    }
                } else {
                    Spacer(Modifier.size(4.dp))
                }

                if (data.isSearchingUser) {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "Searching registered ConnectPay users...",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                }

                data.searchError?.let { searchErr ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = searchErr,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = viewModel::searchExactUser) {
                                Text("Retry")
                            }
                        }
                    }
                }

                data.exactSearchMatch?.let { matchedUser ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp)
                            .clickable { selectedProfileUser = matchedUser },
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                        ),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            UserAvatar(displayName = matchedUser.username, photoUrl = matchedUser.photoUrl, size = 44.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = matchedUser.username,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "ConnectPay Member · Public profile",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            FilledTonalButton(
                                onClick = { selectedProfileUser = matchedUser },
                            ) {
                                Text("Profile")
                            }
                            Spacer(Modifier.width(6.dp))
                            FilledTonalIconButton(
                                onClick = { viewModel.openChatWith(matchedUser, onOpenChat) },
                                enabled = data.openingChatUserId != matchedUser.uid,
                            ) {
                                if (data.openingChatUserId == matchedUser.uid) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(
                                        Icons.AutoMirrored.Filled.Chat,
                                        contentDescription = "Start conversation with ${matchedUser.username}",
                                    )
                                }
                            }
                        }
                    }
                }

                if (data.searchNotFound) {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Text(
                            text = "No user found with exact username or email \"${data.query.trim()}\".",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(14.dp),
                        )
                    }
                }

                data.actionError?.let { error ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    ) {
                        Text(
                            text = error,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }

                if (data.users.isEmpty() && data.exactSearchMatch == null) {
                    EmptyState(
                        title = if (data.query.isBlank()) "Find anyone on ConnectPay" else "No matching recent chats",
                        message = if (data.query.isBlank()) {
                            "Search any registered user by exact username or email above to view their public profile and start chatting immediately."
                        } else {
                            "Tap Find User above to search all registered ConnectPay accounts by exact username or email."
                        },
                        icon = Icons.Default.People,
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(data.users, key = { it.uid }) { user ->
                            ContactCard(
                                user = user,
                                unreadCount = data.unreadByUserId[user.uid] ?: 0,
                                isOpeningChat = data.openingChatUserId == user.uid,
                                onOpenProfile = { selectedProfileUser = user },
                                onChat = { viewModel.openChatWith(user, onOpenChat) },
                                onPay = { onSendMoney(user.uid) },
                            )
                        }
                    }
                }
            }
        }
    }

    selectedProfileUser?.let { targetUser ->
        AlertDialog(
            onDismissRequest = { selectedProfileUser = null },
            title = { Text("ConnectPay Profile") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    UserAvatar(
                        displayName = targetUser.username,
                        photoUrl = targetUser.photoUrl,
                        size = 72.dp,
                    )
                    Text(
                        text = targetUser.username,
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text(
                        text = "ConnectPay Member · Public profile",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        selectedProfileUser = null
                        viewModel.openChatWith(targetUser, onOpenChat)
                    },
                ) {
                    Text("Start Conversation")
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = {
                        selectedProfileUser = null
                        onSendMoney(targetUser.uid)
                    },
                ) {
                    Text("Send Money")
                }
            },
        )
    }

    if (showCreateGroupDialog) {
        AlertDialog(
            onDismissRequest = { showCreateGroupDialog = false },
            title = { Text("New Group Conversation") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ConnectPayTextField(
                        value = groupTitle,
                        onValueChange = { groupTitle = it },
                        label = "Group Name",
                        placeholder = "e.g. Weekend Trip",
                    )
                    Text("Select members", style = MaterialTheme.typography.labelLarge)
                    LazyColumn(modifier = Modifier.heightIn(max = 240.dp)) {
                        items(groupMemberCandidates, key = { it.uid }) { user ->
                            val checked = user.uid in selectedGroupMembers
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selectedGroupMembers = if (checked) {
                                            selectedGroupMembers - user.uid
                                        } else {
                                            selectedGroupMembers + user.uid
                                        }
                                    }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = {
                                        selectedGroupMembers = if (checked) {
                                            selectedGroupMembers - user.uid
                                        } else {
                                            selectedGroupMembers + user.uid
                                        }
                                    },
                                )
                                Text(user.username, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = groupTitle.trim().length >= 2 && selectedGroupMembers.isNotEmpty(),
                    onClick = {
                        val titleToCreate = groupTitle
                        val membersToAdd = selectedGroupMembers.toList()
                        showCreateGroupDialog = false
                        groupTitle = ""
                        selectedGroupMembers = emptySet()
                        viewModel.createGroup(titleToCreate, membersToAdd, onOpenChat)
                    },
                ) {
                    Text("Create")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateGroupDialog = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun ContactCard(
    user: UserProfile,
    unreadCount: Int,
    isOpeningChat: Boolean,
    onOpenProfile: () -> Unit,
    onChat: () -> Unit,
    onPay: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenProfile),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            UserAvatar(displayName = user.username, photoUrl = user.photoUrl)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = user.username,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (unreadCount > 0) "$unreadCount unread message(s)" else "ConnectPay contact",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            BadgedBox(
                badge = {
                    if (unreadCount > 0) {
                        Badge {
                            Text(if (unreadCount > 99) "99+" else unreadCount.toString())
                        }
                    }
                },
            ) {
                FilledTonalIconButton(onClick = onChat, enabled = !isOpeningChat) {
                    if (isOpeningChat) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = "Chat with ${user.username}")
                    }
                }
            }
            Spacer(Modifier.width(6.dp))
            FilledTonalIconButton(onClick = onPay) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Pay ${user.username}")
            }
        }
    }
}
