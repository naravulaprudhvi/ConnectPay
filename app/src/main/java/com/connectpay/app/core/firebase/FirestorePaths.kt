package com.connectpay.app.core.firebase

/**
 * Collection names, Storage paths, and callable-function names shared by data layers.
 * Keep in sync with firebase/firestore.rules, firebase/storage.rules, and functions/.
 */
object FirestorePaths {
    const val USERS = "users"
    const val WALLETS = "wallets"
    const val TRANSACTIONS = "transactions"
    const val CONVERSATIONS = "conversations"
    const val MESSAGES = "messages"           // subcollection of conversations/{id}
    const val NOTIFICATIONS = "notifications" // subcollection of users/{uid}
    const val FCM_TOKENS = "fcmTokens"        // subcollection of users/{uid}

    fun messages(conversationId: String) = "$CONVERSATIONS/$conversationId/$MESSAGES"
}

object StoragePaths {
    const val PROFILE_PHOTOS = "profilePhotos"
    const val CHAT_MEDIA = "chatMedia"
}

object FunctionNames {
    const val TRANSFER_MONEY = "transferMoney"
    const val ENSURE_WALLET = "ensureWallet"
}
