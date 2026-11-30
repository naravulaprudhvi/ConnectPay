package com.connectpay.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.connectpay.app.core.preferences.UserSettings
import com.connectpay.app.feature.notifications.data.NotificationDeepLinkParser
import com.connectpay.app.navigation.ConnectPayNavHost
import com.connectpay.app.navigation.NotificationDeepLink
import com.connectpay.app.ui.theme.ConnectPayTheme

class MainActivity : ComponentActivity() {

    private var pendingDeepLink by mutableStateOf<NotificationDeepLink?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        pendingDeepLink = NotificationDeepLinkParser.fromIntent(intent)
        val container = (application as ConnectPayApp).container
        setContent {
            val settings by container.preferences.settingsFlow
                .collectAsStateWithLifecycle(initialValue = UserSettings())
            LaunchedEffect(container.oneSignalManager) {
                container.oneSignalManager.clickDeepLinks.collect { deepLink ->
                    pendingDeepLink = deepLink
                    container.oneSignalManager.consumePendingClickDeepLink()
                }
            }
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
        NotificationDeepLinkParser.fromIntent(intent)?.let { pendingDeepLink = it }
    }
}
