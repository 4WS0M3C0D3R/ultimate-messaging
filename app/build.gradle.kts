plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.ultimate.messaging"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.ultimate.messaging"
        minSdk = 29
        targetSdk = 35
        versionCode = 5
        versionName = "1.4.0"
        buildConfigField("String", "GITHUB_REPO", "\"4WS0M3C0D3R/ultimate-messaging\"")
    }

    signingConfigs {
        create("ciRelease") {
            val storePath = System.getenv("KEYSTORE_PATH")
            if (!storePath.isNullOrBlank() && file(storePath).exists()) {
                storeFile = file(storePath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    signingConfigs {
        getByName("debug") {
            val storePath = providers.gradleProperty("ultimateStoreFile").orNull
            if (storePath != null) {
                storeFile = file(storePath)
                storePassword = providers.gradleProperty("ultimateStorePassword").orNull
                keyAlias = providers.gradleProperty("ultimateKeyAlias").orNull
                keyPassword = providers.gradleProperty("ultimateKeyPassword").orNull
            }
        }
    }
    buildTypes {
        getByName("debug") {
            // Keeps same applicationId and signature when building locally or in CI
            isMinifyEnabled = false
        }
        getByName("release") {
            isMinifyEnabled = false
            val ciSigning = signingConfigs.getByName("ciRelease")
            if (ciSigning.storeFile != null) {
                signingConfig = ciSigning
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(project(":core-pdu"))
    implementation(project(":core-security"))
    implementation(project(":feature-messages"))
    implementation(project(":feature-lab"))
    implementation(project(":feature-privileged"))
    implementation(project(":feature-about"))

    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.core:core-ktx:1.15.0")
}
