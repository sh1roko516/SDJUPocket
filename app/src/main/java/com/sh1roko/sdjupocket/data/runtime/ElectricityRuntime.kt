package com.sh1roko.sdjupocket.data.runtime

/** A runtime implementation is responsible for its own process and session lifecycle. */
interface ElectricityRuntime {
    suspend fun initialize(): RuntimeResult<Unit>
    suspend fun startLogin(): RuntimeResult<LoginChallenge>
    suspend fun pollLogin(challengeId: String): RuntimeResult<LoginStatus>
    suspend fun requestCode(): RuntimeResult<String>
    suspend fun cancelLogin(challengeId: String)
    suspend fun clearSession()
}

sealed interface RuntimeResult<out T> {
    data class Success<T>(val value: T) : RuntimeResult<T>
    data class Failure(val reason: RuntimeFailure) : RuntimeResult<Nothing>
}

enum class RuntimeFailure {
    UNSUPPORTED, UNAVAILABLE, EXPIRED, CANCELLED, INITIALIZATION_FAILED, LOGIN_FAILED, NO_LOGIN_CHANNEL,
}

/** QR contents and identifiers must stay in memory and must not be logged. */
data class LoginChallenge(val id: String, val qrContent: String, val expiresAtMillis: Long)

sealed interface LoginStatus {
    data object Waiting : LoginStatus
    data object Scanned : LoginStatus
    /** This one-time code is consumed by the electricity service exactly once. */
    data class Authorized(val code: String) : LoginStatus
    data object Expired : LoginStatus
    data object Cancelled : LoginStatus
}

/** The release build has no compatible host runtime until one is supplied. */
class UnavailableElectricityRuntime : ElectricityRuntime {
    override suspend fun initialize(): RuntimeResult<Unit> = RuntimeResult.Failure(RuntimeFailure.UNSUPPORTED)
    override suspend fun startLogin(): RuntimeResult<LoginChallenge> = RuntimeResult.Failure(RuntimeFailure.UNSUPPORTED)
    override suspend fun pollLogin(challengeId: String): RuntimeResult<LoginStatus> = RuntimeResult.Failure(RuntimeFailure.UNSUPPORTED)
    override suspend fun requestCode(): RuntimeResult<String> = RuntimeResult.Failure(RuntimeFailure.UNSUPPORTED)
    override suspend fun cancelLogin(challengeId: String) = Unit
    override suspend fun clearSession() = Unit
}
