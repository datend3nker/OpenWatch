// The Omron blood pressure monitors of the secure session, as one device family, `OMRON`. Its
// bytes are :devices:omron:protocol's; here are the link over the shared GattLink, the pairing
// the app's add flow runs, the key it keeps, the sync that reads the monitor's memory, the scan
// that hears a new reading with its receiver (in its manifest) and its worker, and the Health
// Connect mapping of a reading. In the app's package `devices/omron`. It binds its own family
// (OmronModule) and depends on the shared device core and on no other family.
plugins {
    id("openwatch.android.library")
    alias(libs.plugins.hilt.android)
    alias(libs.plugins.ksp)
}

android {
    namespace = "tech.mmarca.openwatch.devices.omron"
    // SDK levels, the ci and nightly build types and test sizing: openwatch.android.library.

    defaultConfig {
        minSdk = 26
    }

    lint {
        // As the app's: Weblate translates the strings, a language at a time.
        disable += setOf("MissingTranslation")
    }
}

dependencies {
    // Public signatures carry the device contracts, the measurement sink and the protocol's values.
    api(project(":devices:core"))
    api(project(":devices:omron:protocol"))
    // SecretSeal, which seals the session key at rest.
    implementation(project(":wearlink"))
    implementation(libs.androidx.core.ktx)
    // The work that sets the reading scan up again.
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.hilt.android)
    ksp(libs.hilt.android.compiler)

    testImplementation(testFixtures(project(":devices:omron:protocol")))
    testImplementation(testFixtures(project(":devices:core")))
    testImplementation(testFixtures(project(":core:devices-api")))
    testImplementation(testFixtures(project(":core:health-api")))
    testImplementation(libs.junit4)
    testImplementation(libs.mockk)
    testImplementation(libs.kotlinx.coroutines.test)
}
