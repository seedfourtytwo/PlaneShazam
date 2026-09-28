import java.util.Properties

plugins {
    id("com.android.application")
    kotlin("plugin.compose")
}

// Release signing lives outside the repository. Without it a release build is
// still possible, just unsigned and uninstallable — which is better than failing
// the build for anyone who clones this.
val signing = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use(::load)
}

android {
    namespace = "systems.montara.flightpointer"
    compileSdk = 37

    defaultConfig {
        applicationId = "systems.montara.flightpointer"
        minSdk = 31
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
    }

    buildFeatures {
        compose = true
    }

    signingConfigs {
        if (signing.isNotEmpty()) {
            create("release") {
                storeFile = file(signing.getProperty("storeFile"))
                storePassword = signing.getProperty("storePassword")
                keyAlias = signing.getProperty("keyAlias")
                keyPassword = signing.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
        debug {
            // A dev build installs beside the real one rather than replacing it,
            // so testing never costs the working app on the phone.
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        allWarningsAsErrors.set(true)
    }
}

dependencies {
    implementation(project(":core"))

    // Used directly by the device layer (callbackFlow, conflate); arriving only
    // transitively through androidx would make it break on an unrelated upgrade.
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")

    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    // @Preview lives in main, not debug: the previews are how this UI gets reviewed
    // at all, since nobody can see it without a phone. The annotation artifact has to
    // follow it into release builds or assembleRelease stops compiling.
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.camera:camera-core:1.6.2")
    implementation("androidx.camera:camera-camera2:1.6.2")
    implementation("androidx.camera:camera-lifecycle:1.6.2")
    implementation("androidx.camera:camera-view:1.6.2")

    // The JUnit 4 flavour explicitly: plain kotlin-test carries no test-framework
    // annotations, and an Android unit test task runs JUnit 4 unless the build is
    // told otherwise. (core uses JUnit 5, which is why this is not just
    // kotlin("test").)
    testImplementation(kotlin("test-junit"))
}
