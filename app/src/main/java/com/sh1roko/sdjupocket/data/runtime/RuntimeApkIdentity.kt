package com.sh1roko.sdjupocket.data.runtime

/** Only a fully verified package can reach the component loader. */
internal enum class RuntimeApkIdentity(val versionCode: Long, val digest: String) {
    BETA_110(110, "4ac762d7a158303a9bb679cac04f82aa70424f9f434953d0545b0185caf9a520"),
    // Recognized solely to explain the host rejection. Do not execute this build.
    HOST_RESTRICTED_202(202, "84ad3c819da6738aeca241291f3b936c338e88692d30e7fa8b6716c9f243a940");

    fun verifies(packageName: String, version: Long, certificate: String?): Boolean =
        packageName == "github.ryf5584.weappdev" && version == versionCode &&
            certificate == "03cf72f3de34a727c05aaa1f49cc8f243f1e9ab52bcc7832c32cd57dedc24549"

    companion object {
        fun identify(sha256: String): RuntimeApkIdentity? = entries.singleOrNull { it.digest == sha256 }
    }
}
