package com.maisonrguig.app.sync

/*
 * Contracts for the later Supabase sync. Nothing in this PR implements or calls them.
 *
 * Intended design (PROJECT_PLAN.md §6):
 * - An implementation calls one Supabase database function per command type, passing commandId,
 *   payloadJson, and payloadSha256. The server records processed commands so a retry returns the
 *   original result and a reused ID with different content is rejected.
 * - Commands are sent in local order (outbox localSeq). A rejected command blocks only commands that
 *   depend on it (dependsOnCommandId); unrelated commands continue.
 * - The Supabase SDK stays behind these interfaces so it can be replaced or upgraded (supabase-kt 3.x -> 4.x).
 */

/** The envelope uploaded for one outbox row. */
data class OutgoingCommand(
    val commandId: String,
    val commandType: String,
    val payloadJson: String,
    val payloadSha256: String,
    val dependsOnCommandId: String?,
)

sealed interface SubmitResult {
    /** The server applied the command, now or on an earlier attempt (idempotent replay). */
    data class Accepted(val serverReference: String?) : SubmitResult

    /** Permanent refusal (validation, permission, changed payload). Keep the row and show "needs attention". */
    data class Rejected(val code: String, val message: String) : SubmitResult

    /** Temporary failure (no network, timeout, server error). Keep the row PENDING and retry later. */
    data class RetryLater(val reason: String) : SubmitResult
}

/** Sends one command to the shared backend. Must be safe to call again with the same command. */
interface CommandGateway {
    suspend fun submit(command: OutgoingCommand): SubmitResult
}

/** Triggers an upload pass: immediately while the app is open, and via WorkManager after outages or restarts. */
interface SyncScheduler {
    fun requestSync()
}
