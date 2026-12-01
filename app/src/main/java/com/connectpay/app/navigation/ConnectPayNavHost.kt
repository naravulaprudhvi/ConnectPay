package com.connectpay.app.navigation

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.connectpay.app.AppContainer
import com.connectpay.app.feature.authentication.domain.SessionState
import com.connectpay.app.feature.authentication.presentation.AuthViewModel
import com.connectpay.app.feature.authentication.presentation.ConfigMissingScreen
import com.connectpay.app.feature.authentication.presentation.LoginScreen
import com.connectpay.app.feature.authentication.presentation.RegisterScreen
import com.connectpay.app.feature.authentication.presentation.SplashScreen
import com.connectpay.app.feature.chat.presentation.ChatScreen
import com.connectpay.app.feature.chat.presentation.ChatViewModel
import com.connectpay.app.feature.collections.presentation.CollectionDetailScreen
import com.connectpay.app.feature.collections.presentation.CollectionDetailViewModel
import com.connectpay.app.feature.collections.presentation.CollectionsHubScreen
import com.connectpay.app.feature.collections.presentation.CollectionsHubViewModel
import com.connectpay.app.feature.collections.presentation.ContributeCollectionScreen
import com.connectpay.app.feature.collections.presentation.ContributeCollectionViewModel
import com.connectpay.app.feature.collections.presentation.CreateCollectionScreen
import com.connectpay.app.feature.collections.presentation.CreateCollectionViewModel
import com.connectpay.app.feature.home.presentation.ContactsScreen
import com.connectpay.app.feature.home.presentation.ContactsViewModel
import com.connectpay.app.feature.home.presentation.HomeScreen
import com.connectpay.app.feature.home.presentation.HomeViewModel
import com.connectpay.app.feature.notifications.data.ActiveChatTracker
import com.connectpay.app.feature.notifications.data.NotificationDeepLinkParser
import com.connectpay.app.feature.notifications.data.NotificationHelper
import com.connectpay.app.feature.notifications.data.NotificationPermissionHelper
import com.connectpay.app.feature.notifications.presentation.NotificationsScreen
import kotlinx.coroutines.launch
import com.connectpay.app.feature.notifications.presentation.NotificationsViewModel
import com.connectpay.app.feature.pro.presentation.ProScreen
import com.connectpay.app.feature.pro.presentation.ProViewModel
import com.connectpay.app.feature.profile.presentation.ProfileScreen
import com.connectpay.app.feature.profile.presentation.ProfileViewModel
import com.connectpay.app.feature.requests.presentation.CreateGroupRequestScreen
import com.connectpay.app.feature.requests.presentation.CreateGroupRequestViewModel
import com.connectpay.app.feature.requests.presentation.GroupRequestDetailScreen
import com.connectpay.app.feature.requests.presentation.GroupRequestDetailViewModel
import com.connectpay.app.feature.scanner.presentation.PaymentConfirmationScreen
import com.connectpay.app.feature.scanner.presentation.PaymentConfirmationViewModel
import com.connectpay.app.feature.scanner.presentation.QrScannerScreen
import com.connectpay.app.feature.settings.presentation.SettingsScreen
import com.connectpay.app.feature.settings.presentation.SettingsViewModel
import com.connectpay.app.feature.transactions.presentation.TransactionHistoryScreen
import com.connectpay.app.feature.transactions.presentation.TransactionsViewModel
import com.connectpay.app.feature.wallet.presentation.ReceiveMoneyScreen
import com.connectpay.app.feature.wallet.presentation.SendMoneyScreen
import com.connectpay.app.feature.wallet.presentation.SendMoneyViewModel
import com.connectpay.app.feature.wallet.presentation.WalletScreen
import com.connectpay.app.feature.wallet.presentation.WalletViewModel

data class NotificationDeepLink(
    val type: String,
    val conversationId: String? = null,
    val requestId: String? = null,
    val transactionId: String? = null,
    val relatedUserId: String? = null,
    val relatedId: String? = null,
    val destination: String? = null,
)

@Composable
fun ConnectPayNavHost(
    container: AppContainer,
    pendingDeepLink: NotificationDeepLink? = null,
    onDeepLinkConsumed: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val navController = rememberNavController()
    val authViewModel: AuthViewModel = viewModel(factory = AuthViewModel.factory(container.authRepository))
    val sessionState by authViewModel.sessionState.collectAsStateWithLifecycle()
    val unreadChatCount by container.chatSyncCoordinator.totalUnreadMessages.collectAsStateWithLifecycle()

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val showBottomBar = BottomTab.entries.any { it.route == currentRoute }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showNotificationRationaleDialog by rememberSaveable { mutableStateOf(false) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted && container.oneSignalManager.isConfigured) {
            scope.launch {
                container.oneSignalManager.requestNotificationPermission(fallbackToSettings = false)
            }
        }
    }

    var lastSyncedUid by rememberSaveable { mutableStateOf<String?>(null) }

    // Sync FCM + OneSignal user identity, start conversation sync, and offer a one-time explained
    // notification permission prompt on Android 13+ (never repeatedly after denial, no battery exemption).
    LaunchedEffect(sessionState) {
        if (sessionState == SessionState.SignedIn) {
            val uid = container.authRepository.currentUserId
            if (uid != null && lastSyncedUid != uid) {
                lastSyncedUid = uid
                container.notificationBackendClient.warmUpBackendAsync()
                container.fcmTokenManager.syncCurrentToken(uid)
                container.oneSignalManager.bindAuthenticatedUser(uid)
                container.chatSyncCoordinator.startForUser(uid)
                container.walletRepository.ensureWallet()
                container.proRepository.refreshProStatus()
            }
            if (NotificationPermissionHelper.shouldShowOneTimePrePrompt(context)) {
                showNotificationRationaleDialog = true
            }
        } else if (sessionState == SessionState.SignedOut) {
            lastSyncedUid = null
            showNotificationRationaleDialog = false
        }
    }

    if (showNotificationRationaleDialog) {
        AlertDialog(
            onDismissRequest = {
                NotificationPermissionHelper.markPermissionRequested(context)
                container.preferences.markNotificationPermissionPrompted()
                showNotificationRationaleDialog = false
            },
            title = { Text("Enable ConnectPay notifications") },
            text = {
                Text(
                    "ConnectPay uses notification permission on Android 13+ to alert you in real time " +
                        "when you receive chat messages, money transfers, or group payment requests — " +
                        "even when you switch apps or your screen is locked.",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        NotificationPermissionHelper.markPermissionRequested(context)
                        container.preferences.markNotificationPermissionPrompted()
                        showNotificationRationaleDialog = false
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                ) {
                    Text("Allow Notifications")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        NotificationPermissionHelper.markPermissionRequested(context)
                        container.preferences.markNotificationPermissionPrompted()
                        showNotificationRationaleDialog = false
                    },
                ) {
                    Text("Not now")
                }
            },
        )
    }

    // Handle deep-link navigation when tapping an FCM or OneSignal push notification.
    LaunchedEffect(pendingDeepLink, sessionState, currentRoute) {
        if (pendingDeepLink != null && sessionState == SessionState.SignedIn &&
            currentRoute != null && currentRoute != Routes.SPLASH
        ) {
            val targetRoute = NotificationDeepLinkParser.resolveRoute(pendingDeepLink)
            navController.navigate(targetRoute) {
                launchSingleTop = true
            }
            onDeepLinkConsumed()
        }
    }

    Scaffold(
        modifier = modifier,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            if (showBottomBar) {
                ConnectPayBottomBar(
                    currentRoute = currentRoute,
                    unreadChatCount = unreadChatCount,
                    onTabSelected = { route -> navController.navigateToTab(route) },
                )
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = Routes.SPLASH,
            modifier = Modifier
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding),
            enterTransition = { fadeIn(tween(220)) + slideInHorizontally(tween(220)) { it / 16 } },
            exitTransition = { fadeOut(tween(160)) },
            popEnterTransition = { fadeIn(tween(220)) },
            popExitTransition = { fadeOut(tween(160)) + slideOutHorizontally(tween(160)) { it / 16 } },
        ) {
            // ----- Startup & authentication -----
            composable(Routes.SPLASH) {
                SplashScreen(
                    onFinished = {
                        val destination = when (authViewModel.currentSession()) {
                            SessionState.FirebaseNotConfigured -> Routes.CONFIG_MISSING
                            SessionState.SignedOut -> Routes.LOGIN
                            SessionState.SignedIn -> Routes.HOME
                        }
                        navController.navigate(destination) {
                            popUpTo(Routes.SPLASH) { inclusive = true }
                        }
                    },
                )
            }
            composable(Routes.CONFIG_MISSING) {
                ConfigMissingScreen(
                    onContinuePreview = {
                        navController.navigate(Routes.HOME) {
                            popUpTo(Routes.CONFIG_MISSING) { inclusive = true }
                        }
                    },
                )
            }
            composable(Routes.LOGIN) {
                LoginScreen(
                    viewModel = authViewModel,
                    onLoggedIn = {
                        navController.navigate(Routes.HOME) { popUpTo(Routes.LOGIN) { inclusive = true } }
                    },
                    onNavigateToRegister = { navController.navigate(Routes.REGISTER) },
                )
            }
            composable(Routes.REGISTER) {
                RegisterScreen(
                    viewModel = authViewModel,
                    onRegistered = {
                        navController.navigate(Routes.HOME) { popUpTo(Routes.LOGIN) { inclusive = true } }
                    },
                    onNavigateToLogin = { navController.popBackStack() },
                )
            }

            // ----- Bottom-navigation tabs -----
            composable(Routes.HOME) {
                val homeViewModel: HomeViewModel = viewModel(
                    factory = HomeViewModel.factory(
                        authRepository = container.authRepository,
                        userRepository = container.userRepository,
                        chatRepository = container.chatRepository,
                        walletRepository = container.walletRepository,
                        transactionRepository = container.transactionRepository,
                        notificationRepository = container.notificationRepository,
                    ),
                )
                HomeScreen(
                    viewModel = homeViewModel,
                    oneSignalManager = container.oneSignalManager,
                    onOpenNotifications = { navController.navigate(Routes.NOTIFICATIONS) },
                    onOpenTransactions = { navController.navigate(Routes.TRANSACTIONS) },
                    onOpenSendMoney = { navController.navigate(Routes.sendMoney()) },
                    onOpenScanPay = { navController.navigate(Routes.QR_SCANNER) },
                    onOpenContacts = { navController.navigateToTab(Routes.CONTACTS) },
                    onOpenChat = { id -> navController.navigate(Routes.chat(id)) },
                )
            }
            composable(Routes.CONTACTS) {
                val contactsViewModel: ContactsViewModel = viewModel(
                    factory = ContactsViewModel.factory(
                        authRepository = container.authRepository,
                        userRepository = container.userRepository,
                        chatRepository = container.chatRepository,
                    ),
                )
                ContactsScreen(
                    viewModel = contactsViewModel,
                    onOpenChat = { id -> navController.navigate(Routes.chat(id)) },
                    onSendMoney = { receiverId -> navController.navigate(Routes.sendMoney(receiverId)) },
                )
            }
            composable(Routes.WALLET) {
                val walletViewModel: WalletViewModel = viewModel(
                    factory = WalletViewModel.factory(
                        authRepository = container.authRepository,
                        userRepository = container.userRepository,
                        walletRepository = container.walletRepository,
                        transactionRepository = container.transactionRepository,
                    ),
                )
                WalletScreen(
                    viewModel = walletViewModel,
                    onSendMoney = { navController.navigate(Routes.sendMoney()) },
                    onReceiveMoney = { navController.navigate(Routes.RECEIVE_MONEY) },
                    onScanPay = { navController.navigate(Routes.QR_SCANNER) },
                    onOpenCollections = { navController.navigate(Routes.COLLECTIONS_HUB) },
                    onOpenTransactions = { navController.navigate(Routes.TRANSACTIONS) },
                )
            }
            composable(Routes.RECEIVE_MONEY) {
                ReceiveMoneyScreen(
                    authRepository = container.authRepository,
                    onBack = { navController.popBackStack() },
                )
            }
            composable(Routes.PROFILE) {
                val profileViewModel: ProfileViewModel = viewModel(
                    factory = ProfileViewModel.factory(
                        authRepository = container.authRepository,
                        userRepository = container.userRepository,
                    ),
                )
                ProfileScreen(
                    viewModel = profileViewModel,
                    onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                    onOpenNotifications = { navController.navigate(Routes.NOTIFICATIONS) },
                    onOpenTransactions = { navController.navigate(Routes.TRANSACTIONS) },
                    onOpenPro = { navController.navigate(Routes.PRO) },
                    onLogout = {
                        authViewModel.logout {
                            navController.navigate(Routes.SPLASH) { popUpTo(Routes.HOME) { inclusive = true } }
                        }
                    },
                )
            }

            // ----- Detail screens -----
            composable(
                route = Routes.CHAT,
                arguments = listOf(navArgument(Routes.ARG_CONVERSATION_ID) { type = NavType.StringType }),
            ) { entry ->
                val cid = entry.arguments?.getString(Routes.ARG_CONVERSATION_ID).orEmpty()
                DisposableEffect(cid) {
                    ActiveChatTracker.activeConversationId = cid
                    NotificationHelper.cancelConversationNotifications(context, cid)
                    onDispose {
                        if (ActiveChatTracker.activeConversationId == cid) {
                            ActiveChatTracker.activeConversationId = null
                        }
                    }
                }
                val chatViewModel: ChatViewModel = viewModel(
                    key = "chat_$cid",
                    factory = ChatViewModel.factory(
                        conversationId = cid,
                        authRepository = container.authRepository,
                        userRepository = container.userRepository,
                        chatRepository = container.chatRepository,
                        paymentRequestRepository = container.paymentRequestRepository,
                    ),
                )
                ChatScreen(
                    viewModel = chatViewModel,
                    onBack = { navController.popBackStack() },
                    onSendMoney = { receiverId -> navController.navigate(Routes.sendMoney(receiverId)) },
                    onCreateGroupRequest = { convId -> navController.navigate(Routes.createGroupRequest(convId)) },
                    onOpenGroupRequest = { reqId -> navController.navigate(Routes.groupRequestDetail(reqId)) },
                    onOpenPro = { navController.navigate(Routes.PRO) },
                )
            }
            composable(
                route = Routes.SEND_MONEY,
                arguments = listOf(
                    navArgument(Routes.ARG_RECEIVER_ID) {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    },
                ),
            ) { entry ->
                val receiverId = entry.arguments?.getString(Routes.ARG_RECEIVER_ID)
                val sendMoneyViewModel: SendMoneyViewModel = viewModel(
                    key = "send_${receiverId.orEmpty()}",
                    factory = SendMoneyViewModel.factory(
                        receiverId = receiverId,
                        authRepository = container.authRepository,
                        userRepository = container.userRepository,
                        walletRepository = container.walletRepository,
                        chatRepository = container.chatRepository,
                    ),
                )
                SendMoneyScreen(
                    viewModel = sendMoneyViewModel,
                    onBack = { navController.popBackStack() },
                    onViewTransactions = {
                        navController.navigate(Routes.TRANSACTIONS) {
                            popUpTo(Routes.SEND_MONEY) { inclusive = true }
                        }
                    },
                )
            }
            composable(Routes.TRANSACTIONS) {
                val transactionsViewModel: TransactionsViewModel = viewModel(
                    factory = TransactionsViewModel.factory(
                        authRepository = container.authRepository,
                        userRepository = container.userRepository,
                        transactionRepository = container.transactionRepository,
                    ),
                )
                TransactionHistoryScreen(
                    viewModel = transactionsViewModel,
                    onBack = { navController.popBackStack() },
                )
            }
            composable(Routes.NOTIFICATIONS) {
                val notificationsViewModel: NotificationsViewModel = viewModel(
                    factory = NotificationsViewModel.factory(
                        authRepository = container.authRepository,
                        notificationRepository = container.notificationRepository,
                    ),
                )
                NotificationsScreen(
                    viewModel = notificationsViewModel,
                    tokenManager = container.fcmTokenManager,
                    oneSignalManager = container.oneSignalManager,
                    currentUserId = container.authRepository.currentUserId,
                    onBack = { navController.popBackStack() },
                    onOpenChat = { cid -> navController.navigate(Routes.chat(cid)) },
                    onOpenTransactions = { navController.navigate(Routes.TRANSACTIONS) },
                    onOpenGroupRequest = { reqId -> navController.navigate(Routes.groupRequestDetail(reqId)) },
                    onOpenContacts = { navController.navigateToTab(Routes.CONTACTS) },
                )
            }
            composable(Routes.QR_SCANNER) {
                QrScannerScreen(
                    paymentRequestRepository = container.paymentRequestRepository,
                    groupCollectionRepository = container.groupCollectionRepository,
                    onBack = { navController.popBackStack() },
                    onRequestValidated = { reqId, expectedMinor ->
                        navController.navigate(Routes.paymentConfirmation(reqId, expectedMinor)) {
                            popUpTo(Routes.QR_SCANNER) { inclusive = true }
                        }
                    },
                    onCollectionValidated = { collectionId, qrToken ->
                        navController.navigate(Routes.contributeCollection(collectionId, qrToken)) {
                            popUpTo(Routes.QR_SCANNER) { inclusive = true }
                        }
                    },
                    onUserTransferScanned = { recipientUid ->
                        navController.navigate(Routes.sendMoney(recipientUid)) {
                            popUpTo(Routes.QR_SCANNER) { inclusive = true }
                        }
                    },
                )
            }
            composable(Routes.COLLECTIONS_HUB) {
                val vm: CollectionsHubViewModel = viewModel(
                    factory = CollectionsHubViewModel.factory(
                        authRepository = container.authRepository,
                        collectionRepository = container.groupCollectionRepository,
                    ),
                )
                CollectionsHubScreen(
                    viewModel = vm,
                    onBack = { navController.popBackStack() },
                    onCreateCollection = { navController.navigate(Routes.createCollection()) },
                    onScanQr = { navController.navigate(Routes.QR_SCANNER) },
                    onOpenCollectionDetail = { id -> navController.navigate(Routes.collectionDetail(id)) },
                    onOpenContribute = { id, token ->
                        navController.navigate(Routes.contributeCollection(id, token))
                    },
                )
            }
            composable(
                route = Routes.CREATE_COLLECTION,
                arguments = listOf(
                    navArgument(Routes.ARG_CONVERSATION_ID) {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    },
                ),
            ) { entry ->
                val cid = entry.arguments?.getString(Routes.ARG_CONVERSATION_ID)
                val vm: CreateCollectionViewModel = viewModel(
                    key = "create_col_${cid.orEmpty()}",
                    factory = CreateCollectionViewModel.factory(
                        conversationId = cid,
                        authRepository = container.authRepository,
                        userRepository = container.userRepository,
                        chatRepository = container.chatRepository,
                        collectionRepository = container.groupCollectionRepository,
                    ),
                )
                CreateCollectionScreen(
                    viewModel = vm,
                    onBack = { navController.popBackStack() },
                    onCreated = { colId ->
                        navController.navigate(Routes.collectionDetail(colId)) {
                            popUpTo(Routes.CREATE_COLLECTION) { inclusive = true }
                        }
                    },
                )
            }
            composable(
                route = Routes.COLLECTION_DETAIL,
                arguments = listOf(navArgument(Routes.ARG_COLLECTION_ID) { type = NavType.StringType }),
            ) { entry ->
                val colId = entry.arguments?.getString(Routes.ARG_COLLECTION_ID).orEmpty()
                val vm: CollectionDetailViewModel = viewModel(
                    key = "col_detail_$colId",
                    factory = CollectionDetailViewModel.factory(
                        collectionId = colId,
                        authRepository = container.authRepository,
                        collectionRepository = container.groupCollectionRepository,
                    ),
                )
                CollectionDetailScreen(
                    viewModel = vm,
                    onBack = { navController.popBackStack() },
                    onContribute = { id, token ->
                        navController.navigate(Routes.contributeCollection(id, token))
                    },
                )
            }
            composable(
                route = Routes.CONTRIBUTE_COLLECTION,
                arguments = listOf(
                    navArgument(Routes.ARG_COLLECTION_ID) { type = NavType.StringType },
                    navArgument(Routes.ARG_QR_TOKEN) {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    },
                ),
            ) { entry ->
                val colId = entry.arguments?.getString(Routes.ARG_COLLECTION_ID).orEmpty()
                val qrToken = entry.arguments?.getString(Routes.ARG_QR_TOKEN)
                val vm: ContributeCollectionViewModel = viewModel(
                    key = "col_contrib_${colId}_${qrToken.orEmpty()}",
                    factory = ContributeCollectionViewModel.factory(
                        collectionId = colId,
                        qrToken = qrToken,
                        authRepository = container.authRepository,
                        walletRepository = container.walletRepository,
                        collectionRepository = container.groupCollectionRepository,
                    ),
                )
                ContributeCollectionScreen(
                    viewModel = vm,
                    onBack = { navController.popBackStack() },
                    onOpenCollectionDetail = { id ->
                        navController.navigate(Routes.collectionDetail(id)) {
                            popUpTo(Routes.CONTRIBUTE_COLLECTION) { inclusive = true }
                        }
                    },
                    onViewTransactions = {
                        navController.navigate(Routes.TRANSACTIONS) {
                            popUpTo(Routes.CONTRIBUTE_COLLECTION) { inclusive = true }
                        }
                    },
                )
            }
            composable(
                route = Routes.CREATE_GROUP_REQUEST,
                arguments = listOf(navArgument(Routes.ARG_CONVERSATION_ID) { type = NavType.StringType }),
            ) { entry ->
                val cid = entry.arguments?.getString(Routes.ARG_CONVERSATION_ID).orEmpty()
                val vm: CreateGroupRequestViewModel = viewModel(
                    key = "create_req_$cid",
                    factory = CreateGroupRequestViewModel.factory(
                        conversationId = cid,
                        authRepository = container.authRepository,
                        userRepository = container.userRepository,
                        chatRepository = container.chatRepository,
                        paymentRequestRepository = container.paymentRequestRepository,
                    ),
                )
                CreateGroupRequestScreen(
                    viewModel = vm,
                    onBack = { navController.popBackStack() },
                    onCreated = { reqId ->
                        navController.navigate(Routes.groupRequestDetail(reqId)) {
                            popUpTo(Routes.CREATE_GROUP_REQUEST) { inclusive = true }
                        }
                    },
                )
            }
            composable(
                route = Routes.GROUP_REQUEST_DETAIL,
                arguments = listOf(navArgument(Routes.ARG_REQUEST_ID) { type = NavType.StringType }),
            ) { entry ->
                val reqId = entry.arguments?.getString(Routes.ARG_REQUEST_ID).orEmpty()
                val vm: GroupRequestDetailViewModel = viewModel(
                    key = "req_detail_$reqId",
                    factory = GroupRequestDetailViewModel.factory(
                        requestId = reqId,
                        authRepository = container.authRepository,
                        paymentRequestRepository = container.paymentRequestRepository,
                    ),
                )
                GroupRequestDetailScreen(
                    viewModel = vm,
                    onBack = { navController.popBackStack() },
                    onPayNow = { id, expectedMinor ->
                        navController.navigate(Routes.paymentConfirmation(id, expectedMinor))
                    },
                )
            }
            composable(
                route = Routes.PAYMENT_CONFIRMATION,
                arguments = listOf(
                    navArgument(Routes.ARG_REQUEST_ID) { type = NavType.StringType },
                    navArgument(Routes.ARG_PRESELECTED_AMOUNT) {
                        type = NavType.LongType
                        defaultValue = -1L
                    },
                ),
            ) { entry ->
                val reqId = entry.arguments?.getString(Routes.ARG_REQUEST_ID).orEmpty()
                val rawAmt = entry.arguments?.getLong(Routes.ARG_PRESELECTED_AMOUNT) ?: -1L
                val vm: PaymentConfirmationViewModel = viewModel(
                    key = "pay_confirm_$reqId",
                    factory = PaymentConfirmationViewModel.factory(
                        requestId = reqId,
                        preselectedAmountMinor = rawAmt.takeIf { it > 0L },
                        authRepository = container.authRepository,
                        walletRepository = container.walletRepository,
                        paymentRequestRepository = container.paymentRequestRepository,
                    ),
                )
                PaymentConfirmationScreen(
                    viewModel = vm,
                    onBack = { navController.popBackStack() },
                    onViewTransactions = {
                        navController.navigate(Routes.TRANSACTIONS) {
                            popUpTo(Routes.PAYMENT_CONFIRMATION) { inclusive = true }
                        }
                    },
                )
            }
            composable(Routes.SETTINGS) {
                val settingsViewModel: SettingsViewModel = viewModel(
                    factory = SettingsViewModel.factory(
                        preferences = container.preferences,
                        authRepository = container.authRepository,
                        userRepository = container.userRepository,
                    ),
                )
                SettingsScreen(
                    viewModel = settingsViewModel,
                    oneSignalManager = container.oneSignalManager,
                    onBack = { navController.popBackStack() },
                )
            }
            composable(Routes.PRO) {
                val proViewModel: ProViewModel = viewModel(
                    factory = ProViewModel.factory(
                        authRepository = container.authRepository,
                        proRepository = container.proRepository,
                    ),
                )
                ProScreen(
                    viewModel = proViewModel,
                    onBack = { navController.popBackStack() },
                )
            }
        }
    }
}

private fun NavHostController.navigateToTab(route: String) {
    navigate(route) {
        popUpTo(Routes.HOME) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
