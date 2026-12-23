import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Your own IDs from local.properties, which git ignores, so that you don't have to type them on the phone.
val local = Properties().apply { rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }
val ownIds = mapOf(
    "SPOTIFY_CLIENT_ID" to "spotify.clientId", "SPOTIFY_REDIRECT" to "spotify.redirect",
    "GOOGLE_CLIENT_ID" to "google.clientId", "GOOGLE_CLIENT_SECRET" to "google.clientSecret",
)

android {
    namespace = "io.github.huleboer.hearth"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "io.github.huleboer.hearth"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }
    buildTypes {
        // Only in debug builds: a release may be shared, and must not carry your IDs.
        debug { ownIds.forEach { (name, key) -> buildConfigField("String", name, "\"${local.getProperty(key, "").trim()}\"") } }
        // Signed like the debug build, so that one can be installed on top of the other without losing the settings.
        release {
            signingConfig = signingConfigs.getByName("debug")
            ownIds.keys.forEach { buildConfigField("String", it, "\"\"") }
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.tv:tv-material:1.1.0")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("io.coil-kt.coil3:coil-compose:3.7.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.7.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("com.google.zxing:core:3.6.0")
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
    testImplementation("com.squareup.okhttp3:mockwebserver3:5.5.1")
}
