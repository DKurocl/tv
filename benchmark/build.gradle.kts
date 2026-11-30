plugins {
    alias(libs.plugins.android.test)
    alias(libs.plugins.baseline)
}

android {
    namespace = "ua.olex.tv.benchmark"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig {
        minSdk = 37
        targetSdk = 37
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    targetProjectPath = ":apps:tv"
}

baselineProfile {
    useConnectedDevices = true
}

dependencies {
    implementation(libs.benchmark)
    implementation(libs.ui.automator)
    implementation(libs.test.runner)
}
