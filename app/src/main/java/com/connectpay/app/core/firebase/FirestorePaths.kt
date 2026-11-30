package com.connectpay.app.core.firebase

/**
 * Collection names, Storage paths, and callable-function names shared by data layers.
 * Keep in sync with firebase/firestore.rules, firebase/storage.rules, and functions/.
 */
object FirestorePaths {
    const val USERS = "users"
    const val PUBLIC_PROFILES = "publicProfiles"
    const val PUBLIC_USERNAME_INDEX = "publicUsernameIndex"
    const val WALLETS = "wallets"
    const val TRANSACTIONS = "transactions"
    const val CONVERSATIONS = "conversations"
    const val MESSAGES = "messages"               // subcollection of conversations/{id}
    const val NOTIFICATIONS = "notifications"     // subcollection of users/{uid}
    const val FCM_TOKENS = "fcmTokens"            // subcollection of users/{uid}
    const val PAYMENT_REQUESTS = "paymentRequests"
    const val GROUP_COLLECTIONS = "groupCollections"
    const val CONTRIBUTIONS = "contributions"     // subcollection of groupCollections/{id}

    fun messages(conversationId: String) = "$CONVERSATIONS/$conversationId/$MESSAGES"
    fun collectionContributions(collectionId: String) = "$GROUP_COLLECTIONS/$collectionId/$CONTRIBUTIONS"
}

object StoragePaths {
    const val PROFILE_PHOTOS = "profilePhotos"
    const val CHAT_MEDIA = "chatMedia"
}

object FunctionNames {
    const val TRANSFER_MONEY = "transferMoney"
    const val ENSURE_WALLET = "ensureWallet"
    const val CREATE_GROUP_PAYMENT_REQUEST = "createGroupPaymentRequest"
    const val GET_PAYMENT_REQUEST_DETAILS = "getPaymentRequestDetails"
    const val PAY_GROUP_PAYMENT_REQUEST = "payGroupPaymentRequest"
    const val CREATE_GROUP_COLLECTION = "createGroupCollection"
    const val GET_GROUP_COLLECTION_DETAILS = "getGroupCollectionDetails"
    const val CONTRIBUTE_TO_GROUP_COLLECTION = "contributeToGroupCollection"
    const val CANCEL_GROUP_COLLECTION = "cancelGroupCollection"
    const val LOOKUP_USER_BY_IDENTIFIER = "lookupUserByIdentifier"
    const val GET_PUBLIC_PROFILES = "getPublicProfiles"
}
