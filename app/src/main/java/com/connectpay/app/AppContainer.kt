package com.connectpay.app

import android.content.Context
import com.connectpay.app.core.firebase.FirebaseProvider
import com.connectpay.app.core.network.ConnectPayApiClient
import com.connectpay.app.core.preferences.AppPreferences
import com.connectpay.app.feature.authentication.data.FirebaseAuthRepository
import com.connectpay.app.feature.authentication.domain.AuthRepository
import com.connectpay.app.feature.chat.data.ChatSyncCoordinator
import com.connectpay.app.feature.chat.data.FirestoreChatRepository
import com.connectpay.app.feature.chat.domain.ChatRepository
import com.connectpay.app.feature.collections.data.FirestoreGroupCollectionRepository
import com.connectpay.app.feature.collections.domain.GroupCollectionRepository
import com.connectpay.app.feature.home.data.FirestoreUserRepository
import com.connectpay.app.feature.home.domain.UserRepository
import com.connectpay.app.feature.notifications.data.FcmTokenManager
import com.connectpay.app.feature.notifications.data.FirestoreNotificationRepository
import com.connectpay.app.feature.notifications.data.NotificationBackendClient
import com.connectpay.app.feature.notifications.data.OneSignalManager
import com.connectpay.app.feature.notifications.domain.NotificationRepository
import com.connectpay.app.feature.pro.data.RenderProRepository
import com.connectpay.app.feature.pro.domain.ProRepository
import com.connectpay.app.feature.requests.data.FirestorePaymentRequestRepository
import com.connectpay.app.feature.requests.domain.PaymentRequestRepository
import com.connectpay.app.feature.transactions.data.FirestoreTransactionRepository
import com.connectpay.app.feature.transactions.domain.TransactionRepository
import com.connectpay.app.feature.wallet.data.FirestoreWalletRepository
import com.connectpay.app.feature.wallet.domain.WalletRepository

/**
 * Manual dependency container for ConnectPay repositories, FCM token manager, and preferences.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    val firebase = FirebaseProvider(appContext)
    val preferences = AppPreferences(appContext)
    val fcmTokenManager = FcmTokenManager(appContext, firebase)
    val oneSignalManager = OneSignalManager(preferences)
    val notificationBackendClient = NotificationBackendClient(firebase)
    val apiClient = ConnectPayApiClient(firebase)

    val walletRepository: WalletRepository = FirestoreWalletRepository(firebase, apiClient)
    val authRepository: AuthRepository = FirebaseAuthRepository(
        firebase = firebase,
        onAuthenticated = { uid ->
            fcmTokenManager.syncCurrentToken(uid)
            oneSignalManager.bindAuthenticatedUser(uid)
            chatSyncCoordinator.startForUser(uid)
            walletRepository.ensureWallet()
            proRepository.refreshProStatus()
        },
        onBeforeSignOut = { uid ->
            chatSyncCoordinator.stop()
            fcmTokenManager.removeCurrentToken(uid)
            oneSignalManager.unbindUser()
        },
    )
    val proRepository: ProRepository = RenderProRepository(firebase, authRepository, apiClient)
    val userRepository: UserRepository = FirestoreUserRepository(firebase, apiClient)
    val chatRepository: ChatRepository = FirestoreChatRepository(firebase, notificationBackendClient)
    val chatSyncCoordinator = ChatSyncCoordinator(chatRepository)
    val transactionRepository: TransactionRepository = FirestoreTransactionRepository(firebase)
    val notificationRepository: NotificationRepository = FirestoreNotificationRepository(firebase)
    val paymentRequestRepository: PaymentRequestRepository = FirestorePaymentRequestRepository(firebase)
    val groupCollectionRepository: GroupCollectionRepository =
        FirestoreGroupCollectionRepository(firebase, apiClient)
}
