package com.connectpay.app.feature.wallet.presentation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.connectpay.app.feature.authentication.domain.AuthRepository
import com.connectpay.app.feature.collections.data.QrShareHelper
import com.connectpay.app.feature.requests.data.QrCodeHelper
import com.connectpay.app.ui.components.ConnectPayTopBar
import com.connectpay.app.ui.components.UserAvatar

@Composable
fun ReceiveMoneyScreen(
    authRepository: AuthRepository,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val profile by authRepository.observeCurrentUserProfile().collectAsStateWithLifecycle(initialValue = null)
    val uid = profile?.uid ?: authRepository.currentUserId
    val username = profile?.username ?: "ConnectPay User"
    var statusMessage by remember { mutableStateOf<String?>(null) }

    val qrPayload = remember(uid) {
        uid?.takeIf { it.isNotBlank() }?.let { QrCodeHelper.buildUserReceiveQrPayload(it) }
    }
    val qrBitmap = remember(qrPayload) {
        qrPayload?.let { QrCodeHelper.generateQrBitmap(it, sizePx = 560) }
    }

    Scaffold(
        modifier = modifier,
        topBar = { ConnectPayTopBar(title = "Receive Money", onBack = onBack) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    UserAvatar(displayName = username, photoUrl = profile?.photoUrl, size = 54.dp)
                    Text(username, style = MaterialTheme.typography.titleLarge)
                    Text(
                        text = "Scan inside ConnectPay to send test ₹ funds to this account",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )

                    if (qrBitmap != null) {
                        Image(
                            bitmap = qrBitmap.asImageBitmap(),
                            contentDescription = "Receive Money QR Code",
                            modifier = Modifier
                                .size(230.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.White)
                                .padding(10.dp),
                        )
                    } else {
                        Text(
                            text = "Sign in to generate your Receive QR code.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            enabled = qrBitmap != null && qrPayload != null,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                val bmp = qrBitmap ?: return@Button
                                val link = qrPayload ?: return@Button
                                val ok = QrShareHelper.shareQrBitmap(
                                    context = context,
                                    bitmap = bmp,
                                    title = "Pay $username on ConnectPay",
                                    caption = "Send test ₹ funds to $username on ConnectPay: $link",
                                )
                                if (!ok) statusMessage = "Could not open share sheet."
                            },
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Share QR")
                        }
                        OutlinedButton(
                            enabled = qrBitmap != null,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                val bmp = qrBitmap ?: return@OutlinedButton
                                val saved = QrShareHelper.saveQrToPictures(context, bmp, "ConnectPay_Pay_$username")
                                statusMessage = if (saved) {
                                    "Saved QR code to Pictures/ConnectPay."
                                } else {
                                    "Could not save QR code image."
                                }
                            },
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Save")
                        }
                    }

                    statusMessage?.let { msg ->
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Default.VerifiedUser,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = "Your Receive QR contains only your ConnectPay account reference — never your balance, email, or private credentials.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
