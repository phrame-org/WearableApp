plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "org.phrame.promop"
    compileSdk = 35
    defaultConfig {
        applicationId = "org.phrame.promopsync"   // same id as the iOS app
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
    }
    // A debug key kept in the repo, so every debug build (CI's included) is signed alike and installs
    // over the last one without uninstalling it. It is the standard public debug key's password and
    // protects nothing: release builds are signed with a key that is not in the repo.
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    // Release signing: the upload key lives outside the repo. Put these four lines in
    // ~/.gradle/gradle.properties (see docs/play-store-listing.md). Without them the release build
    // is simply left unsigned, so CI and contributors can still build it.
    val uploadStore = providers.gradleProperty("PHRAME_UPLOAD_STORE_FILE").orNull
    if (uploadStore != null) {
        signingConfigs {
            create("release") {
                storeFile = file(uploadStore)
                storePassword = providers.gradleProperty("PHRAME_UPLOAD_STORE_PASSWORD").get()
                keyAlias = providers.gradleProperty("PHRAME_UPLOAD_KEY_ALIAS").get()
                keyPassword = providers.gradleProperty("PHRAME_UPLOAD_KEY_PASSWORD").get()
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (uploadStore != null) signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    testOptions { unitTests.isReturnDefaultValues = true }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("androidx.health.connect:connect-client:1.1.0-alpha11")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.json:json:20240303")   // Android's org.json is stubbed on the JVM
}
