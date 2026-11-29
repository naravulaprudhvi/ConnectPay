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
    const val CHAT = "chat/{$ARG_CONVERSATION_ID}"
    const val SEND_MONEY_BASE = "send_money"
    const val SEND_MONEY = "$SEND_MONEY_BASE?$ARG_RECEIVER_ID={$ARG_RECEIVER_ID}"
    const val TRANSACTIONS = "transactions"
    const val NOTIFICATIONS = "notifications"
    const val SETTINGS = "settings"

    fun chat(conversationId: String) = "chat/${Uri.encode(conversationId)}"

    fun sendMoney(receiverId: String? = null): String =
        if (receiverId.isNullOrBlank()) SEND_MONEY_BASE
        else "$SEND_MONEY_BASE?$ARG_RECEIVER_ID=${Uri.encode(receiverId)}"

    /** Deterministic canonical 1:1 conversation ID for two user IDs. */
    fun conversationIdFor(uidA: String, uidB: String): String =
        if (uidA <= uidB) "${uidA}_$uidB" else "${uidB}_$uidA"
}
