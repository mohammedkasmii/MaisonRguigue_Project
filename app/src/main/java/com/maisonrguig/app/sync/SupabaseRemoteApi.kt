package com.maisonrguig.app.sync

import android.content.Context
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.MemoryCodeVerifierCache
import io.github.jan.supabase.auth.SessionManager
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.auth.user.UserSession
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.exceptions.HttpRequestException
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Calls the four tablet functions of the shared backend through supabase-kt 3.9. */
class SupabaseRemoteApi(
    supabaseUrl: String,
    supabaseKey: String,
    sessionManager: SessionManager,
) : RemoteApi {
    private val client: SupabaseClient =
        createSupabaseClient(supabaseUrl, supabaseKey) {
            install(Auth) {
                this.sessionManager = sessionManager
                // Password sign-in only: no browser flow, no deep links.
                codeVerifierCache = MemoryCodeVerifierCache()
                enableLifecycleCallbacks = false
            }
            install(Postgrest)
        }

    override suspend fun hasSession(): Boolean {
        client.auth.awaitInitialization()
        return client.auth.currentSessionOrNull() != null
    }

    override suspend fun signIn(email: String, password: String) {
        call {
            client.auth.signInWith(Email) {
                this.email = email.trim()
                this.password = password
            }
        }
    }

    override suspend fun submit(command: OutgoingCommand): SubmitResult =
        try {
            if (!hasSession()) {
                SubmitResult.RetryLater(NOT_SIGNED_IN)
            } else {
                val parameters =
                    buildJsonObject {
                        put("p_command_id", command.commandId)
                        put("p_command_type", command.commandType)
                        put("p_payload", Json.parseToJsonElement(command.payloadJson))
                    }
                val body = RemoteJson.parseToJsonElement(call { client.postgrest.rpc("submit_command", parameters).data }).jsonObject
                parseSubmitResult(body)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (problem: RemoteProblem) {
            SubmitResult.RetryLater(problem.message ?: SERVER_ERROR)
        }

    override suspend fun pullDirectory(): DirectoryDto =
        RemoteJson.decodeFromString(DirectoryDto.serializer(), call { client.postgrest.rpc("pull_directory").data })

    override suspend fun pullChanges(afterSeq: Long, limit: Int): ChangesDto {
        val parameters =
            buildJsonObject {
                put("p_after_seq", afterSeq)
                put("p_limit", limit)
            }
        return RemoteJson.decodeFromString(ChangesDto.serializer(), call { client.postgrest.rpc("pull_changes", parameters).data })
    }

    override suspend fun orderHistory(orderId: String, actorStaffId: String): HistoryResponseDto {
        val parameters =
            buildJsonObject {
                put("p_order_id", orderId)
                put("p_actor_staff_id", actorStaffId)
            }
        return RemoteJson.decodeFromString(HistoryResponseDto.serializer(), call { client.postgrest.rpc("order_history", parameters).data })
    }

    /** Turns SDK and network failures into a [RemoteProblem] with a French explanation. */
    private suspend fun <T> call(block: suspend () -> T): T =
        try {
            client.auth.awaitInitialization()
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: HttpRequestException) {
            throw RemoteProblem("Pas de connexion au serveur. Les enregistrements restent sur cette tablette.", failure)
        } catch (failure: RestException) {
            throw RemoteProblem(describe(failure), failure)
        } catch (failure: java.io.IOException) {
            throw RemoteProblem("Pas de connexion au serveur. Les enregistrements restent sur cette tablette.", failure)
        }

    private fun describe(failure: RestException): String {
        val text = failure.message.orEmpty()
        return when {
            "TABLET_NOT_ACTIVE" in text -> "Cette tablette a été retirée par l'administrateur : ses envois sont bloqués."
            "TABLET_NOT_ENROLLED" in text -> "Ce compte n'est pas celui d'une tablette enregistrée."
            "invalid_credentials" in text || "Invalid login credentials" in text -> "Identifiant ou mot de passe de la tablette incorrect."
            failure.statusCode == 401 -> "Session de la tablette expirée : reconnectez la tablette."
            failure.statusCode == 403 -> "Accès refusé par le serveur."
            else -> "$SERVER_ERROR (HTTP ${failure.statusCode})."
        }
    }

    companion object {
        const val NOT_SIGNED_IN = "Tablette non connectée au serveur."
        private const val SERVER_ERROR = "Erreur du serveur, nouvel essai plus tard"

        internal fun parseSubmitResult(body: JsonObject): SubmitResult =
            when (body["status"]?.jsonPrimitive?.contentOrNull) {
                "accepted" -> SubmitResult.Accepted(body["reference"]?.jsonPrimitive?.contentOrNull)
                "rejected" ->
                    SubmitResult.Rejected(
                        code = body["code"]?.jsonPrimitive?.contentOrNull ?: "REJECTED",
                        message = body["message"]?.jsonPrimitive?.contentOrNull ?: "Refusé par le serveur.",
                    )
                else -> SubmitResult.RetryLater("Réponse inattendue du serveur.")
            }
    }
}

/**
 * Keeps this tablet's backend session in app-private preferences (backups are disabled in the
 * manifest). The session belongs to the tablet account, not to a staff member.
 */
class PreferencesSessionManager(context: Context) : SessionManager {
    private val preferences = context.applicationContext.getSharedPreferences("backend_session", Context.MODE_PRIVATE)
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    override suspend fun saveSession(session: UserSession) {
        preferences.edit().putString(KEY, json.encodeToString(UserSession.serializer(), session)).commit()
    }

    override suspend fun loadSession(): UserSession {
        val stored = preferences.getString(KEY, null) ?: throw io.github.jan.supabase.auth.exception.NoSessionFoundException()
        return json.decodeFromString(UserSession.serializer(), stored)
    }

    override suspend fun deleteSession() {
        preferences.edit().remove(KEY).commit()
    }

    private companion object {
        const val KEY = "session"
    }
}
