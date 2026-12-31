import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// ---------------------------------------------------------------------------
// Release signing (changed 2026-12-31): ONE shared keystore signs every
// release build, no matter who builds it (GitHub Actions, Antigravity, or a
// local machine). Android treats the signing key as the app's identity, so
// builds signed by different keys conflict on a watch and cannot update
// each other.
//
// Values come from `keystore.properties` in the repo root (gitignored, see
// keystore.properties.example) or from environment variables with the same
// names, which is how CI passes the repository secrets in.
// If no keystore is configured, release builds fall back to the debug key
// so community test builds keep working; those builds cannot update a
// properly signed install, and the reverse is also true.
// (This block sits below plugins {} because Gradle requires plugins first.)
// ---------------------------------------------------------------------------
val keystoreProperties = Properties().apply {
    val propsFile = rootProject.file("keystore.properties")
    if (propsFile.exists()) {
        propsFile.inputStream().use { load(it) }
    }
}

fun signingValue(name: String): String? =
    (keystoreProperties.getProperty(name) ?: System.getenv(name))
        ?.takeIf { it.isNotBlank() }

val releaseStorePath = signingValue("KEYSTORE_PATH")
val releaseStoreFile = releaseStorePath?.let { rootProject.file(it) }
val hasReleaseKeystore = releaseStoreFile?.isFile == true

// A keystore path that is SET but points at a missing file is a setup
// mistake (usually a typo), not a fallback case: fail loudly instead of
// silently shipping a debug-signed build that cannot update real installs.
// Only a completely unset KEYSTORE_PATH means "no keystore configured".
if (releaseStorePath != null && !hasReleaseKeystore) {
    throw GradleException(
        "KEYSTORE_PATH is set to $releaseStorePath (resolved to " +
            "$releaseStoreFile) but no keystore file exists there. Fix " +
            "the path, or unset KEYSTORE_PATH to build with the debug " +
            "key. See SIGNING.md."
    )
}

// A keystore file with missing passwords is a setup mistake, not a fallback
// case: fail loudly instead of silently shipping a debug-signed build.
if (hasReleaseKeystore) {
    val missing = listOf("KEYSTORE_PASSWORD", "KEY_ALIAS", "KEY_PASSWORD")
        .filter { signingValue(it) == null }
    require(missing.isEmpty()) {
        "Release keystore found at $releaseStoreFile but these signing " +
            "values are missing: ${missing.joinToString()}. See SIGNING.md."
    }
}

android {
    namespace = "com.riviango.wear"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.riviango.wear"
        minSdk = 30
        targetSdk = 35
        versionCode = 20001
        versionName = "2.0.1-gen2"
    }

    signingConfigs {
        if (hasReleaseKeystore) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = signingValue("KEYSTORE_PASSWORD")
                keyAlias = signingValue("KEY_ALIAS")
                keyPassword = signingValue("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // Shared release keystore when configured (see the note at the
            // top of this file); debug key as the fallback for community
            // test builds with no keystore.
            signingConfig = if (hasReleaseKeystore) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    kotlinOptions {
        jvmTarget = "21"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(project(":rivian-gen2"))
    implementation(project(":wear-improvements"))

    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.activity:activity-compose:1.9.3")

    implementation("androidx.wear.compose:compose-material:1.4.0")
    implementation("androidx.wear.compose:compose-foundation:1.4.0")
    implementation("androidx.wear.compose:compose-navigation:1.4.0")

    implementation("androidx.wear.tiles:tiles:1.4.1")
    implementation("androidx.wear.protolayout:protolayout:1.2.1")
    implementation("androidx.wear.protolayout:protolayout-material:1.2.1")
    implementation("androidx.concurrent:concurrent-futures-ktx:1.2.0")

    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-guava:1.9.0")

    testImplementation(kotlin("test"))
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.3")
}

tasks.withType<Test> {
    useJUnitPlatform()
}
