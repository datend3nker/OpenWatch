// AirPods and Beats through LibrePods, as one device family, `LIBREPODS`: LibrePods holds the
// earbuds' link and writes each heart rate they measure to Health Connect, and this module reads
// those records back while someone listens, as the earbuds' live heart rate. It opens no link of
// its own. Here are the pairing the app's add flow runs (a bonded pair of earbuds, by the service
// LibrePods reaches them on), the read-back stream and the check that LibrePods is installed (its
// manifest names LibrePods' package). In the app's package `devices/librepods`. It binds its own
// family (LibrePodsModule) and depends on the shared device core and on no other family.
plugins {
    id("openwatch.android.library")
    alias(libs.plugins.hilt.android)
    alias(libs.plugins.ksp)
}

android {
    namespace = "tech.mmarca.openwatch.devices.librepods"
    // SDK levels, the ci and nightly build types and test sizing: openwatch.android.library.

    defaultConfig {
        minSdk = 26
    }
}

dependencies {
    // Public signatures carry the device contracts and the Health Connect reads.
    api(project(":devices:core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.hilt.android)
    ksp(libs.hilt.android.compiler)

    testImplementation(testFixtures(project(":core:devices-api")))
    testImplementation(libs.junit4)
    testImplementation(libs.mockk)
    testImplementation(libs.kotlinx.coroutines.test)
}
