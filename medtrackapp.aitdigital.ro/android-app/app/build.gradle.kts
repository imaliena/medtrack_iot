import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

// Parolele (MQTT) nu stau în cod: se citesc din local.properties (pe calculatorul tău)
// sau din variabile de mediu (secretele GitHub Actions la build).
val localProps = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
fun secret(name: String): String =
    (localProps.getProperty(name) ?: System.getenv(name) ?: "").replace("\\", "\\\\").replace("\"", "\\\"")

// Cheia de semnare pentru varianta release (din secretele GitHub sau din local.properties).
// Valoarea brută, neschimbată (parola poate conține orice caracter).
fun raw(name: String): String? = (localProps.getProperty(name) ?: System.getenv(name))?.takeIf { it.isNotBlank() }
val keystorePath = raw("KEYSTORE_FILE")

android {
    namespace = "ro.aitdigital.medtrack"
    compileSdk = 35

    defaultConfig {
        applicationId = "ro.aitdigital.medtrack"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "2.0.0"
        buildConfigField("String", "MQTT_USER", "\"${secret("MQTT_USER")}\"")
        buildConfigField("String", "MQTT_PASS", "\"${secret("MQTT_PASS")}\"")
    }

    signingConfigs {
        if (keystorePath != null && file(keystorePath).exists()) create("release") {
            storeFile = file(keystorePath)
            storePassword = raw("KEYSTORE_PASSWORD")
            keyAlias = raw("KEY_ALIAS")
            keyPassword = raw("KEY_PASSWORD") ?: raw("KEYSTORE_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // fără cheie (ex. pe un calculator fără ea) iese un APK nesemnat, care nu se instalează
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
}

dependencies {
    // Compose UI
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.8.5")

    // Server API (Laravel + MySQL)
    implementation("com.squareup.retrofit2:retrofit:2.11.0")
    implementation("com.squareup.retrofit2:converter-gson:2.11.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // Bază de date locală (offline: coada de acțiuni + cache medicamente)
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // IoT: MQTT către cutia ESP32
    implementation("org.eclipse.paho:org.eclipse.paho.client.mqttv3:1.2.5")
    // Notificări pentru aparținător: verificare periodică în fundal + serviciu
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("androidx.core:core-ktx:1.13.1")
    // Asociere cutie prin cod QR (scanner cu camera)
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
}
