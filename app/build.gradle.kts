import java.util.Base64

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Release signing comes from CI secrets (or env vars locally). Without them the release
// build falls back to the debug key so `assembleRelease` still produces an installable APK.
val releaseKeystoreB64: String? = System.getenv("MARQUEE_KEYSTORE_B64")
val releaseKeystoreFile = layout.buildDirectory.file("release.jks").get().asFile

android {
    namespace = "com.ronimus.marquee"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.ronimus.marquee"
        minSdk = 26
        targetSdk = 35
        versionCode = (System.getenv("MARQUEE_VERSION_CODE") ?: "20").toInt()
        versionName = System.getenv("MARQUEE_VERSION_NAME") ?: "0.2.1"
        // App-level OpenSubtitles key (identifies Marquee, like Nova's built-in key), from a CI secret.
        val osKey = (System.getenv("OPENSUBTITLES_API_KEY") ?: "").replace("\"", "")
        buildConfigField("String", "OPENSUBTITLES_API_KEY", "\"$osKey\"")
        buildConfigField("String", "OMDB_API_KEY", "\"${(System.getenv("OMDB_API_KEY") ?: "").replace("\"", "")}\"")
        buildConfigField("String", "TRAKT_CLIENT_ID", "\"${(System.getenv("TRAKT_CLIENT_ID") ?: "").replace("\"", "")}\"")
        buildConfigField("String", "TRAKT_CLIENT_SECRET", "\"${(System.getenv("TRAKT_CLIENT_SECRET") ?: "").replace("\"", "")}\"")
    }

    signingConfigs {
        // Shared key committed to this private repo: every build (CI or local) is signed the same way,
        // so new versions install over old ones. A personal sideload app; CI secrets override it if set.
        create("shared") {
            storeFile = rootProject.file("signing/marquee-shared.jks")
            storePassword = "marquee-sideload"
            keyAlias = "marquee"
            keyPassword = "marquee-sideload"
        }
        if (!releaseKeystoreB64.isNullOrBlank()) {
            create("release") {
                releaseKeystoreFile.parentFile.mkdirs()
                releaseKeystoreFile.writeBytes(Base64.getMimeDecoder().decode(releaseKeystoreB64))
                storeFile = releaseKeystoreFile
                storePassword = System.getenv("MARQUEE_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("MARQUEE_KEY_ALIAS")
                keyPassword = System.getenv("MARQUEE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("shared")
        }
        release {
            // R8 off: smbj and BouncyCastle rely on reflection; the size win isn't worth the breakage.
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("shared")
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
        buildConfig = true
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/*.kotlin_module",
            )
        }
    }

    lint {
        // Lint runs locally in Android Studio; don't let lintVital block CI APKs.
        checkReleaseBuilds = false
        abortOnError = false
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-process:2.8.7")

    val media3 = "1.8.0"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    implementation("androidx.media3:media3-effect:$media3")
    implementation("androidx.media3:media3-transformer:$media3")

    implementation("com.hierynomus:smbj:0.14.0")
    implementation("org.bouncycastle:bcprov-jdk18on:1.79")
    // SRVSVC share enumeration for the folder picker (smbj itself can't list shares).
    implementation("com.rapid7.client:dcerpc:0.12.13")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("androidx.palette:palette-ktx:1.0.0")
    implementation("androidx.tvprovider:tvprovider:1.0.0")

    testImplementation("junit:junit:4.13.2")
}
