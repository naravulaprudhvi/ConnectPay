package com.connectpay.app.feature.home.domain.model

import com.connectpay.app.feature.authentication.domain.model.UserProfile
import com.connectpay.app.feature.chat.domain.model.Conversation
import com.connectpay.app.feature.transactions.domain.model.WalletTransaction
import com.connectpay.app.feature.wallet.domain.model.Wallet

/** Aggregate shown on the home dashboard. */
data class HomeDashboard(
    val currentUser: UserProfile? = null,
    val recentConversations: List<Conversation> = emptyList(),
    val wallet: Wallet? = null,
    val isInitializingWallet: Boolean = false,
    val walletInitError: String? = null,
    val recentTransactions: List<WalletTransaction> = emptyList(),
    val userDirectory: Map<String, UserProfile> = emptyMap(),
    val unreadNotificationCount: Int = 0,
    val totalUnreadChatMessages: Int = 0,
    val isPreviewMode: Boolean = false,
)
