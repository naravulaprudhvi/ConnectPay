package com.connectpay.app.navigation

import android.net.Uri

object Routes {
    const val SPLASH = "splash"
    const val CONFIG_MISSING = "config_missing"
    const val LOGIN = "login"
    const val REGISTER = "register"

    // Bottom-navigation tabs
    const val HOME = "home"
    const val CONTACTS = "contacts"
    const val WALLET = "wallet"
    const val PROFILE = "profile"

    // Detail screens
    const val ARG_CONVERSATION_ID = "conversationId"
    const val ARG_RECEIVER_ID = "receiverId"
    const val ARG_REQUEST_ID = "requestId"
    const val ARG_COLLECTION_ID = "collectionId"
    const val ARG_QR_TOKEN = "qrToken"
    const val ARG_PRESELECTED_AMOUNT = "amountMinor"

    const val CHAT = "chat/{$ARG_CONVERSATION_ID}"
    const val SEND_MONEY_BASE = "send_money"
    const val SEND_MONEY = "$SEND_MONEY_BASE?$ARG_RECEIVER_ID={$ARG_RECEIVER_ID}"
    const val RECEIVE_MONEY = "receive_money"
    const val TRANSACTIONS = "transactions"
    const val NOTIFICATIONS = "notifications"
    const val SETTINGS = "settings"
    const val PRO = "pro"

    const val QR_SCANNER = "qr_scanner"
    const val CREATE_GROUP_REQUEST = "create_group_request/{$ARG_CONVERSATION_ID}"
    const val GROUP_REQUEST_DETAIL = "group_request/{$ARG_REQUEST_ID}"
    const val PAYMENT_CONFIRMATION = "payment_confirmation/{$ARG_REQUEST_ID}?$ARG_PRESELECTED_AMOUNT={$ARG_PRESELECTED_AMOUNT}"

    const val COLLECTIONS_HUB = "collections_hub"
    const val CREATE_COLLECTION_BASE = "create_collection"
    const val CREATE_COLLECTION = "$CREATE_COLLECTION_BASE?$ARG_CONVERSATION_ID={$ARG_CONVERSATION_ID}"
    const val COLLECTION_DETAIL = "collection_detail/{$ARG_COLLECTION_ID}"
    const val CONTRIBUTE_COLLECTION = "contribute_collection/{$ARG_COLLECTION_ID}?$ARG_QR_TOKEN={$ARG_QR_TOKEN}"

    fun chat(conversationId: String) = "chat/${Uri.encode(conversationId)}"

    fun sendMoney(receiverId: String? = null): String =
        if (receiverId.isNullOrBlank()) SEND_MONEY_BASE
        else "$SEND_MONEY_BASE?$ARG_RECEIVER_ID=${Uri.encode(receiverId)}"

    fun createCollection(conversationId: String? = null): String =
        if (conversationId.isNullOrBlank()) CREATE_COLLECTION_BASE
        else "$CREATE_COLLECTION_BASE?$ARG_CONVERSATION_ID=${Uri.encode(conversationId)}"

    fun collectionDetail(collectionId: String) =
        "collection_detail/${Uri.encode(collectionId)}"

    fun contributeCollection(collectionId: String, qrToken: String? = null): String =
        if (qrToken.isNullOrBlank()) "contribute_collection/${Uri.encode(collectionId)}"
        else "contribute_collection/${Uri.encode(collectionId)}?$ARG_QR_TOKEN=${Uri.encode(qrToken)}"

    fun createGroupRequest(conversationId: String) =
        "create_group_request/${Uri.encode(conversationId)}"

    fun groupRequestDetail(requestId: String) =
        "group_request/${Uri.encode(requestId)}"

    fun paymentConfirmation(requestId: String, preselectedAmountMinor: Long? = null): String =
        if (preselectedAmountMinor != null && preselectedAmountMinor > 0L) {
            "payment_confirmation/${Uri.encode(requestId)}?$ARG_PRESELECTED_AMOUNT=$preselectedAmountMinor"
        } else {
            "payment_confirmation/${Uri.encode(requestId)}"
        }

    /** Deterministic canonical 1:1 conversation ID for two user IDs. */
    fun conversationIdFor(uidA: String, uidB: String): String =
        if (uidA <= uidB) "${uidA}_$uidB" else "${uidB}_$uidA"
}
