package com.sh1roko.sdjupocket.data.runtime

/** UI-only simulation. Its authorization code is deliberately not a real credential. */
class SimulatedElectricityRuntime(private val scenario: Scenario) : ElectricityRuntime {
    enum class Scenario { WAITING, EXPIRED, CANCELLED, INITIALIZATION_FAILED }

    private var cancelled = false

    override suspend fun initialize(): RuntimeResult<Unit> =
        if (scenario == Scenario.INITIALIZATION_FAILED) RuntimeResult.Failure(RuntimeFailure.INITIALIZATION_FAILED)
        else RuntimeResult.Success(Unit)

    override suspend fun startLogin(): RuntimeResult<LoginChallenge> {
        cancelled = false
        return RuntimeResult.Success(LoginChallenge("simulation", "simulation", System.currentTimeMillis() + 120_000))
    }

    override suspend fun pollLogin(challengeId: String): RuntimeResult<LoginStatus> = RuntimeResult.Success(
        when {
            cancelled || scenario == Scenario.CANCELLED -> LoginStatus.Cancelled
            scenario == Scenario.EXPIRED -> LoginStatus.Expired
            else -> LoginStatus.Waiting
        },
    )

    override suspend fun requestCode(): RuntimeResult<String> = RuntimeResult.Failure(RuntimeFailure.UNAVAILABLE)

    override suspend fun cancelLogin(challengeId: String) { cancelled = true }
    override suspend fun clearSession() { cancelled = true }
}
