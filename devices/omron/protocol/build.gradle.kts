// The Omron blood pressure monitors' protocol, free of Android and of the app: the advertisement's
// status, the secure session (the ECDH pairing, the key it leaves, the AES-CCM frames), the
// memory protocol those frames carry, the stored record, the clock record and the model catalog.
// Package names are the app's (`devices/omron`). The link, the pairing, the sync and the Health
// Connect mapping are :devices:omron's, which depends on this module. Ported from hass-omron
// (MIT): see NOTICE.
plugins {
    id("openwatch.jvm.library")
    // The same Android lint rules as the other protocol modules (build-logic/).
    id("com.android.lint")
    // The simulated monitor, which :devices:omron's tests pair and sync with too.
    `java-test-fixtures`
}

// Every family's bytes live in a module named `protocol`; the family in the group keeps the
// module identities apart.
group = "${group}.devices.omron"

kotlin {
    explicitApi()
}

lint {
    // "Insecure random numbers on Android 4.3 and older", of the session's key pair: this plain
    // module has no minSdk to tell lint the app's is 26.
    disable += "TrulyRandom"
}

dependencies {
    // The session waits between tries: a coroutine type in no signature but `suspend`.
    api(libs.kotlinx.coroutines.core)
    // AES-CCM and AES-CMAC, which Android does not ship, and the scan filter the advertisement's
    // counter is listened for with, which is in a public signature.
    api(project(":core:model"))

    testFixturesImplementation(project(":core:model"))

    testImplementation(libs.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
}
