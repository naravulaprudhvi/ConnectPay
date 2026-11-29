package com.connectpay.app.navigation

import android.Manifest
import android.content.pm.PackageManager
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
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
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
import com.connectpay.app.feature.home.presentation.ContactsScreen
import com.connectpay.app.feature.home.presentation.ContactsViewModel
import com.connectpay.app.feature.home.presentation.HomeScreen
import com.connectpay.app.feature.home.presentation.HomeViewModel
import com.connectpay.app.feature.notifications.data.ActiveChatTracker
import com.connectpay.app.feature.notifications.presentation.NotificationsScreen
import com.connectpay.app.feature.notifications.presentation.NotificationsViewModel
import com.connectpay.app.feature.profile.presentation.ProfileScreen
import com.connectpay.app.feature.profile.presentation.ProfileViewModel
import com.connectpay.app.feature.settings.presentation.SettingsScreen
import com.connectpay.app.feature.settings.presentation.SettingsViewModel
import com.connectpay.app.feature.transactions.presentation.TransactionHistoryScreen
import com.connectpay.app.feature.transactions.presentation.TransactionsViewModel
import com.connectpay.app.feature.wallet.presentation.SendMoneyScreen
import com.connectpay.app.feature.wallet.presentation.SendMoneyViewModel
import com.connectpay.app.feature.wallet.presentation.WalletScreen
import com.connectpay.app.feature.wallet.presentation.WalletViewModel

data class NotificationDeepLink(
    val type: String,
    val conversationId: String? = null,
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

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val showBottomBar = BottomTab.entries.any { it.route == currentRoute }

    val context = LocalContext.current
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { _ -> }

    // Sync FCM token & request Android 13+ notification permission whenever signed in.
    LaunchedEffect(sessionState) {
        if (sessionState == SessionState.SignedIn) {
            container.authRepository.currentUserId?.let { uid ->
                container.fcmTokenManager.syncCurrentToken(uid)
                container.walletRepository.ensureWallet()
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    // Handle deep-link navigation when tapping a push notification.
    LaunchedEffect(pendingDeepLink, sessionState, currentRoute) {
        if (pendingDeepLink != null && sessionState == SessionState.SignedIn &&
            currentRoute != null && currentRoute != Routes.SPLASH
        ) {
            when (pendingDeepLink.type) {
                "NEW_MESSAGE" -> {
                    val cid = pendingDeepLink.conversationId
                    if (!cid.isNullOrBlank()) {
                        navController.navigate(Routes.chat(cid))
                    } else {
                        navController.navigate(Routes.NOTIFICATIONS)
                    }
                }
                "MONEY_RECEIVED", "PAYMENT_SENT", "PAYMENT_FAILED" -> {
                    navController.navigate(Routes.TRANSACTIONS)
                }
                else -> navController.navigate(Routes.NOTIFICATIONS)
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
                    onOpenNotifications = { navController.navigate(Routes.NOTIFICATIONS) },
                    onOpenTransactions = { navController.navigate(Routes.TRANSACTIONS) },
                    onOpenSendMoney = { navController.navigate(Routes.sendMoney()) },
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
                    onOpenTransactions = { navController.navigate(Routes.TRANSACTIONS) },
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
                    ),
                )
                ChatScreen(
                    viewModel = chatViewModel,
                    onBack = { navController.popBackStack() },
                    onSendMoney = { receiverId -> navController.navigate(Routes.sendMoney(receiverId)) },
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
                    onBack = { navController.popBackStack() },
                    onOpenChat = { cid -> navController.navigate(Routes.chat(cid)) },
                    onOpenTransactions = { navController.navigate(Routes.TRANSACTIONS) },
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
