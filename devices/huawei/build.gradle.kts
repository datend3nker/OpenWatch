// The Huawei bands and watches, as one device family, `HUAWEI`. Their bytes are
// :devices:huawei:protocol's; here are the link (Bluetooth Classic's serial channel, or the
// band's GATT service over the shared GattLink), the pairing the add-a-watch flow runs, the
// key it keeps, and the sync. In the app's package `devices/huawei`. It binds its own family
// (HuaweiModule) and depends on the shared device core and on no other family.
plugins {
    id("openwatch.android.library")
    alias(libs.plugins.hilt.android)
    alias(libs.plugins.ksp)
}

android {
    namespace = "tech.mmarca.openwatch.devices.huawei"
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
    // Public signatures carry the device contracts and the protocol's values.
    api(project(":devices:core"))
    api(project(":devices:huawei:protocol"))
    // SecretSeal, which seals the pairing's key at rest.
    implementation(project(":wearlink"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.hilt.android)
    ksp(libs.hilt.android.compiler)

    testImplementation(testFixtures(project(":devices:huawei:protocol")))
    testImplementation(testFixtures(project(":devices:core")))
    testImplementation(testFixtures(project(":core:devices-api")))
    testImplementation(testFixtures(project(":core:health-api")))
    testImplementation(libs.junit4)
    // Real org.json: the weather store keeps its report as JSON (the android.jar copy is a throwing stub).
    testImplementation(libs.org.json)
    testImplementation(libs.mockk)
    testImplementation(libs.kotlinx.coroutines.test)
}
