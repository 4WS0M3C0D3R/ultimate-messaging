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
            val envStorePath = System.getenv("KEYSTORE_PATH")
            val propStorePath = providers.gradleProperty("ultimateStoreFile").orNull
            val resolvedPath = envStorePath?.takeIf { it.isNotBlank() } ?: propStorePath

            if (!resolvedPath.isNullOrBlank() && file(resolvedPath).exists()) {
                storeFile = file(resolvedPath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                    ?: providers.gradleProperty("ultimateStorePassword").orNull
                keyAlias = System.getenv("KEY_ALIAS")
                    ?: providers.gradleProperty("ultimateKeyAlias").orNull
                keyPassword = System.getenv("KEY_PASSWORD")
                    ?: providers.gradleProperty("ultimateKeyPassword").orNull
            }
        }
    }

    buildTypes {
        val isCi = System.getenv("CI") == "true"
        val ciSigning = signingConfigs.getByName("ciRelease")

        getByName("debug") {
            isMinifyEnabled = false
            if (ciSigning.storeFile != null) {
                signingConfig = ciSigning
            } else if (isCi) {
                throw GradleException("CI build missing valid ciRelease keystore configuration")
            }
        }
        getByName("release") {
            isMinifyEnabled = false
            if (ciSigning.storeFile != null) {
                signingConfig = ciSigning
            } else if (isCi) {
                throw GradleException("CI build missing valid ciRelease keystore configuration")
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