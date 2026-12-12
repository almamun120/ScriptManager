plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

android {
    namespace = "app.scriptmanager"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.scriptmanager"
        minSdk = 24
        // targetSdk 28 is intentional: apps targeting 29+ cannot execve() files
        // from their private data directory (SELinux W^X). See README.
        targetSdk = 28
        versionCode = 1
        versionName = "0.1.0"

        // Default binary manifest URL. Override with -PmanifestUrl=https://... (CI sets it).
        // The user can always replace it in Settings.
        val manifestUrl = (project.findProperty("manifestUrl") as String?) ?: ""
        buildConfigField("String", "DEFAULT_MANIFEST_URL", "\"$manifestUrl\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Release signing is added in Phase 8 (GitHub Actions).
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
        jniLibs {
            // Needed later so bundled executables (busybox) are extracted to nativeLibraryDir.
            useLegacyPackaging = true
        }
    }

    lint {
        // targetSdk 28 is a deliberate decision, so Play-policy lint checks do not apply.
        disable += setOf("ExpiredTargetSdkVersion", "OldTargetApi")
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.documentfile)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.kotlinx.coroutines.android)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    testImplementation(libs.junit)
    testImplementation(libs.org.json)
    testImplementation(libs.kotlinx.coroutines.test)
}
