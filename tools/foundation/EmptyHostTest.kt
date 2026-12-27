import com.sh1roko.sdjupocket.platform.api.*
import com.sh1roko.sdjupocket.platform.runtime.ModuleRuntime
import com.sh1roko.sdjupocket.platform.runtime.ModuleState
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** Compiled as a separate consumer with no application classes, school providers or Android SDK. */
class EmptyHostTest {
    interface LocalClock { fun read(): Int }

    @Test fun hostStartsWithoutAnySchoolModule() = runBlocking {
        val empty = ModuleRuntime(emptyList())
        try {
            check(empty.order.isEmpty())
            check(empty.diagnostics.isEmpty())
        } finally {
            empty.app.close()
        }

        val clock = Offer(Key("local.clock", LocalClock::class), Version(1, 0, 0))
        var starts = 0
        var stops = 0
        val module = object : PocketModule {
            override val descriptor = Descriptor("local.clock", clock.version, Scope.APP, provides = listOf(clock))
            override fun create(inputs: Inputs) = object : ModuleSession {
                override suspend fun start(outputs: Outputs) {
                    starts++
                    outputs.bind(clock, object : LocalClock { override fun read() = 7 })
                }

                override suspend fun stop() { stops++ }
            }
        }
        val runtime = ModuleRuntime(listOf(module))
        try {
            val id = module.descriptor.id
            check(starts == 0 && runtime.app.state(id) == ModuleState.IDLE)
            val first = runtime.app.child()
            val service = first.service(id, clock)
            check(service.read() == 7)
            first.close()
            check(service === runtime.app.child().service(id, clock))
            check(starts == 1 && stops == 0)
        } finally {
            runtime.app.close()
        }
        check(stops == 1)
    }
}
