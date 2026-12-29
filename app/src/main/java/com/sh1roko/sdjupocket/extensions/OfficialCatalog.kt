package com.sh1roko.sdjupocket.extensions

/** Host trust anchor for the offline component preview. SHA-256 of the signing public key (SPKI). */
internal object OfficialCatalog {
    const val SOURCE = "pocket.components"
    const val PREFIX = "$SOURCE."
    const val FINGERPRINT = "05a15d7af81ac7dc5f6ede5ec42ede6756312c39b8ec2337a0bd1fdebaa4cccd"
}
