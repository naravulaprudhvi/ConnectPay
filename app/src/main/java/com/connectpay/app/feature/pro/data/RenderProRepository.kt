package com.connectpay.app.feature.pro.data

import com.connectpay.app.core.common.suspendRunCatching
import com.connectpay.app.core.firebase.FirebaseProvider
import com.connectpay.app.core.network.ConnectPayApiClient
import com.connectpay.app.feature.authentication.domain.AuthRepository
import com.connectpay.app.feature.authentication.domain.model.UserProfile
import com.connectpay.app.feature.pro.domain.ProRepository
import com.connectpay.app.feature.pro.domain.model.ProPaymentSession
import com.connectpay.app.feature.pro.domain.model.ProSubscriptionState
import com.connectpay.app.feature.pro.domain.model.ProSubscriptionStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONObject
import java.util.Locale
import kotlin.math.ceil

class RenderProRepository(
    private val firebase: FirebaseProvider,
    private val authRepository: AuthRepository,
    private val apiClient: ConnectPayApiClient,
) : ProRepository {

    override fun observeProStatus(): Flow<ProSubscriptionState> =
        authRepository.observeCurrentUserProfile().map { profile ->
            resolveFromProfile(profile)
        }

    override suspend fun refreshProStatus(): Result<ProSubscriptionState> = suspendRunCatching {
        if (!firebase.isConfigured || authRepository.currentUserId == null || !apiClient.isConfigured) {
            return@suspendRunCatching ProSubscriptionState()
        }
        val json = apiClient.getJson("/api/pro/status")
        val rawStatus = json.optString("status", "FREE").uppercase(Locale.US)
        val status = runCatching { ProSubscriptionStatus.valueOf(rawStatus) }
            .getOrDefault(ProSubscriptionStatus.FREE)
        ProSubscriptionState(
            plan = json.optString("plan", "FREE"),
            planName = json.optString("planName", "ConnectPay Pro"),
            status = status,
            isProActive = json.optBoolean("isProActive", false),
            startedAtMillis = if (json.isNull("startedAtMillis")) null else json.optLong("startedAtMillis").takeIf { it > 0L },
            expiresAtMillis = if (json.isNull("expiresAtMillis")) null else json.optLong("expiresAtMillis").takeIf { it > 0L },
            remainingDays = json.optInt("remainingDays", 0).coerceAtLeast(0),
            lastPaymentId = if (json.isNull("lastPaymentId")) null else json.optString("lastPaymentId").takeIf { it.isNotBlank() },
            priceMinor = json.optLong("priceMinor", ProSubscriptionState.PRO_PRICE_MINOR),
            durationDays = json.optInt("durationDays", ProSubscriptionState.PRO_DURATION_DAYS),
        )
    }

    override suspend fun createProPayment(): Result<ProPaymentSession> = suspendRunCatching {
        check(firebase.isConfigured) { "Firebase is not configured." }
        check(apiClient.isConfigured) { "NOTIFICATION_BACKEND_URL is not configured." }
        val json = apiClient.postJson("/api/pro/create-payment", JSONObject())
        ProPaymentSession(
            paymentId = json.getString("paymentId"),
            paymentUrl = json.getString("paymentUrl"),
            amountMinor = json.optLong("amountMinor", ProSubscriptionState.PRO_PRICE_MINOR),
            durationDays = json.optInt("durationDays", ProSubscriptionState.PRO_DURATION_DAYS),
            status = json.optString("status", "PENDING"),
            createdAtMillis = json.optLong("createdAtMillis", System.currentTimeMillis()),
            expiresAtMillis = json.optLong("expiresAtMillis", System.currentTimeMillis() + 900_000L),
        )
    }

    override suspend fun getPaymentDetails(paymentId: String): Result<ProPaymentSession> = suspendRunCatching {
        check(apiClient.isConfigured) { "NOTIFICATION_BACKEND_URL is not configured." }
        val res = apiClient.getPublicJson("/api/pro/payment/$paymentId")
        val p = res.optJSONObject("payment") ?: res
        val urlRoot = com.connectpay.app.BuildConfig.NOTIFICATION_BACKEND_URL.trim().trimEnd('/')
        ProPaymentSession(
            paymentId = p.getString("paymentId"),
            paymentUrl = "$urlRoot/pro/pay/${p.getString("paymentId")}",
            amountMinor = p.optLong("amountMinor", ProSubscriptionState.PRO_PRICE_MINOR),
            durationDays = p.optInt("durationDays", ProSubscriptionState.PRO_DURATION_DAYS),
            status = p.optString("status", "PENDING"),
            createdAtMillis = p.optLong("createdAtMillis", 0L),
            expiresAtMillis = p.optLong("expiresAtMillis", 0L),
            completedAtMillis = if (p.isNull("completedAtMillis")) null else p.optLong("completedAtMillis").takeIf { it > 0L },
            transactionId = if (p.isNull("transactionId")) null else p.optString("transactionId").takeIf { it.isNotBlank() },
            subscriptionExpiresAtMillis = if (p.isNull("subscriptionExpiresAtMillis")) null else p.optLong("subscriptionExpiresAtMillis").takeIf { it > 0L },
        )
    }

    companion object {
        private const val DAY_MS = 24L * 60L * 60L * 1000L

        internal fun resolveFromProfile(
            profile: UserProfile?,
            nowMillis: Long = System.currentTimeMillis(),
        ): ProSubscriptionState {
            if (profile == null) return ProSubscriptionState()
            val expires = profile.subscriptionExpiresAtMillis
            val rawStatus = profile.subscriptionStatus?.uppercase(Locale.US)
            return when {
                profile.isProActive(nowMillis) && expires != null -> {
                    val remaining = ceil((expires - nowMillis).toDouble() / DAY_MS.toDouble())
                        .toInt()
                        .coerceAtLeast(1)
                    ProSubscriptionState(
                        plan = ProSubscriptionState.PRO_PLAN_ID,
                        status = ProSubscriptionStatus.ACTIVE,
                        isProActive = true,
                        startedAtMillis = profile.subscriptionStartedAtMillis,
                        expiresAtMillis = expires,
                        remainingDays = remaining,
                        lastPaymentId = profile.lastPaymentId,
                    )
                }
                expires != null && (rawStatus == "ACTIVE" || rawStatus == "EXPIRED") -> {
                    ProSubscriptionState(
                        plan = "FREE",
                        status = ProSubscriptionStatus.EXPIRED,
                        isProActive = false,
                        startedAtMillis = profile.subscriptionStartedAtMillis,
                        expiresAtMillis = expires,
                        remainingDays = 0,
                        lastPaymentId = profile.lastPaymentId,
                    )
                }
                else -> ProSubscriptionState()
            }
        }
    }
}
