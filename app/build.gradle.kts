import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.cyclonedx.bom")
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
        versionCode = 3
        versionName = "1.2"
        manifestPlaceholders["label"] = "Ambience for Spotify"
        // True in the store edition. The compiler then leaves out what it doesn't use.
        buildConfigField("boolean", "STORE", "false")
    }
    // Google Play wants a key of its own, and it must never change. It is described in local.properties and kept outside git.
    local.getProperty("signing.file")?.trim()?.let { path ->
        signingConfigs.create("play") {
            storeFile = file(path)
            storePassword = local.getProperty("signing.password")
            keyAlias = local.getProperty("signing.alias")
            keyPassword = local.getProperty("signing.password")
        }
    }
    buildTypes {
        // Only in debug builds: a release may be shared, and must not carry your IDs.
        // With -Pstore it looks like the store edition, which can't show the made-up song by itself.
        debug {
            val store = providers.gradleProperty("store").isPresent
            if (store) buildConfigField("boolean", "STORE", "true")
            ownIds.forEach { (name, key) -> buildConfigField("String", name, "\"${if (store) "" else local.getProperty(key, "").trim()}\"") }
        }
        // Signed like the debug build, so that one can be installed on top of the other without losing the settings.
        release {
            signingConfig = signingConfigs.getByName("debug")
            ownIds.keys.forEach { buildConfigField("String", it, "\"\"") }
            // Less code to load and faster drawing, which matters most on cheap TV sticks.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
        // The store edition, see docs/google-play.md. Google Play only takes it once local.properties has the key.
        create("play") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            manifestPlaceholders["label"] = "Ambience TV"
            buildConfigField("boolean", "STORE", "true")
            signingConfigs.findByName("play")?.let { signingConfig = it }
        }
        // For your own TV: as fast as the release, but with your IDs. Don't share it.
        create("own") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            ownIds.forEach { (name, key) -> buildConfigField("String", name, "\"${local.getProperty(key, "").trim()}\"") }
        }
    }
    listOf("debug", "release", "own").forEach { sourceSets[it].manifest.srcFile("src/full/AndroidManifest.xml") }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// A name of its own, so that both editions can be installed. It can never change in Google Play.
androidComponents {
    val storeDebug = providers.gradleProperty("store").isPresent
    onVariants { if (it.buildType == "play" || storeDebug && it.buildType == "debug") it.applicationId = "io.github.huleboer.ambience" }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.tv:tv-material:1.1.0")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.webkit:webkit:1.18.0")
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

// The list of everything that ends up in the shared APK, for scripts/release.sh.
tasks.cyclonedxDirectBom {
    includeConfigs = listOf("releaseRuntimeClasspath")
    projectType = org.cyclonedx.model.Component.Type.APPLICATION
    componentGroup = "io.github.huleboer"
    componentName = "ambience-for-spotify"
    componentVersion = android.defaultConfig.versionName
    includeBomSerialNumber = false
    includeBuildSystem = false
    jsonOutput = layout.buildDirectory.file("reports/sbom.cdx.json")
    xmlOutput.unsetConvention()
}
