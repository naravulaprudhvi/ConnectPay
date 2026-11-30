package com.connectpay.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.connectpay.app.core.preferences.UserSettings
import com.connectpay.app.feature.notifications.data.ConnectPayMessagingService
import com.connectpay.app.navigation.ConnectPayNavHost
import com.connectpay.app.navigation.NotificationDeepLink
import com.connectpay.app.ui.theme.ConnectPayTheme

class MainActivity : ComponentActivity() {

    private var pendingDeepLink by mutableStateOf<NotificationDeepLink?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        pendingDeepLink = parseDeepLink(intent)
        val container = (application as ConnectPayApp).container
        setContent {
            val settings by container.preferences.settingsFlow
                .collectAsStateWithLifecycle(initialValue = UserSettings())
            ConnectPayTheme(themeMode = settings.themeMode) {
                ConnectPayNavHost(
                    container = container,
                    pendingDeepLink = pendingDeepLink,
                    onDeepLinkConsumed = { pendingDeepLink = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        parseDeepLink(intent)?.let { pendingDeepLink = it }
    }

    private fun parseDeepLink(intent: Intent?): NotificationDeepLink? {
        val extras = intent?.extras ?: return null
        val type = extras.getString(ConnectPayMessagingService.EXTRA_NOTIFICATION_TYPE)
            ?: extras.getString("type")
            ?: return null
        val cid = extras.getString(ConnectPayMessagingService.EXTRA_CONVERSATION_ID)
            ?: extras.getString("conversationId")
        val reqId = extras.getString(ConnectPayMessagingService.EXTRA_REQUEST_ID)
            ?: extras.getString("requestId")
        val txId = extras.getString(ConnectPayMessagingService.EXTRA_TRANSACTION_ID)
            ?: extras.getString("transactionId")
        return NotificationDeepLink(
            type = type,
            conversationId = cid,
            requestId = reqId,
            transactionId = txId,
        )
    }
}
