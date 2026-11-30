import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// The Google Services plugin FAILS the build when google-services.json is missing.
// Applying it conditionally lets the project compile and run (in "Firebase not configured"
// mode) before you add your own Firebase config. Once the file exists, re-sync Gradle.
if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
}

val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        keystorePropertiesFile.inputStream().use { load(it) }
    }
}
val localPropertiesFile = rootProject.file("local.properties")
val localProperties = Properties().apply {
    if (localPropertiesFile.exists()) {
        localPropertiesFile.inputStream().use { load(it) }
    }
}
val notificationBackendUrl = (
    (project.findProperty("NOTIFICATION_BACKEND_URL") as? String)
        ?: localProperties.getProperty("NOTIFICATION_BACKEND_URL")
        ?: System.getenv("NOTIFICATION_BACKEND_URL")
        ?: ""
    ).trim().trimEnd('/')
val escapedNotificationBackendUrl = notificationBackendUrl
    .replace("\\", "\\\\")
    .replace("\"", "\\\"")
val oneSignalAppId = (
    (project.findProperty("ONESIGNAL_APP_ID") as? String)
        ?: localProperties.getProperty("ONESIGNAL_APP_ID")
        ?: System.getenv("ONESIGNAL_APP_ID")
        ?: ""
    ).trim()
val escapedOneSignalAppId = oneSignalAppId
    .replace("\\", "\\\\")
    .replace("\"", "\\\"")

android {
    namespace = "com.connectpay.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.connectpay.app"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("long", "DEMO_STARTING_BALANCE_MINOR", "1000000L")
        buildConfigField("int", "MESSAGE_RETENTION_DAYS", "15")
        buildConfigField("String", "NOTIFICATION_BACKEND_URL", "\"$escapedNotificationBackendUrl\"")
        buildConfigField("String", "ONESIGNAL_APP_ID", "\"$escapedOneSignalAppId\"")
    }

    signingConfigs {
        if (keystorePropertiesFile.exists()) {
            create("release") {
                val path = keystoreProperties.getProperty("storeFile")
                if (!path.isNullOrBlank()) {
                    storeFile = file(path)
                }
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (keystorePropertiesFile.exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.coil.compose)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.mlkit.barcode.scanning)
    implementation(libs.zxing.core)
    implementation(libs.guava.android)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play.services)

    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.firebase.firestore)
    implementation(libs.firebase.messaging)
    implementation(libs.firebase.storage)
    implementation(libs.firebase.functions)
    implementation(libs.onesignal)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
