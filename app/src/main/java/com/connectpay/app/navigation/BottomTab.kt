package com.connectpay.app.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.People
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector

enum class BottomTab(val route: String, val label: String, val icon: ImageVector) {
    Home(Routes.HOME, "Home", Icons.Default.Home),
    Contacts(Routes.CONTACTS, "Contacts", Icons.Default.People),
    Wallet(Routes.WALLET, "Wallet", Icons.Default.AccountBalanceWallet),
    Profile(Routes.PROFILE, "Profile", Icons.Default.AccountCircle),
}

@Composable
fun ConnectPayBottomBar(
    currentRoute: String?,
    unreadChatCount: Int = 0,
    onTabSelected: (String) -> Unit,
) {
    NavigationBar {
        BottomTab.entries.forEach { tab ->
            val showBadge = tab == BottomTab.Home && unreadChatCount > 0
            NavigationBarItem(
                selected = currentRoute == tab.route,
                onClick = { onTabSelected(tab.route) },
                icon = {
                    if (showBadge) {
                        BadgedBox(
                            badge = {
                                Badge {
                                    Text(if (unreadChatCount > 99) "99+" else unreadChatCount.toString())
                                }
                            },
                        ) {
                            Icon(tab.icon, contentDescription = tab.label)
                        }
                    } else {
                        Icon(tab.icon, contentDescription = tab.label)
                    }
                },
                label = { Text(tab.label) },
            )
        }
    }
}
