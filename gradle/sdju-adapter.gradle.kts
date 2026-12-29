import groovy.json.JsonSlurper
import java.security.MessageDigest
import java.util.HexFormat

// Consume the reviewed sources with the host contracts. Never bundle a second SDK or JSON class.
val module = project.name.removePrefix("sdju-")
val lock = layout.projectDirectory.file("lock.json")
val sdkLock = rootProject.layout.projectDirectory.file("vendor/sdk/lock.json")
val api = JsonSlurper().parse(sdkLock.asFile) as Map<*, *>
val sdkFiles = (api["sha256"] as Map<*, *>).keys.filterIsInstance<String>()
    .filter { it.startsWith("contracts/$module/") }
    .map { rootProject.layout.projectDirectory.file(it).asFile }
val common = rootProject.layout.projectDirectory.file(
    "core/common/src/main/kotlin/com/sh1roko/sdjupocket/core/common/BoundedJson.kt",
)
val sources = layout.projectDirectory.dir("src")
val snapshot = JsonSlurper().parse(lock.asFile) as Map<*, *>
val usesSdk = module != "epay"
val usesReader = module in setOf("academic", "epay", "map", "notice", "schedule")
val epayLock = rootProject.layout.projectDirectory.file("adapters/sdju-epay/lock.json")
group = "com.sh1roko.sdjupocket.adapters"
version = requireNotNull(snapshot["version"])

val verifySnapshot = tasks.register("verifySnapshot") {
    inputs.dir(sources)
    inputs.file(lock)
    if (usesSdk) inputs.files(sdkLock, sdkFiles)
    if (usesReader) inputs.file(common)
    if (module == "card") inputs.file(epayLock)
    doLast {
        val digest = MessageDigest.getInstance("SHA-256")
        fun hash(file: File): String {
            val bytes = file.readText().replace("\r\n", "\n").toByteArray()
            return HexFormat.of().formatHex(digest.digest(bytes))
        }
        if (usesSdk) {
            val contracts = sdkFiles.associate { it.name to hash(it) }
            check(contracts.isNotEmpty() && contracts.size == sdkFiles.size &&
                snapshot["adapterApi"] == api["adapterApi"] && contracts == snapshot["contracts"]) {
                "SDJU $module adapter and host contracts differ"
            }
        }
        if (usesReader) {
            check(hash(common.asFile) == snapshot["jsonSha256"]) { "SDJU JSON reader differs from host" }
        }
        if (module == "card") {
            val epay = JsonSlurper().parse(epayLock.asFile) as Map<*, *>
            check(snapshot["revision"] == epay["revision"]) { "Review card and epay at the same revision" }
        }
        val actual = sources.asFile.walkTopDown().filter { it.isFile }.associate { file ->
            file.relativeTo(sources.asFile).invariantSeparatorsPath to hash(file)
        }
        check(actual.isNotEmpty() && actual == snapshot["sha256"]) {
            "SDJU $module snapshot changed. Review the adapter and run tools/sdk/sdju.py --from <repo>"
        }
    }
}

tasks.named("compileKotlin") { dependsOn(verifySnapshot) }
