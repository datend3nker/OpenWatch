// The Huawei bands' and watches' protocol, free of Android and of the app: the frames and their
// slices, the tagged values they carry, the pairing (the three handshakes a band may ask for and
// the keys they leave), the sealed session, and each service's messages. Package names are the
// app's (`devices/huawei`). The link, the pairing flow, the sync and the Health Connect mapping
// are :devices:huawei's, which depends on this module. Ported code (AGPL-3.0): see
// NOTICE.
plugins {
    id("openwatch.jvm.library")
    // The same Android lint rules as the other protocol modules (build-logic/).
    id("com.android.lint")
    // The simulated band, which :devices:huawei's tests pair and sync with too.
    `java-test-fixtures`
}

// Every family's bytes live in a module named `protocol`; the family in the group keeps the
// module identities apart.
group = "${group}.devices.huawei"

kotlin {
    explicitApi()
}

lint {
    // "Insecure random numbers on Android 4.3 and older", of the session's nonces: this plain
    // module has no minSdk to tell lint the app's is 26.
    disable += "TrulyRandom"
}

dependencies {
    // A request waits for its answer: coroutine types are in the session's signatures.
    api(libs.kotlinx.coroutines.core)

    testFixturesImplementation(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
}
