plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val releaseKeystorePath = providers.environmentVariable("ANDROID_KEYSTORE_PATH").orNull
val releaseKeystorePassword = providers.environmentVariable("ANDROID_KEYSTORE_PASSWORD").orNull
val releaseSigningAvailable = !releaseKeystorePath.isNullOrBlank() && !releaseKeystorePassword.isNullOrBlank()

val verifyReleaseSigning by tasks.registering {
    group = "verification"
    description = "Checks that the persistent release keystore is configured."
    doLast {
        check(releaseSigningAvailable) {
            "Release signing is not configured. Set ANDROID_KEYSTORE_PATH and ANDROID_KEYSTORE_PASSWORD."
        }
        check(file(releaseKeystorePath!!).isFile) {
            "Release keystore not found at ANDROID_KEYSTORE_PATH."
        }
    }
}

tasks.configureEach {
    if (name == "assembleRelease" || name == "bundleRelease") {
        dependsOn(verifyReleaseSigning, "testDebugUnitTest")
    }
}

android {
    namespace = "it.keysng.dx"
    compileSdk = 35

    defaultConfig {
        applicationId = "it.keysng.dx"
        minSdk = 26
        targetSdk = 35
        versionCode = 7
        versionName = "0.3.1"
    }

    if (releaseSigningAvailable) {
        signingConfigs.create("release") {
            storeFile = file(releaseKeystorePath!!)
            storePassword = releaseKeystorePassword
            keyAlias = "keys-ngdx"
            keyPassword = releaseKeystorePassword
            storeType = "PKCS12"
        }
    }

    buildTypes {
        getByName("release") {
            if (releaseSigningAvailable) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources {
            // Bouncy Castle ships the same OSGi manifest in bcprov and bcpg.
            excludes += setOf(
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
                "/META-INF/{AL2.0,LGPL2.1}",
            )
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.02.00")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")

    implementation("com.github.open-keychain.open-keychain:openpgp-api:v5.7.1")
    // Used only to parse public keys returned by the provider (fingerprints and key IDs).
    implementation("org.bouncycastle:bcpg-jdk18on:1.80")
    // bcpg needs bcutil at runtime (e.g. PGPUtil -> CryptlibObjectIdentifiers) but does not pull it in.
    implementation("org.bouncycastle:bcutil-jdk18on:1.80")
    implementation("org.bouncycastle:bcprov-jdk18on:1.80")

    testImplementation("junit:junit:4.13.2")
    // Real org.json implementation for JVM unit tests (android.jar only has stubs).
    testImplementation("org.json:json:20240303")
}

tasks.withType<Test>().configureEach {
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        showStackTraces = true
    }
}
