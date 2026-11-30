package com.connectpay.app.feature.collections.presentation

import com.connectpay.app.feature.authentication.domain.AuthRepository
import com.connectpay.app.feature.authentication.domain.SessionState
import com.connectpay.app.feature.authentication.domain.model.UserProfile
import com.connectpay.app.feature.collections.domain.GroupCollectionRepository
import com.connectpay.app.feature.collections.domain.model.CollectionContribution
import com.connectpay.app.feature.collections.domain.model.CollectionStatus
import com.connectpay.app.feature.collections.domain.model.CollectionVisibility
import com.connectpay.app.feature.collections.domain.model.ContributeResult
import com.connectpay.app.feature.collections.domain.model.ContributorPrivacy
import com.connectpay.app.feature.collections.domain.model.CreatedCollectionResult
import com.connectpay.app.feature.collections.domain.model.GroupCollection
import com.connectpay.app.feature.collections.domain.model.ScannedCollectionDetails
import com.connectpay.app.feature.wallet.domain.WalletRepository
import com.connectpay.app.feature.wallet.domain.model.Wallet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ContributeCollectionViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `prefills suggested amount, blocks over-target amounts, and reuses idempotency key on retry`() = runTest {
        val repo = FakeCollectionRepo(
            collection = GroupCollection(
                id = "col_trip_01",
                title = "College Event Donation",
                description = "Annual fest fund",
                category = "Event",
                creatorId = "alice",
                creatorName = "Alice",
                targetAmountMinor = 500_000L,
                suggestedAmountMinor = 50_000L,
                collectedAmountMinor = 100_000L,
                remainingAmountMinor = 400_000L,
                contributorCount = 1,
                contributionCount = 1,
                status = CollectionStatus.ACTIVE,
                qrPayload = "connectpay://collect?id=col_trip_01&t=abcdef1234567890",
                shareUrl = "https://connectpay.app/collect/col_trip_01",
                expiresAtMillis = System.currentTimeMillis() + 86_400_000L,
            ),
            shouldFailFirst = true,
        )

        val vm = ContributeCollectionViewModel(
            collectionId = "col_trip_01",
            qrToken = "abcdef1234567890",
            authRepository = FakeAuthRepo("bob"),
            walletRepository = FakeWalletRepo(balanceMinor = 1_000_000L),
            collectionRepository = repo,
        )
        advanceUntilIdle()

        assertEquals("500.00", vm.uiState.value.amountInput)

        // Reject amount greater than remaining target
        vm.updateAmount("5000.00")
        vm.requestConfirmation()
        assertNotNull(vm.uiState.value.amountError)

        // Valid contribution reuses same idempotencyKey across retry
        vm.updateAmount("500.00")
        val stableKey = vm.uiState.value.idempotencyKey
        vm.requestConfirmation()
        assertTrue(vm.uiState.value.showConfirmDialog)

        vm.confirmContribution()
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.submitError)
        assertEquals(stableKey, vm.uiState.value.idempotencyKey)

        vm.confirmContribution()
        advanceUntilIdle()
        assertEquals("tx_col_99", vm.uiState.value.completedTransactionId)
        assertEquals(listOf(stableKey, stableKey), repo.recordedKeys)
    }

    private class FakeAuthRepo(override val currentUserId: String?) : AuthRepository {
        override val isFirebaseConfigured = true
        override fun observeSessionState(): Flow<SessionState> = MutableStateFlow(SessionState.SignedIn)
        override fun observeCurrentUserProfile(): Flow<UserProfile?> = MutableStateFlow(null)
        override suspend fun register(username: String, email: String, password: String) = Result.success(Unit)
        override suspend fun login(email: String, password: String) = Result.success(Unit)
        override suspend fun logout() = Unit
    }

    private class FakeWalletRepo(balanceMinor: Long) : WalletRepository {
        private val flow = MutableStateFlow<Wallet?>(Wallet("bob", balanceMinor))
        override fun observeWallet(userId: String) = flow
        override suspend fun ensureWallet() = Result.success(Unit)
        override suspend fun transfer(receiverId: String, amountMinor: Long, idempotencyKey: String) =
            Result.success("tx")
    }

    private class FakeCollectionRepo(
        private val collection: GroupCollection,
        private val shouldFailFirst: Boolean = false,
    ) : GroupCollectionRepository {
        val recordedKeys = mutableListOf<String>()

        override fun observeMyCollections(userId: String) = MutableStateFlow(listOf(collection))
        override fun observeCollection(collectionId: String) = MutableStateFlow<GroupCollection?>(collection)
        override fun observeContributions(collectionId: String, currentUserId: String, isCreator: Boolean) =
            MutableStateFlow(emptyList<CollectionContribution>())

        override suspend fun createCollection(
            title: String,
            description: String,
            category: String,
            targetAmountMinor: Long,
            suggestedAmountMinor: Long?,
            expiresAtMillis: Long,
            visibility: CollectionVisibility,
            contributorPrivacy: ContributorPrivacy,
            allowMultipleContributions: Boolean,
            conversationId: String?,
            invitedMemberIds: List<String>,
        ) = Result.success(
            CreatedCollectionResult(collection.id, collection.qrPayload, collection.shareUrl, collection.expiresAtMillis),
        )

        override suspend fun getCollectionDetails(qrPayloadOrId: String) =
            Result.success(ScannedCollectionDetails(collection, canContribute = true, alreadyContributed = false))

        override suspend fun contribute(
            collectionId: String,
            qrToken: String?,
            amountMinor: Long,
            idempotencyKey: String,
            note: String?,
            anonymousToOthers: Boolean,
        ): Result<ContributeResult> {
            recordedKeys += idempotencyKey
            if (shouldFailFirst && recordedKeys.size == 1) {
                return Result.failure(IllegalStateException("Network glitch"))
            }
            return Result.success(ContributeResult("tx_col_99", "c1", duplicate = false))
        }

        override suspend fun cancelCollection(collectionId: String) = Result.success(Unit)
    }
}
