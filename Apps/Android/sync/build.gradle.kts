import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

fun googleDriveWebClientId(): String {
    val properties = Properties()
    val local = rootProject.file("google-drive.local.properties")
    if (local.isFile) local.inputStream().use { properties.load(it) }
    val value = (System.getenv("GOOGLE_DRIVE_WEB_CLIENT_ID") ?: properties.getProperty("webClientId").orEmpty()).trim()
    val cleaned = if (value.isEmpty() || value.startsWith("YOUR_")) "" else value
    return cleaned.replace("\\", "\\\\").replace("\"", "\\\"")
}

val resolvedVersionCode: Int =
    (findProperty("versionCode") ?: property("openinstacine.versionCode")).toString().toInt()
val resolvedVersionName: String = property("openinstacine.versionName").toString()

android {
    namespace = "com.opencapture.openinstacine.sync"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.opencapture.openinstacine.sync"
        minSdk = 29
        targetSdk = 36
        versionCode = resolvedVersionCode
        versionName = resolvedVersionName
        buildConfigField("String", "GOOGLE_DRIVE_WEB_CLIENT_ID", "\"${googleDriveWebClientId()}\"")
        ndk { abiFilters += "arm64-v8a" }
    }
    buildTypes {
        debug { applicationIdSuffix = ".debug"; versionNameSuffix = "-debug" }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
}

dependencies {
    implementation("com.opencapture.opencine:insta360-luna:0.1.0-SNAPSHOT")
    implementation("com.opencapture.opencine:appkit:0.1.0-SNAPSHOT")
    implementation("com.opencapture.opencine:media:0.1.0-SNAPSHOT")
    implementation("com.opencapture.opencine:platform:0.1.0-SNAPSHOT")
    implementation(platform(libs.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.compose.material3)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.play.services.auth)
    implementation(libs.androidx.browser)
    testImplementation(libs.kotlin.test.junit)
}

afterEvaluate {
    tasks.matching { it.name.startsWith("check") && it.name.endsWith("AarMetadata") }
        .configureEach { enabled = false }
}
