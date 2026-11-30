package com.connectpay.app.feature.authentication.presentation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.connectpay.app.ui.components.ConnectPayLogo
import com.connectpay.app.ui.theme.BrandAccentTeal
import com.connectpay.app.ui.theme.BrandNavyDeep
import com.connectpay.app.ui.theme.BrandNavyElevated
import kotlinx.coroutines.delay

@Composable
fun SplashScreen(onFinished: () -> Unit) {
    val currentOnFinished by rememberUpdatedState(onFinished)
    LaunchedEffect(Unit) {
        delay(800)
        currentOnFinished()
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BrandNavyDeep),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.padding(24.dp),
        ) {
            ConnectPayLogo(
                size = 84.dp,
                containerColor = BrandNavyElevated,
                markColor = Color.White,
                accentColor = BrandAccentTeal,
            )
            Text(
                text = "ConnectPay",
                style = MaterialTheme.typography.displaySmall,
                color = Color.White,
            )
            Text(
                text = "Private Messaging & Instant Settlement",
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.78f),
            )
            CircularProgressIndicator(
                color = BrandAccentTeal,
                strokeWidth = 2.5.dp,
                modifier = Modifier.padding(top = 12.dp).size(26.dp),
            )
        }
    }
}
