package com.smsagent.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query

@Dao
interface SmsMessageDao {

    @Query(
        """
        SELECT COUNT(*)
        FROM sms_messages
        WHERE messageHash = :messageHash
          AND receivedAtMillis >= :sinceMillis
        """,
    )
    fun countRecentByHash(messageHash: Int, sinceMillis: Long): Int

    @Insert
    fun insert(message: SmsMessageEntity): Long

    @Query(
        """
        SELECT *
        FROM sms_messages
        WHERE status IN (:statuses)
        ORDER BY receivedAtMillis ASC
        LIMIT :limit
        """,
    )
    fun getByStatuses(statuses: List<String>, limit: Int): List<SmsMessageEntity>

    @Query(
        """
        UPDATE sms_messages
        SET status = :status,
            lastError = :lastError,
            attemptCount = attemptCount + :attemptIncrement,
            updatedAtMillis = :updatedAtMillis
        WHERE id = :id
        """,
    )
    fun updateForwardState(
        id: Long,
        status: String,
        lastError: String?,
        attemptIncrement: Int,
        updatedAtMillis: Long,
    )

    @Query("SELECT * FROM sms_messages WHERE systemSmsId = :systemSmsId LIMIT 1")
    fun getBySystemSmsId(systemSmsId: Long): SmsMessageEntity?

    @Query("SELECT * FROM sms_messages WHERE receivedAtMillis >= :sinceMillis ORDER BY receivedAtMillis DESC")
    fun getRecentMessages(sinceMillis: Long): List<SmsMessageEntity>

    @Query("UPDATE sms_messages SET systemSmsId = :systemSmsId, updatedAtMillis = :updatedAtMillis WHERE id = :id")
    fun updateSystemSmsId(id: Long, systemSmsId: Long, updatedAtMillis: Long)

    @Query("SELECT * FROM sms_messages WHERE id = :id LIMIT 1")
    fun getById(id: Long): SmsMessageEntity?

    @Query("SELECT * FROM sms_messages WHERE systemSmsId IN (:systemSmsIds)")
    fun getBySystemSmsIds(systemSmsIds: List<Long>): List<SmsMessageEntity>

    @Query("SELECT * FROM sms_messages WHERE messageHash IN (:hashes)")
    fun getByMessageHashes(hashes: List<Int>): List<SmsMessageEntity>

    @Query("SELECT * FROM sms_messages WHERE source = :source ORDER BY receivedAtMillis DESC LIMIT :limit")
    fun getBySource(source: String, limit: Int): List<SmsMessageEntity>

    @Query("DELETE FROM sms_messages WHERE source = :source AND updatedAtMillis < :olderThanMillis")
    fun deleteOldBySource(source: String, olderThanMillis: Long): Int

    @Query("DELETE FROM sms_messages WHERE status IN (:statuses) AND updatedAtMillis < :olderThanMillis AND systemSmsId IS NULL")
    fun deleteOldUnlinkedByStatuses(statuses: List<String>, olderThanMillis: Long): Int

    @Query(
        """
        UPDATE sms_messages
        SET status = :newStatus,
            lastError = :reason,
            updatedAtMillis = :updatedAtMillis
        WHERE systemSmsId = :systemSmsId
          AND status IN (:fromStatuses)
        """,
    )
    fun updateStatusBySystemSmsId(
        systemSmsId: Long,
        fromStatuses: List<String>,
        newStatus: String,
        reason: String?,
        updatedAtMillis: Long,
    )

    @Query("DELETE FROM sms_messages WHERE systemSmsId = :systemSmsId AND status = :status")
    fun deleteBySystemSmsIdAndStatus(systemSmsId: Long, status: String)

    @Query("SELECT COUNT(*) FROM sms_messages WHERE status IN (:statuses)")
    fun countByStatuses(statuses: List<String>): Int

    @Query(
        """
        SELECT *
        FROM sms_messages
        WHERE status IN (:statuses)
          AND attemptCount < :maxAttempts
          AND receivedAtMillis >= :minReceivedAtMillis
        ORDER BY receivedAtMillis ASC
        LIMIT :limit
        """,
    )
    fun getAutoRetryable(
        statuses: List<String>,
        maxAttempts: Int,
        minReceivedAtMillis: Long,
        limit: Int,
    ): List<SmsMessageEntity>
}
