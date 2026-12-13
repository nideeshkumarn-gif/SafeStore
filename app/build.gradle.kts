import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// One permanent signing key, so every new version installs over the old one and keeps the vault.
// Locally: keystore.properties + safestore.jks in the project folder (never committed).
// On GitHub: the SIGNING_KEYSTORE_B64 and SIGNING_PASSWORD repository secrets.
val signingProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val signingStorePath: String? = System.getenv("SIGNING_KEYSTORE_PATH")
    ?: signingProps.getProperty("storeFile")?.let { rootProject.file(it).path }
val signingPassword: String? = System.getenv("SIGNING_PASSWORD")?.takeIf { it.isNotEmpty() }
    ?: signingProps.getProperty("password")
val hasSharedKey = signingStorePath != null && signingPassword != null && file(signingStorePath).exists()

// Grows by one every minute, so a newer build always counts as an update.
val autoVersionCode = (System.currentTimeMillis() / 60_000L - 29_453_760L).toInt()

android {
    namespace = "com.safestore.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.safestore.app"
        minSdk = 26
        targetSdk = 35
        versionCode = autoVersionCode
        versionName = "1.4"
    }

    signingConfigs {
        if (hasSharedKey) {
            create("shared") {
                storeFile = file(signingStorePath!!)
                storePassword = signingPassword
                keyAlias = "safestore"
                keyPassword = signingPassword
            }
        }
    }

    buildTypes {
        debug {
            if (hasSharedKey) signingConfig = signingConfigs.getByName("shared")
        }
        release {
            if (hasSharedKey) signingConfig = signingConfigs.getByName("shared")
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.fragment:fragment-ktx:1.8.5")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.work:work-runtime-ktx:2.10.0")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
