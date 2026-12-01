plugins {
    id("com.android.application")
}

// CI release builds use the persistent signing key stored in GitHub Actions secrets.
// Pull-request builds fall back to the ephemeral debug key and are not published.
val stableSigningStorePath = System.getenv("REPOST_CLEANER_KEYSTORE_PATH")
val stableSigningPassword = System.getenv("REPOST_CLEANER_KEYSTORE_PASSWORD")
val hasStableSigningKey = !stableSigningStorePath.isNullOrBlank() &&
        !stableSigningPassword.isNullOrBlank()

android {
    namespace = "com.example.repostcleaner"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.repostcleaner"
        minSdk = 26
        targetSdk = 35
        versionCode = 23
        versionName = "0.5.9"
    }

    signingConfigs {
        if (hasStableSigningKey) {
            create("stableRelease") {
                storeFile = file(stableSigningStorePath!!)
                storePassword = stableSigningPassword
                keyAlias = "repostcleaner"
                keyPassword = stableSigningPassword
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = if (hasStableSigningKey) {
                signingConfigs.getByName("stableRelease")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/DEPENDENCIES",
                "META-INF/*.kotlin_module"
            )
        }
    }
}