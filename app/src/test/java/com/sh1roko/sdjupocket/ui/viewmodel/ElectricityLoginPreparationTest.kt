package com.sh1roko.sdjupocket.ui.viewmodel

import com.sh1roko.sdjupocket.data.runtime.ElectricityRuntime
import com.sh1roko.sdjupocket.data.runtime.LoginChallenge
import com.sh1roko.sdjupocket.data.runtime.RuntimeApkImporter.Result
import com.sh1roko.sdjupocket.data.runtime.RuntimeFailure
import com.sh1roko.sdjupocket.data.runtime.RuntimeResult
import com.sh1roko.sdjupocket.data.runtime.UnavailableElectricityRuntime
import com.sh1roko.sdjupocket.school.SchoolId
import com.sh1roko.sdjupocket.school.SchoolServices
import com.sh1roko.sdjupocket.school.SchoolSource
import com.sh1roko.sdjupocket.school.SchoolSources
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ElectricityLoginPreparationTest {
    private val events = mutableListOf<String>()
    private val runtime = object : ElectricityRuntime by UnavailableElectricityRuntime() {
        override suspend fun initialize(): RuntimeResult<Unit> {
            events += "initialize"
            return RuntimeResult.Success(Unit)
        }
        override suspend fun startLogin(): RuntimeResult<LoginChallenge> {
            events += "challenge"
            return RuntimeResult.Success(LoginChallenge("test", "test", Long.MAX_VALUE))
        }
    }

    @Test fun selectionStartsExactlyOneChallengeAfterImport() = runBlocking {
        val result = prepareElectricityLogin(runtime, { events += "import"; Result.READY }, { true }) {
            events += "starting"
        }
        assertTrue(result is LoginPreparation.Ready)
        assertEquals(listOf("import", "initialize", "starting", "challenge"), events)
    }

    @Test fun unavailableChannelsShowAnActionableFailure() = runBlocking {
        val unavailable = object : ElectricityRuntime by runtime {
            override suspend fun startLogin() = RuntimeResult.Failure(RuntimeFailure.NO_LOGIN_CHANNEL)
        }
        val result = prepareElectricityLogin(unavailable, null, { true }) {}
        assertEquals("当前没有可用的微信登录渠道，请稍后重试", (result as LoginPreparation.Failed).message)
    }

    @Test fun rejectedSelectionNeverStartsPreviouslyActiveRuntime() = runBlocking {
        for (result in Result.entries.filterNot { it == Result.READY }) {
            val outcome = prepareElectricityLogin(runtime, { result }, { true }) { error("unexpected start") }
            assertTrue(outcome is LoginPreparation.Failed)
        }
        assertTrue(events.isEmpty())
    }

    @Test fun existingRuntimeDoesNotNeedAnotherImport() = runBlocking {
        val result = prepareElectricityLogin(runtime, null, { true }) {}
        assertTrue(result is LoginPreparation.Ready)
        assertEquals(listOf("initialize", "challenge"), events)
    }

    @Test fun accountChangeDuringImportStopsBeforeInitialization() = runBlocking {
        var current = true
        val result = prepareElectricityLogin(runtime, { current = false; Result.READY }, { current }) {}
        assertTrue(result is LoginPreparation.Failed)
        assertTrue(events.isEmpty())
    }

    @Test fun changingSchoolDuringInitializationRetiresLoginEvenAfterSwitchingBack() = runBlocking {
        val other = SchoolSource(SchoolId("harbor"), Unit)
        val schools = SchoolSources(SchoolSource(SchoolId.Sdju, Unit), other)
        val visit = schools.state.value
        val switching = object : ElectricityRuntime by runtime {
            override suspend fun initialize(): RuntimeResult<Unit> {
                assertTrue(schools.select(visit, other.id))
                assertFalse(schools.state.value.allowsWeChat(SchoolServices.Sdju))
                assertTrue(schools.select(schools.state.value, SchoolId.Sdju))
                return RuntimeResult.Success(Unit)
            }
        }
        assertFalse(visit.allowsWeChat(SchoolServices(SchoolId.Sdju, emptySet())))
        val result = prepareElectricityLogin(switching, null, { visit.allowsWeChat(SchoolServices.Sdju) }) {
            error("stale visit must not create a challenge")
        }
        assertTrue(result is LoginPreparation.Failed)
        assertTrue(schools.state.value.allowsWeChat(SchoolServices.Sdju))
        assertTrue(events.isEmpty())
    }

    @Test fun cancellationWhileReadingStopsLogin() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val pending = CompletableDeferred<Result>()
        val task = launch {
            prepareElectricityLogin(runtime, { started.complete(Unit); pending.await() }, { true }) {}
        }
        started.await()
        task.cancelAndJoin()
        assertTrue(events.isEmpty())
    }

    @Test fun initializationFailureCannotShowChallenge() = runBlocking {
        val failed = object : ElectricityRuntime by runtime {
            override suspend fun initialize() = RuntimeResult.Failure(RuntimeFailure.INITIALIZATION_FAILED)
        }
        val result = prepareElectricityLogin(failed, { Result.READY }, { true }) { error("unexpected start") }
        assertTrue(result is LoginPreparation.Failed)
        assertTrue(events.isEmpty())
    }
}
