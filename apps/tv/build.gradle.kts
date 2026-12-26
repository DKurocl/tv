plugins {
    alias(libs.plugins.android)
    alias(libs.plugins.compose)
    alias(libs.plugins.baseline) apply false
}
android {
    namespace = "ua.olex.tv"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig {
        applicationId = "ua.olex.tv"
        minSdk = 37
        ndk { abiFilters += "arm64-v8a" }
        targetSdk = 37
        val code = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toLong() + 0
        require(code in 1..2100000000)
        versionCode = code.toInt()
        versionName = code.toString()
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
    packaging.resources.excludes += setOf("META-INF/DEPENDENCIES", "META-INF/INDEX.LIST")
    buildFeatures { compose = true }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    lint { warningsAsErrors = true }
}
dependencies {
    implementation(project(":family"))
    implementation(platform(libs.compose.bom))
    implementation(libs.material3)
    implementation(libs.activity.compose)
    implementation(libs.fragment)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.effect)
    implementation(libs.media3.ui)
    implementation(libs.media3.session)
    implementation(libs.media3.cast)
    implementation(libs.libass)
    implementation(libs.smbj)
    implementation(libs.okhttp)
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
    testImplementation(libs.robolectric)
    testImplementation(libs.espresso)
    testImplementation(libs.mockwebserver)
    testImplementation(libs.okhttp.tls)
    testImplementation(libs.junit)
}

val testToolchains = extensions.getByType<JavaToolchainService>()
tasks.withType<Test>().configureEach {
    // Robolectric's Android 17 SDK requires JDK 21. Gradle and AGP still run on JDK 17.
    javaLauncher.set(testToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) })
    jvmArgs("--add-exports=java.base/jdk.internal.access=ALL-UNNAMED", "--add-opens=java.base/java.io=ALL-UNNAMED")
    systemProperty("tv.gallery.dir", layout.buildDirectory.dir("reports/gallery").get().asFile.absolutePath)
}

if (providers.gradleProperty("deviceChecks").orNull == "true") {
    apply(plugin = "androidx.baselineprofile")
    dependencies.add("baselineProfile", project(":benchmark"))
}
