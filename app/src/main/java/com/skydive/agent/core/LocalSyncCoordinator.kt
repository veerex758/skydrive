package com.skydive.agent.core

import kotlinx.coroutines.CancellationException

data class SyncRunReport(
    val uploaded: Int,
    val downloaded: Int,
    val conflicts: List<SupabaseSyncConflict>,
    val unchanged: Int
)

class LocalSyncCoordinator(
    private val repository: TaskRepository,
    private val supabase: SupabaseAuthClient
) {
    suspend fun syncOnce(
        session: SupabaseAccountSession,
        deviceSession: SupabaseDeviceSession,
        deviceId: String,
        syncKey: ByteArray
    ): Result<SyncRunReport> {
        if (syncKey.size != 32) {
            return Result.failure(IllegalArgumentException("The unlocked SpaceDrive sync key is invalid."))
        }

        return try {
            val conflictsBefore = supabase.listPendingSyncConflicts(session, deviceSession).getOrThrow()
            val blockedKeys = conflictsBefore.map { key(it.entityType, it.entityId) }.toSet()
            val changes = repository.listDirtySyncChanges()
            var uploaded = 0
            var unchanged = 0

            for (change in changes) {
                if (key(change.entityType, change.entityId) in blockedKeys) {
                    unchanged++
                    continue
                }
                val encrypted = UserSyncKeyCrypto.encryptPayload(
                    syncKey = syncKey,
                    userId = session.userId,
                    entityType = change.entityType,
                    entityId = change.entityId,
                    plaintext = change.plaintext
                )
                val result = supabase.writeSyncItem(
                    session = session,
                    deviceSession = deviceSession,
                    deviceId = deviceId,
                    entityType = change.entityType,
                    entityId = change.entityId,
                    expectedVersion = change.expectedServerVersion,
                    ciphertext = encrypted.ciphertext,
                    payloadSha256 = encrypted.payloadSha256,
                    deleted = change.deleted
                ).getOrThrow()

                if (result.status == "applied") {
                    val serverVersion = result.version
                        ?: throw IllegalStateException("The server did not return the new sync version.")
                    repository.markSyncChangeUploaded(
                        entityType = change.entityType,
                        entityId = change.entityId,
                        serverVersion = serverVersion,
                        payloadSha256 = encrypted.payloadSha256,
                        deleted = change.deleted,
                        expectedLocalUpdatedAt = change.localUpdatedAt
                    )
                    uploaded++
                } else {
                    unchanged++
                }
            }

            val remoteItems = supabase.listSyncItems(session, deviceSession).getOrThrow()
            var downloaded = 0
            for (item in remoteItems) {
                val metadata = repository.syncMetadataFor(item.entityType, item.entityId)
                if (metadata?.dirty == true) {
                    unchanged++
                    continue
                }
                if (metadata != null &&
                    metadata.serverVersion == item.version &&
                    metadata.lastSyncedHash == item.payloadSha256
                ) {
                    continue
                }

                val plaintext = if (item.deleted) {
                    null
                } else {
                    UserSyncKeyCrypto.decryptPayload(
                        syncKey = syncKey,
                        userId = session.userId,
                        entityType = item.entityType,
                        entityId = item.entityId,
                        ciphertext = item.ciphertext
                    )
                }
                val applied = repository.applyRemoteSyncChange(
                    entityType = item.entityType,
                    entityId = item.entityId,
                    plaintext = plaintext,
                    serverVersion = item.version,
                    payloadSha256 = item.payloadSha256,
                    deleted = item.deleted,
                    remoteUpdatedAt = item.updatedAtMs
                )
                if (applied) downloaded++ else unchanged++
            }

            val conflictsAfter = supabase.listPendingSyncConflicts(session, deviceSession).getOrThrow()
            Result.success(
                SyncRunReport(
                    uploaded = uploaded,
                    downloaded = downloaded,
                    conflicts = conflictsAfter,
                    unchanged = unchanged
                )
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Result.failure(failure)
        }
    }

    private fun key(entityType: String, entityId: String) = "$entityType:$entityId"
}
