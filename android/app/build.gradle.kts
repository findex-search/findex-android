plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "dev.findex.agent"
    compileSdk = 36
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "dev.findex.agent"
        minSdk = 30
        targetSdk = 36
        versionCode = 30
        versionName = "0.11.0"
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            // Signed with the debug key until a release key exists (sideloading only).
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; aidl = true; buildConfig = true }
    // The scan helper (libfindex_scan.so) must exist as a real file to be executed.
    packaging { jniLibs { useLegacyPackaging = true } }
    // libfindex_android.so per ABI and the generated Kotlin bindings, from scripts/build-android.sh.
    sourceSets["main"].jniLibs.srcDir("build/rust/jniLibs")
    sourceSets["main"].java.srcDir("build/rust/kotlin")
    lint { warningsAsErrors = true; abortOnError = true; disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion") }
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.09.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.4")
    implementation("androidx.work:work-runtime-ktx:2.10.4")
    // UniFFI's Kotlin bindings call the library through JNA.
    implementation("net.java.dev.jna:jna:5.18.0@aar")
    // Optional shell-user access (Android/data, Android/obb) through the Shizuku app.
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    // Wake-up pushes from a self-hosted UnifiedPush distributor (ntfy), no Google services.
    implementation("org.unifiedpush.android:connector:3.3.6")
    testImplementation("junit:junit:4.13.2")
    // The real org.json for unit tests (android.jar only has stubs).
    testImplementation("org.json:json:20240303")
}
