import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Set by .github/workflows/build.yml. Signing happens there too, in a separate job: Gradle never sees the key.
val build = (System.getenv("BUILD_NUMBER") ?: "1").toInt()

android {
    namespace = "io.github.jackbauertv24droid.codedrop"
    compileSdk = 36
    defaultConfig {
        applicationId = "io.github.jackbauertv24droid.codedrop" // permanent: a change means reinstalling every phone
        minSdk = 26
        // From 37 on, Android delays ordinary login codes too, for apps that are not the default SMS app.
        targetSdk = 36
        versionCode = build
        versionName = "$build"
    }
    buildTypes {
        release {
            buildConfigField("String", "RELEASES", "\"https://github.com/jackbauertv24-droid/codedrop/releases\"")
        }
        // Only for tests/emulator: the same app, but it looks for updates at, and trusts, a pretend server there.
        create("e2e") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            buildConfigField("String", "RELEASES", "\"https://10.0.2.2:8443/releases\"")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { buildConfig = true }
    lint {
        // Play Store policy; this app is not distributed there.
        disable += setOf("BatteryLife", "OldTargetApi", "ExpiredTargetSdkVersion", "GradleDependency", "AndroidGradlePluginVersion", "NewerVersionAvailable")
        textReport = true
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
}
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

// The app itself uses no libraries besides Kotlin's own.
dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16.1")
}
