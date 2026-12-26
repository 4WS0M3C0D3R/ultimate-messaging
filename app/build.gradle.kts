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
        val releaseVersionCode = providers.gradleProperty("releaseVersionCode")
            .orElse("6")
            .get()
            .toIntOrNull() ?: 6
        val releaseVersionName = providers.gradleProperty("releaseVersionName")
            .orElse("1.4.5")
            .get()
        versionCode = releaseVersionCode
        versionName = releaseVersionName
        buildConfigField("String", "GITHUB_REPO", "\"4WS0M3C0D3R/ultimate-messaging\"")
        resValue("string", "app_name", "ULTIMATE MESSAGING")
        resValue("string", "app_name_with_version", "ULTIMATE MESSAGING v${versionName}")
    }

    signingConfigs {
        create("ciRelease") {
            val envStorePath = System.getenv("KEYSTORE_PATH")?.takeIf { it.isNotBlank() }
            val propStorePath = providers.gradleProperty("ultimateStoreFile").orNull?.takeIf { it.isNotBlank() }
            val resolvedPath = envStorePath ?: propStorePath

            val resolvedStorePassword = System.getenv("KEYSTORE_PASSWORD")?.takeIf { it.isNotBlank() }
                ?: providers.gradleProperty("ultimateStorePassword").orNull?.takeIf { it.isNotBlank() }
            val resolvedKeyAlias = System.getenv("KEY_ALIAS")?.takeIf { it.isNotBlank() }
                ?: providers.gradleProperty("ultimateKeyAlias").orNull?.takeIf { it.isNotBlank() }
            val resolvedKeyPassword = System.getenv("KEY_PASSWORD")?.takeIf { it.isNotBlank() }
                ?: providers.gradleProperty("ultimateKeyPassword").orNull?.takeIf { it.isNotBlank() }

            if (resolvedPath != null &&
                file(resolvedPath).exists() &&
                resolvedStorePassword != null &&
                resolvedKeyAlias != null &&
                resolvedKeyPassword != null
            ) {
                storeFile = file(resolvedPath)
                storePassword = resolvedStorePassword
                keyAlias = resolvedKeyAlias
                keyPassword = resolvedKeyPassword
            }
        }
    }

    buildTypes {
        val isCi = System.getenv("CI") == "true"
        val ciSigning = signingConfigs.getByName("ciRelease")
        val hasCompleteCiSigning = ciSigning.storeFile != null &&
            !ciSigning.storePassword.isNullOrBlank() &&
            !ciSigning.keyAlias.isNullOrBlank() &&
            !ciSigning.keyPassword.isNullOrBlank()

        getByName("debug") {
            isMinifyEnabled = false
            if (hasCompleteCiSigning) {
                signingConfig = ciSigning
            } else if (isCi) {
                throw GradleException("CI build missing valid ciRelease keystore configuration (KEYSTORE_PATH, KEYSTORE_PASSWORD, KEY_ALIAS, KEY_PASSWORD)")
            }
        }
        getByName("release") {
            isMinifyEnabled = false
            if (hasCompleteCiSigning) {
                signingConfig = ciSigning
            } else if (isCi) {
                throw GradleException("CI build missing valid ciRelease keystore configuration (KEYSTORE_PATH, KEYSTORE_PASSWORD, KEY_ALIAS, KEY_PASSWORD)")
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

    applicationVariants.all {
        outputs.all {
            val outputImpl = this as com.android.build.gradle.internal.api.BaseVariantOutputImpl
            outputImpl.outputFileName = "Ultimate_Messaging_v${versionName}.apk"
        }
    }
}

dependencies {
    implementation(project(":core-pdu"))
    implementation(project(":core-security"))
    implementation(project(":feature-messages"))
    implementation(project(":feature-lab"))
    implementation(project(":feature-privileged"))
    implementation(project(":feature-about"))
    implementation(project(":feature-call"))
    implementation(project(":feature-special-sms"))
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.biometric:biometric:1.2.0-alpha05")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.core:core-ktx:1.15.0")
}