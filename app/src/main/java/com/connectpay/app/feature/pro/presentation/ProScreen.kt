package com.connectpay.app.feature.pro.presentation

import android.content.Intent
import android.net.Uri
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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.connectpay.app.core.common.DateTimeFormatter
import com.connectpay.app.feature.pro.domain.model.ProPaymentSession
import com.connectpay.app.feature.pro.domain.model.ProSubscriptionStatus
import com.connectpay.app.feature.requests.data.QrCodeHelper
import com.connectpay.app.ui.components.ConnectPayTopBar
import com.connectpay.app.ui.components.StatusBadge
import com.connectpay.app.ui.components.UiStateHost
import com.connectpay.app.ui.theme.LocalConnectPayColors

@Composable
fun ProScreen(
    viewModel: ProViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val semantic = LocalConnectPayColors.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            ConnectPayTopBar(
                title = "ConnectPay Pro",
                onBack = onBack,
                actions = {
                    IconButton(onClick = viewModel::refreshStatus) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh Pro Status")
                    }
                },
            )
        },
    ) { padding ->
        UiStateHost(
            state = state,
            onRetry = viewModel::retry,
            modifier = Modifier.padding(padding),
        ) { data ->
            val sub = data.subscription
            val isActive = sub.isProActive
            val isExpired = sub.status == ProSubscriptionStatus.EXPIRED && !isActive

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Status & Plan Summary Card
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = semantic.walletSurface),
                    border = BorderStroke(1.dp, semantic.walletBorder),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.WorkspacePremium,
                                    contentDescription = null,
                                    tint = Color(0xFFFBBF24),
                                    modifier = Modifier.size(26.dp),
                                )
                                Text(
                                    text = "ConnectPay Pro",
                                    style = MaterialTheme.typography.titleLarge,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            StatusBadge(
                                text = when {
                                    isActive -> "PRO ACTIVE"
                                    isExpired -> "EXPIRED"
                                    else -> "FREE PLAN"
                                },
                                containerColor = when {
                                    isActive -> semantic.successContainer
                                    isExpired -> semantic.dangerContainer
                                    else -> Color.White.copy(alpha = 0.16f)
                                },
                                contentColor = when {
                                    isActive -> semantic.success
                                    isExpired -> semantic.danger
                                    else -> Color.White
                                },
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "₹1",
                                style = MaterialTheme.typography.displaySmall,
                                color = Color.White,
                                fontWeight = FontWeight.ExtraBold,
                            )
                            Text(
                                text = "/ 30 days · Simulated Demo Payment",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.8f),
                                modifier = Modifier.padding(bottom = 6.dp),
                            )
                        }

                        HorizontalDivider(color = Color.White.copy(alpha = 0.18f))

                        if (isActive && sub.expiresAtMillis != null) {
                            val remaining = DateTimeFormatter.formatExpiryRemaining(sub.expiresAtMillis)
                                ?: "${sub.remainingDays}d left"
                            Text(
                                text = "Status: Pro Active · $remaining",
                                style = MaterialTheme.typography.titleSmall,
                                color = Color(0xFF86EFAC),
                            )
                            Text(
                                text = "Expires on: ${DateTimeFormatter.formatFull(sub.expiresAtMillis)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.9f),
                            )
                            Text(
                                text = "Manual renewal only (auto-renewal disabled). Renewing adds 30 days onto your current expiry date.",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.72f),
                            )
                        } else if (isExpired && sub.expiresAtMillis != null) {
                            Text(
                                text = "Your previous Pro subscription expired on ${DateTimeFormatter.formatFull(sub.expiresAtMillis)}.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFFCA5A5),
                            )
                            Text(
                                text = "Your account automatically returned to the Free plan. Renew below for ₹1 (30 days).",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.78f),
                            )
                        } else {
                            Text(
                                text = "Current status: Free Plan · Manual 30-day pass (no auto-renewal).",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.85f),
                            )
                        }
                    }
                }

                // Payment Success Feedback Banner
                data.paymentSucceededSession?.let { done ->
                    val newExpiry = done.subscriptionExpiresAtMillis ?: sub.expiresAtMillis
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = semantic.successContainer),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = semantic.success)
                                Text(
                                    text = "Payment Successful — ConnectPay Pro Active!",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = semantic.success,
                                )
                            }
                            if (newExpiry != null) {
                                Text(
                                    text = "Valid until: ${DateTimeFormatter.formatFull(newExpiry)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                            done.transactionId?.let { txId ->
                                Text(
                                    text = "Demo Transaction ID: $txId",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                // Error State
                data.errorMessage?.let { err ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                Icons.Default.ErrorOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                            )
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                // Loading QR State
                if (data.isCreatingQr) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator()
                            Text(
                                text = "Generating ₹1 Demo Payment QR...",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }

                // Active QR Payment Card (Waiting / Expired)
                data.activePaymentSession?.let { session ->
                    if (!session.isCompleted) {
                        ProQrPaymentCard(
                            session = session,
                            isChecking = data.isCheckingPayment,
                            onCheckStatus = viewModel::checkPaymentStatus,
                            onRegenerateQr = viewModel::generatePaymentQr,
                            onCopyLink = { clipboard.setText(AnnotatedString(session.paymentUrl)) },
                            onOpenInBrowser = {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(session.paymentUrl)))
                                }
                            },
                            onDismiss = viewModel::dismissPaymentCard,
                        )
                    }
                }

                // Primary CTA Button (Get Pro / Renew Pro)
                if (!data.isCreatingQr &&
                    (data.activePaymentSession == null || data.activePaymentSession.isCompleted || data.activePaymentSession.isQrExpired())
                ) {
                    Button(
                        onClick = viewModel::generatePaymentQr,
                        enabled = !data.isPreviewMode,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.Default.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = when {
                                isActive -> "Renew Pro (+30 days for ₹1)"
                                isExpired -> "Renew ConnectPay Pro (₹1)"
                                else -> "Get Pro (₹1 Demo Payment)"
                            },
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                    }
                }

                // Benefits Card
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("ConnectPay Pro Benefits", style = MaterialTheme.typography.titleMedium)
                        ProBenefitRow(
                            icon = Icons.Default.DeleteForever,
                            title = "Delete messages for everyone",
                            subtitle = "Remove sent messages from all chat participants.",
                        )
                        HorizontalDivider()
                        ProBenefitRow(
                            icon = Icons.Default.CleaningServices,
                            title = "Clear complete chat history",
                            subtitle = "Wipe an entire conversation thread from your view in one tap.",
                        )
                        HorizontalDivider()
                        ProBenefitRow(
                            icon = Icons.Default.Verified,
                            title = "Pro badge on your profile",
                            subtitle = "Displays a verified PRO badge next to your ConnectPay username.",
                        )
                        HorizontalDivider()
                        ProBenefitRow(
                            icon = Icons.Default.Tune,
                            title = "Pro chat management tools",
                            subtitle = "Access chat insights, message stats, and transcript export.",
                        )
                    }
                }

                Text(
                    text = "Simulated demo subscription: ₹1 · 30-day manual pass · No real bank, UPI, or card charges.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun ProQrPaymentCard(
    session: ProPaymentSession,
    isChecking: Boolean,
    onCheckStatus: () -> Unit,
    onRegenerateQr: () -> Unit,
    onCopyLink: () -> Unit,
    onOpenInBrowser: () -> Unit,
    onDismiss: () -> Unit,
) {
    val semantic = LocalConnectPayColors.current
    val qrExpired = session.isQrExpired()
    val qrBitmap = remember(session.paymentUrl) {
        QrCodeHelper.generateQrBitmap(session.paymentUrl, sizePx = 560)
    }
    var copiedMessage by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(
            1.dp,
            if (qrExpired) semantic.danger else MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
        ),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusBadge(
                    text = "DEMO PAYMENT · ₹1",
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.primary,
                )
                StatusBadge(
                    text = if (qrExpired) "QR EXPIRED" else "WAITING FOR PAYMENT",
                    containerColor = if (qrExpired) semantic.dangerContainer else semantic.warningContainer,
                    contentColor = if (qrExpired) semantic.danger else semantic.warning,
                )
            }

            if (qrExpired) {
                Icon(
                    imageVector = Icons.Default.Schedule,
                    contentDescription = null,
                    tint = semantic.danger,
                    modifier = Modifier.size(44.dp),
                )
                Text(
                    text = "This Demo Payment QR has expired.",
                    style = MaterialTheme.typography.titleSmall,
                    color = semantic.danger,
                )
                Text(
                    text = "Generate a fresh QR code to complete your ₹1 simulated Pro payment.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Button(onClick = onRegenerateQr, modifier = Modifier.fillMaxWidth()) {
                    Text("Generate New QR")
                }
            } else {
                if (qrBitmap != null) {
                    Image(
                        bitmap = qrBitmap.asImageBitmap(),
                        contentDescription = "ConnectPay Pro Demo Payment QR",
                        modifier = Modifier
                            .size(220.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.White)
                            .padding(10.dp),
                    )
                }

                Text(
                    text = "Scan with Google Lens or any QR Scanner",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = "1. Scan this QR using Google Lens to open the hosted demo payment webpage.\n" +
                        "2. Tap \"Complete Demo Payment (₹1)\" on the webpage.\n" +
                        "3. Return here — ConnectPay Pro activates for 30 days automatically.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "Reference ID: ${session.paymentId}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            onCopyLink()
                            copiedMessage = true
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (copiedMessage) "Copied!" else "Copy URL")
                    }
                    OutlinedButton(
                        onClick = onOpenInBrowser,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Default.OpenInBrowser, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Open Page")
                    }
                }

                Button(
                    onClick = onCheckStatus,
                    enabled = !isChecking,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (isChecking) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Checking payment status...")
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Refresh Payment Status")
                    }
                }

                TextButton(onClick = onDismiss) {
                    Text("Cancel QR")
                }
            }
        }
    }
}

@Composable
private fun ProBenefitRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(20.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
