import groovy.json.JsonSlurper
import java.security.MessageDigest
import java.util.HexFormat

plugins {
    id("sdjupocket.jvm.library")
}

// Compile the reviewed source snapshot with the host's own contracts, never a second API JAR.
val snapshot = JsonSlurper().parse(file("lock.json")) as Map<*, *>
group = "com.sh1roko.sdjupocket.adapters"
version = requireNotNull(snapshot["version"])

dependencies {
    api(project(":contracts:notice"))
    implementation(libs.coroutines.core)
    implementation(libs.jsoup)
    implementation(libs.okhttp)
    compileOnly(libs.json.test)
    testImplementation(libs.json.test)
}

val verifySnapshot = tasks.register("verifySnapshot") {
    val sources = layout.projectDirectory.dir("src")
    val lock = layout.projectDirectory.file("lock.json")
    val sdkLock = rootProject.layout.projectDirectory.file("vendor/sdk/lock.json")
    val contracts = rootProject.layout.projectDirectory.dir("contracts/notice/src/main/kotlin/com/sh1roko/sdjupocket/contracts/notice")
    inputs.dir(contracts)
    inputs.dir(sources)
    inputs.files(lock, sdkLock)
    doLast {
        val pinned = JsonSlurper().parse(lock.asFile) as Map<*, *>
        val api = JsonSlurper().parse(sdkLock.asFile) as Map<*, *>
        fun hashes(root: File): Map<String, String> {
            val digest = MessageDigest.getInstance("SHA-256")
            return root.walkTopDown().filter { it.isFile }.associate { file ->
                val bytes = file.readText().replace("\r\n", "\n").toByteArray()
                file.relativeTo(root).invariantSeparatorsPath to HexFormat.of().formatHex(digest.digest(bytes))
            }
        }
        check(pinned["adapterApi"] == api["adapterApi"] && hashes(contracts.asFile) == pinned["contracts"]) {
            "SDJU notice adapter and host notice contracts differ"
        }
        val actual = hashes(sources.asFile)
        check(actual.isNotEmpty() && actual == pinned["sha256"]) {
            "SDJU notice snapshot changed. Review the adapter checkout and run tools/sdk/sdju.py --from <repo>"
        }
    }
}

tasks.named("compileKotlin") { dependsOn(verifySnapshot) }
