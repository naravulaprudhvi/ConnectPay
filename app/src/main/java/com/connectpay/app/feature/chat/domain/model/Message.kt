package com.connectpay.app.feature.chat.domain.model

enum class MessageStatus(val rank: Int) {
    SENT(0),
    DELIVERED(1),
    READ(2);

    fun canAdvanceTo(target: MessageStatus): Boolean = target.rank > rank
}

data class Message(
    val id: String,
    val conversationId: String,
    val senderId: String,
    val receiverId: String,
    val content: String,
    /** Null while the server timestamp is still pending. */
    val sentAtMillis: Long?,
    /** Server timestamp when recipient device received/acknowledged this message. */
    val deliveredAtMillis: Long? = null,
    /** Server timestamp when recipient opened the conversation and read this message. */
    val readAtMillis: Long? = null,
    /** Group delivery receipts keyed by recipient UID -> delivery timestamp millis. */
    val deliveredBy: Map<String, Long> = emptyMap(),
    /** Group read receipts keyed by reader UID -> read timestamp millis. */
    val readBy: Map<String, Long> = emptyMap(),
    /** Stamped by the backend as sentAt + 15 days; clients must hide expired messages. */
    val expiresAtMillis: Long?,
    val status: MessageStatus = MessageStatus.SENT,
    val imageUrl: String? = null,
    val deletedFor: Set<String> = emptySet(),
    val deletedForEveryone: Boolean = false,
    val deletedAtMillis: Long? = null,
) {
    fun isDeletedFor(uid: String): Boolean = uid in deletedFor

    companion object {
        const val DELETED_FOR_EVERYONE_PLACEHOLDER = "This message was deleted"
    }
}
