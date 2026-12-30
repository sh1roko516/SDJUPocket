package com.sh1roko.sdjupocket.dev

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/** Explicitly invoked on a test device. Never shipped in either application APK. */
class ComputeChecks : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val checks = mutableListOf<String>()
        val output = Bundle()
        var current = "initialization"
        try {
            runBlocking {
                suspend fun invoke(source: String): ComputeResult = ComputeRunner.run(targetContext,
                    Computation(source.encodeToByteArray(), """{"name":"学校🎓"}""".encodeToByteArray()))
                suspend fun expect(name: String, script: String, expected: ComputeResult) {
                    current = name
                    val result = invoke(script)
                    check(result == expected) { (result as? ComputeResult.Failure)?.name ?: "unexpected text" }
                    checks.add(name)
                }
                val ok = "export function compute(s){return s.name + (2+3)}"
                val answer = ComputeResult.Text("学校🎓5")
                expect("unicode", ok, answer)
                expect("no host APIs", """
                    export function compute() {
                        globalThis.marker = 42;
                        return [typeof fetch,typeof std,typeof os,typeof require,typeof Java].join(',');
                    }
                """, ComputeResult.Text(List(5) { "undefined" }.joinToString(",")))
                expect("fresh global", "export function compute(){return typeof globalThis.marker}",
                    ComputeResult.Text("undefined"))
                expect("loop", "export function compute(){while(true){}}", ComputeResult.Failure.TIMEOUT)
                expect("after loop", ok, answer)
                expect("memory", "export function compute(){return 'x'.repeat(20 * 1024 * 1024)}",
                    ComputeResult.Failure.LIMIT)
                expect("after memory", ok, answer)
                expect("exact output", "export function compute(){return '🎓'.repeat(1024)}",
                    ComputeResult.Text("🎓".repeat(1024)))
                expect("output cap", "export function compute(){return 'x'.repeat(4097)}",
                    ComputeResult.Failure.CONTRACT)
                expect("promise", "export async function compute(){return 'x'}", ComputeResult.Failure.CONTRACT)
                expect("missing export", "const value=1", ComputeResult.Failure.CONTRACT)
                expect("exception", "export function compute(){throw Error('do not forward')}",
                    ComputeResult.Failure.SCRIPT)
                expect("no imports", "import 'os';export function compute(){return 'x'}", ComputeResult.Failure.SCRIPT)
                current = "cancellation"
                check(withTimeoutOrNull(125L) { invoke("export function compute(){while(true){}}") } == null)
                checks.add(current)
                expect("after cancel", ok, answer)
                current = "legacy rebind"
                repeat(3) {
                    val source = "export function compute() {return 'rebound'}"
                    val input = Computation(source.encodeToByteArray(), "{}".encodeToByteArray())
                    check(ComputeRunner.run(targetContext, input, legacyBinding = true) == ComputeResult.Text("rebound"))
                }
                checks.add(current)
            }
            output.putString("passed", checks.joinToString())
            finish(Activity.RESULT_OK, output)
        } catch (error: Throwable) {
            output.putString("passed", checks.joinToString())
            output.putString("failed", "$current · ${error.javaClass.simpleName} ${error.message?.take(80)}")
            finish(Activity.RESULT_CANCELED, output)
        }
    }
}
