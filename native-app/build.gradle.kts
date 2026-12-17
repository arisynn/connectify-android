plugins {
    id("com.android.application")
    kotlin("android")
}

// Default to a QA-only install. Opt-in release uses the owner's original Android ID;
// the actual certificate must still match any APK already installed on the phone.
val productionId = providers.gradleProperty("connectifyProduction")
    .map { it.toBooleanStrict() }.orElse(false)
android {
    namespace = "id.connectify.android"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = if (productionId.get()) "com.connectify.android" else "com.connectify.android.preview"
        minSdk = 24
        targetSdk = 36
        versionCode = 2
        versionName = "1.1.0-native.1"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    androidResources { noCompress += listOf("wav", "ogg") }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies { implementation(project(":native-engine")) }
