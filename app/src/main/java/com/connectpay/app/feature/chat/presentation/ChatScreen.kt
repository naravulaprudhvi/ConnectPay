package com.connectpay.app.feature.chat.presentation

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachMoney
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.connectpay.app.core.common.DateTimeFormatter
import com.connectpay.app.core.common.MoneyFormatter
import com.connectpay.app.core.common.UiState
import com.connectpay.app.feature.chat.domain.model.Message
import com.connectpay.app.feature.chat.domain.model.MessageStatus
import com.connectpay.app.feature.notifications.data.NotificationHelper
import com.connectpay.app.feature.requests.domain.model.GroupPaymentRequest
import com.connectpay.app.feature.requests.domain.model.RequestStatus
import com.connectpay.app.ui.components.ConnectPayTopBar
import com.connectpay.app.ui.components.EmptyState
import com.connectpay.app.ui.components.StatusBadge
import com.connectpay.app.ui.components.UiStateHost
import com.connectpay.app.ui.components.UserAvatar
import com.connectpay.app.ui.theme.LocalConnectPayColors

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    onBack: () -> Unit,
    onSendMoney: (receiverId: String) -> Unit,
    onCreateGroupRequest: (conversationId: String) -> Unit,
    onOpenGroupRequest: (requestId: String) -> Unit,
    onOpenPro: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val data = (state as? UiState.Success)?.data
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner, data?.conversationId) {
        val cid = data?.conversationId
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    viewModel.setConversationVisible(true)
                    if (!cid.isNullOrBlank()) {
                        NotificationHelper.cancelConversationNotifications(context, cid)
                    }
                }
                Lifecycle.Event.ON_PAUSE -> viewModel.setConversationVisible(false)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val topBarTitle = when {
        data == null -> "Chat"
        data.isGroup -> data.conversation?.title ?: "Group Chat"
        else -> data.otherUser?.username ?: "Chat"
    }

    var draftText by rememberSaveable { mutableStateOf("") }
    var selectedImageUri by remember { mutableStateOf<Uri?>(null) }
    var previewImageUrl by remember { mutableStateOf<String?>(null) }
    var showGroupInfo by remember { mutableStateOf(false) }
    var showChatManagementMenu by remember { mutableStateOf(false) }
    var showClearHistoryDialog by remember { mutableStateOf(false) }
    var showChatInsightsDialog by remember { mutableStateOf(false) }
    var upgradeFeaturePrompt by remember { mutableStateOf<String?>(null) }
    var selectedMessageForOptions by remember { mutableStateOf<Message?>(null) }
    var messageToConfirmDeleteEveryone by remember { mutableStateOf<Message?>(null) }
    val composerFocusRequester = remember { FocusRequester() }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) selectedImageUri = uri
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            ConnectPayTopBar(
                title = topBarTitle,
                onBack = onBack,
                actions = {
                    if (data?.isGroup == true) {
                        IconButton(onClick = { onCreateGroupRequest(data.conversationId) }) {
                            Icon(Icons.Default.QrCode2, contentDescription = "Request Money (QR)")
                        }
                        IconButton(onClick = { showGroupInfo = true }) {
                            Icon(Icons.Default.Info, contentDescription = "Group Info")
                        }
                    } else {
                        val otherId = data?.otherUserId
                        if (!otherId.isNullOrBlank()) {
                            IconButton(onClick = { onSendMoney(otherId) }) {
                                Icon(Icons.Default.AttachMoney, contentDescription = "Send money")
                            }
                        }
                        if (data?.otherUser != null) {
                            Box(modifier = Modifier.padding(end = 4.dp)) {
                                UserAvatar(
                                    displayName = data.otherUser.username,
                                    photoUrl = data.otherUser.photoUrl,
                                    size = 34.dp,
                                )
                            }
                        }
                    }
                    if (data != null) {
                        Box {
                            IconButton(onClick = { showChatManagementMenu = true }) {
                                Icon(Icons.Default.MoreVert, contentDescription = "Chat Management")
                            }
                            DropdownMenu(
                                expanded = showChatManagementMenu,
                                onDismissRequest = { showChatManagementMenu = false },
                            ) {
                                DropdownMenuItem(
                                    leadingIcon = { Icon(Icons.Default.CleaningServices, contentDescription = null) },
                                    text = { Text("Clear chat history (PRO)") },
                                    onClick = {
                                        showChatManagementMenu = false
                                        if (data.isCurrentUserProActive) {
                                            showClearHistoryDialog = true
                                        } else {
                                            upgradeFeaturePrompt = "Clear complete chat history"
                                        }
                                    },
                                )
                                DropdownMenuItem(
                                    leadingIcon = { Icon(Icons.Default.WorkspacePremium, contentDescription = null) },
                                    text = { Text("Chat insights & export (PRO)") },
                                    onClick = {
                                        showChatManagementMenu = false
                                        if (data.isCurrentUserProActive) {
                                            showChatInsightsDialog = true
                                        } else {
                                            upgradeFeaturePrompt = "Pro chat management & summary"
                                        }
                                    },
                                )
                            }
                        }
                    }
                },
            )
        },
    ) { padding ->
        UiStateHost(
            state = state,
            onRetry = viewModel::retry,
            modifier = Modifier.padding(padding),
        ) { chatData ->
            val listState = rememberLazyListState()
            val imeVisible = WindowInsets.isImeVisible
            val lastMessageId = chatData.messages.lastOrNull()?.id

            LaunchedEffect(chatData.messages.size, lastMessageId, imeVisible) {
                if (chatData.messages.isNotEmpty()) {
                    listState.animateScrollToItem(chatData.messages.lastIndex)
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .imePadding()
                    .navigationBarsPadding(),
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Schedule,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = if (chatData.isGroup) {
                                "${chatData.conversation?.participantIds?.size ?: 0} members · Messages auto-delete after 15 days"
                            } else {
                                "Messages auto-delete 15 days after creation. Payments remain permanent."
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                }

                if (chatData.isGroup && chatData.groupRequests.isNotEmpty()) {
                    LazyRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(chatData.groupRequests, key = { it.id }) { req ->
                            GroupRequestMiniCard(
                                request = req,
                                onClick = { onOpenGroupRequest(req.id) },
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    if (chatData.messages.isEmpty()) {
                        EmptyState(
                            title = "Start the conversation",
                            message = if (chatData.isGroup) {
                                "Send a message or tap the QR icon above to request money from the group."
                            } else {
                                "Send a message or photo to ${chatData.otherUser?.username ?: "your contact"}."
                            },
                            icon = Icons.AutoMirrored.Filled.Chat,
                        )
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(chatData.messages, key = { it.id }) { message ->
                                val senderName = chatData.memberDirectory[message.senderId]?.username
                                val groupOtherCount = ((chatData.conversation?.participantIds?.size ?: 1) - 1)
                                    .coerceAtLeast(1)
                                MessageBubble(
                                    message = message,
                                    isMine = message.senderId == chatData.currentUserId,
                                    isGroup = chatData.isGroup,
                                    senderName = senderName,
                                    groupOtherCount = groupOtherCount,
                                    onImageClick = { url -> previewImageUrl = url },
                                    onLongPress = { selectedMessageForOptions = message },
                                )
                            }
                        }
                    }
                }

                chatData.sendError?.let { error ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = error,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = viewModel::clearSendError,
                                modifier = Modifier.size(24.dp),
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Dismiss", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }

                selectedImageUri?.let { uri ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            AsyncImage(
                                model = uri,
                                contentDescription = "Selected photo",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(RoundedCornerShape(10.dp)),
                            )
                            Text(
                                text = "Image attached",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = { selectedImageUri = null }) {
                                Icon(Icons.Default.Close, contentDescription = "Remove image")
                            }
                        }
                    }
                }

                val submitCurrentDraft = {
                    val textToSend = draftText
                    val imageToSend = selectedImageUri
                    if (textToSend.isNotBlank() || imageToSend != null) {
                        // Clear only the draft immediately without disabling or unfocusing the input field
                        // so the keyboard stays open for continuous typing.
                        draftText = ""
                        selectedImageUri = null
                        viewModel.sendMessage(
                            content = textToSend,
                            imageUri = imageToSend,
                            onFailure = {
                                if (draftText.isEmpty()) draftText = textToSend
                            },
                        )
                    }
                }

                Surface(tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        IconButton(
                            onClick = {
                                imagePicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                )
                            },
                        ) {
                            Icon(Icons.Default.Image, contentDescription = "Attach image")
                        }
                        OutlinedTextField(
                            value = draftText,
                            onValueChange = { draftText = it },
                            placeholder = { Text("Message...") },
                            maxLines = 4,
                            shape = RoundedCornerShape(22.dp),
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.Sentences,
                                imeAction = ImeAction.Send,
                            ),
                            keyboardActions = KeyboardActions(
                                onSend = { submitCurrentDraft() },
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .focusRequester(composerFocusRequester),
                        )
                        Spacer(Modifier.width(8.dp))
                        FilledIconButton(
                            onClick = submitCurrentDraft,
                            enabled = draftText.isNotBlank() || selectedImageUri != null,
                            modifier = Modifier.size(48.dp),
                        ) {
                            if (chatData.isSending) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                            } else {
                                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
                            }
                        }
                    }
                }
            }
        }
    }

    if (selectedMessageForOptions != null && data != null) {
        val targetMsg = selectedMessageForOptions!!
        val canDeleteForEveryone = targetMsg.senderId == data.currentUserId && !targetMsg.deletedForEveryone
        AlertDialog(
            onDismissRequest = { selectedMessageForOptions = null },
            title = { Text("Message options") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (targetMsg.content.isNotBlank()) {
                        Text(
                            text = targetMsg.content,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                        HorizontalDivider()
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable {
                                selectedMessageForOptions = null
                                viewModel.deleteForMe(targetMsg.id)
                            }
                            .padding(vertical = 12.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = null)
                        Column {
                            Text("Delete for me", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "Removes this message from your view only.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (canDeleteForEveryone) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.small)
                                .clickable {
                                    selectedMessageForOptions = null
                                    if (data.isCurrentUserProActive) {
                                        messageToConfirmDeleteEveryone = targetMsg
                                    } else {
                                        upgradeFeaturePrompt = "Delete messages for everyone"
                                    }
                                }
                                .padding(vertical = 12.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        "Delete for everyone",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                    StatusBadge(
                                        text = "PRO",
                                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                                        contentColor = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                Text(
                                    text = if (data.isCurrentUserProActive) {
                                        "Removes this message for all participants."
                                    } else {
                                        "ConnectPay Pro feature (₹1 / 30 days)."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedMessageForOptions = null }) {
                    Text("Close")
                }
            },
        )
    }

    if (messageToConfirmDeleteEveryone != null) {
        val targetMsg = messageToConfirmDeleteEveryone!!
        AlertDialog(
            onDismissRequest = { messageToConfirmDeleteEveryone = null },
            title = { Text("Delete message for everyone?") },
            text = {
                Text(
                    "This message will be replaced with \"This message was deleted\" for all participants in this conversation.",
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
                        messageToConfirmDeleteEveryone = null
                        viewModel.deleteForEveryone(targetMsg.id)
                    },
                ) {
                    Text("Delete for everyone")
                }
            },
            dismissButton = {
                TextButton(onClick = { messageToConfirmDeleteEveryone = null }) {
                    Text("Cancel")
                }
            },
        )
    }

    if (showClearHistoryDialog && data != null) {
        AlertDialog(
            onDismissRequest = { showClearHistoryDialog = false },
            title = { Text("Clear complete chat history?") },
            text = {
                Text(
                    "All existing messages in this conversation will be cleared from your view. Your transaction history and the other participant's copy are not affected.",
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
                        showClearHistoryDialog = false
                        viewModel.clearChatHistory()
                    },
                ) {
                    Text("Clear History")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearHistoryDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    if (showChatInsightsDialog && data != null) {
        val visibleMessages = data.messages
        val sentByMe = visibleMessages.count { it.senderId == data.currentUserId }
        val photoCount = visibleMessages.count { !it.imageUrl.isNullOrBlank() && !it.deletedForEveryone }
        val transcript = remember(visibleMessages, data.memberDirectory, data.currentUserId) {
            visibleMessages.joinToString("\n") { msg ->
                val who = if (msg.senderId == data.currentUserId) {
                    "You"
                } else {
                    data.memberDirectory[msg.senderId]?.username ?: "Contact"
                }
                val time = DateTimeFormatter.formatMessageTime(msg.sentAtMillis)
                "[$time] $who: ${msg.content}"
            }
        }
        AlertDialog(
            onDismissRequest = { showChatInsightsDialog = false },
            title = { Text("Chat Insights (ConnectPay Pro)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Visible messages: ${visibleMessages.size}", style = MaterialTheme.typography.bodyMedium)
                    Text("Messages sent by you: $sentByMe", style = MaterialTheme.typography.bodyMedium)
                    Text("Photos shared: $photoCount", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Retention: Messages auto-delete 15 days after creation. Wallet & transaction records remain permanent.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = transcript.isNotBlank(),
                    onClick = {
                        clipboard.setText(AnnotatedString(transcript))
                        showChatInsightsDialog = false
                    },
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Copy Summary")
                }
            },
            dismissButton = {
                TextButton(onClick = { showChatInsightsDialog = false }) {
                    Text("Close")
                }
            },
        )
    }

    upgradeFeaturePrompt?.let { featureName ->
        AlertDialog(
            onDismissRequest = { upgradeFeaturePrompt = null },
            icon = {
                Icon(
                    imageVector = Icons.Default.WorkspacePremium,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            },
            title = { Text("ConnectPay Pro Required") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "\"$featureName\" is a ConnectPay Pro feature.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = "Upgrade to ConnectPay Pro for ₹1 (30-day simulated demo subscription) to unlock Delete for Everyone, Clear Complete Chat History, Profile Pro Badge, and Chat Management.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        upgradeFeaturePrompt = null
                        onOpenPro()
                    },
                ) {
                    Text("Upgrade to Pro (₹1)")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { upgradeFeaturePrompt = null }) {
                    Text("Not Now")
                }
            },
        )
    }

    if (showGroupInfo && data != null) {
        AlertDialog(
            onDismissRequest = { showGroupInfo = false },
            title = { Text(data.conversation?.title ?: "Group Info") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "${data.conversation?.participantIds?.size ?: 0} members",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    data.conversation?.participantIds.orEmpty().forEach { uid ->
                        val member = data.memberDirectory[uid]
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            UserAvatar(
                                displayName = member?.username ?: "Member",
                                photoUrl = member?.photoUrl,
                                size = 32.dp,
                            )
                            Text(
                                text = (member?.username ?: uid) + if (uid == data.currentUserId) " (You)" else "",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showGroupInfo = false
                        onCreateGroupRequest(data.conversationId)
                    },
                ) {
                    Text("Request Money")
                }
            },
            dismissButton = {
                TextButton(onClick = { showGroupInfo = false }) { Text("Close") }
            },
        )
    }

    previewImageUrl?.let { url ->
        Dialog(onDismissRequest = { previewImageUrl = null }) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.Black),
            ) {
                AsyncImage(
                    model = url,
                    contentDescription = "Full image",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 460.dp),
                )
                IconButton(
                    onClick = { previewImageUrl = null },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .background(Color.Black.copy(alpha = 0.5f), CircleShape),
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Close preview", tint = Color.White)
                }
            }
        }
    }
}

@Composable
private fun GroupRequestMiniCard(
    request: GroupPaymentRequest,
    onClick: () -> Unit,
) {
    val semantic = LocalConnectPayColors.current
    val now = System.currentTimeMillis()
    val effectiveStatus = when {
        request.status == RequestStatus.COMPLETED -> RequestStatus.COMPLETED
        request.status == RequestStatus.EXPIRED || now > request.expiresAtMillis -> RequestStatus.EXPIRED
        else -> RequestStatus.ACTIVE
    }
    val (label, bg, fg) = when (effectiveStatus) {
        RequestStatus.COMPLETED -> Triple("Completed", semantic.successContainer, semantic.success)
        RequestStatus.EXPIRED -> Triple("Expired", semantic.dangerContainer, semantic.danger)
        RequestStatus.ACTIVE -> Triple("Active QR", semantic.warningContainer, semantic.warning)
    }
    Card(
        modifier = Modifier
            .width(230.dp)
            .clickable(onClick = onClick),
        shape = MaterialTheme.shapes.small,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = request.description,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(6.dp))
                StatusBadge(text = label, containerColor = bg, contentColor = fg)
            }
            Text(
                text = "${MoneyFormatter.format(request.collectedAmountMinor)} / ${MoneyFormatter.format(request.totalAmountMinor)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = "Tap to view QR & statuses",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(
    message: Message,
    isMine: Boolean,
    isGroup: Boolean,
    senderName: String?,
    groupOtherCount: Int,
    onImageClick: (String) -> Unit,
    onLongPress: () -> Unit,
) {
    val semantic = LocalConnectPayColors.current
    val containerColor = if (isMine) semantic.sentBubble else semantic.receivedBubble
    val contentColor = if (isMine) semantic.onSentBubble else semantic.onReceivedBubble
    val shape = RoundedCornerShape(
        topStart = 14.dp,
        topEnd = 14.dp,
        bottomStart = if (isMine) 14.dp else 4.dp,
        bottomEnd = if (isMine) 4.dp else 14.dp,
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isMine) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            color = containerColor,
            contentColor = contentColor,
            shape = shape,
            tonalElevation = if (isMine) 0.dp else 1.dp,
            modifier = Modifier
                .widthIn(max = 290.dp)
                .clip(shape)
                .combinedClickable(
                    onClick = {},
                    onLongClick = onLongPress,
                ),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (isGroup && !isMine && !senderName.isNullOrBlank()) {
                    Text(
                        text = senderName,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (message.deletedForEveryone) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Block,
                            contentDescription = null,
                            tint = contentColor.copy(alpha = 0.72f),
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = Message.DELETED_FOR_EVERYONE_PLACEHOLDER,
                            style = MaterialTheme.typography.bodyMedium.copy(fontStyle = FontStyle.Italic),
                            color = contentColor.copy(alpha = 0.78f),
                        )
                    }
                } else {
                    if (!message.imageUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = message.imageUrl,
                            contentDescription = "Shared photo",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 120.dp, max = 220.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onImageClick(message.imageUrl) },
                        )
                    }
                    if (message.content.isNotBlank()) {
                        Text(
                            text = message.content,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                Row(
                    modifier = Modifier.align(Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = DateTimeFormatter.formatMessageTime(message.sentAtMillis),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentColor.copy(alpha = 0.75f),
                    )
                    if (isMine && !message.deletedForEveryone) {
                        if (isGroup) {
                            val readByOthers = message.readBy.keys.count { it != message.senderId }
                            val deliveredByOthers = message.deliveredBy.keys.count { it != message.senderId }
                            when {
                                readByOthers >= groupOtherCount -> {
                                    Icon(
                                        imageVector = Icons.Default.DoneAll,
                                        contentDescription = "Read by all",
                                        tint = Color(0xFF38BDF8),
                                        modifier = Modifier.size(15.dp),
                                    )
                                    if (groupOtherCount > 1) {
                                        Text(
                                            text = "$readByOthers/$groupOtherCount",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = contentColor.copy(alpha = 0.8f),
                                        )
                                    }
                                }
                                readByOthers > 0 || deliveredByOthers > 0 -> {
                                    Icon(
                                        imageVector = Icons.Default.DoneAll,
                                        contentDescription = "Delivered",
                                        tint = contentColor.copy(alpha = 0.72f),
                                        modifier = Modifier.size(15.dp),
                                    )
                                    if (readByOthers > 0) {
                                        Text(
                                            text = "$readByOthers/$groupOtherCount",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = contentColor.copy(alpha = 0.8f),
                                        )
                                    }
                                }
                                else -> {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = "Sent",
                                        tint = contentColor.copy(alpha = 0.72f),
                                        modifier = Modifier.size(15.dp),
                                    )
                                }
                            }
                        } else {
                            MessageStatusIcon(status = message.status, tint = contentColor)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MessageStatusIcon(status: MessageStatus, tint: Color) {
    when (status) {
        MessageStatus.READ -> Icon(
            imageVector = Icons.Default.DoneAll,
            contentDescription = "Read",
            tint = Color(0xFF38BDF8),
            modifier = Modifier.size(15.dp),
        )
        MessageStatus.DELIVERED -> Icon(
            imageVector = Icons.Default.DoneAll,
            contentDescription = "Delivered",
            tint = tint.copy(alpha = 0.72f),
            modifier = Modifier.size(15.dp),
        )
        MessageStatus.SENT -> Icon(
            imageVector = Icons.Default.Check,
            contentDescription = "Sent",
            tint = tint.copy(alpha = 0.72f),
            modifier = Modifier.size(15.dp),
        )
    }
}
