import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
    alias(libs.plugins.spotless)
    alias(libs.plugins.roborazzi)
}

// The server URL and the device token come from local.properties (not in git):
//   server.url=https://<worker>.workers.dev
//   server.deviceToken=<token from `npm run device:create`>
// Empty values still build: the app then gets MissingConfig instead of calling the server.
// The app never calls Claude or Telegram itself; the Worker does.
val localProperties = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
fun secret(name: String): String = (localProperties.getProperty(name) ?: "").trim()

// A Kotlin string literal for buildConfigField, with \ and " escaped.
fun quoted(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

// Debug only: point the app at a local Worker (wrangler dev) with its own token. Example:
//   ./gradlew installDebug -PserverUrl=http://10.0.2.2:8787 -PdeviceToken=dev-token
val debugServerUrl = (providers.gradleProperty("serverUrl").orNull ?: "").trim()
val debugDeviceToken = (providers.gradleProperty("deviceToken").orNull ?: "").trim()

android {
    namespace = "com.dong.homeworkbuddy"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.dong.homeworkbuddy"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // The device token ships inside the APK. It only opens /api/device/* of our Worker, and it can
        // be revoked on the server (table devices). The Claude key stays on the server.
        buildConfigField("String", "SERVER_URL", quoted(secret("server.url")))
        buildConfigField("String", "DEVICE_TOKEN", quoted(secret("server.deviceToken")))
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            if (debugServerUrl.isNotEmpty()) {
                buildConfigField("String", "SERVER_URL", quoted(debugServerUrl))
            }
            if (debugDeviceToken.isNotEmpty()) {
                buildConfigField("String", "DEVICE_TOKEN", quoted(debugDeviceToken))
            }
        }
        release {
            // Release always uses the values from local.properties (no -P override).
            // R8 is off, like in Lexio and Remna.
            isMinifyEnabled = false
            // No upload key yet: release builds use the debug key, only for testing on the family tablet.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    packaging {
        resources {
            // Some JVM libraries ship these files more than once.
            excludes += setOf(
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/DEPENDENCIES",
                "META-INF/versions/9/module-info.class",
            )
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        // Robolectric reads layouts, drawables, the theme and strings inside the JVM tests.
        unitTests.isIncludeAndroidResources = true
    }
}

// Holiday goldens live in src/test/screenshots and those tests verify them.
// Play screenshots are recorded under build/outputs/roborazzi and do not fail on a pixel diff.
roborazzi {
    outputDir.set(file("src/test/screenshots"))
}

tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    systemProperty("roborazzi.test.record", "true")
}

room3 {
    // One JSON file per database version. Keep them in git: migration tests read them.
    schemaDirectory("$projectDir/schemas")
}

spotless {
    kotlin {
        target("src/**/*.kt")
        ktlint()
    }
    kotlinGradle {
        target("*.gradle.kts")
        ktlint()
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.sqlite.framework)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.compose)

    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.datastore.preferences)

    implementation(libs.okhttp.core)

    testImplementation("junit:junit:4.13.2")
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.turbine)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.androidx.test.espresso.core)
    testImplementation(libs.androidx.compose.ui.test.manifest)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)

    testImplementation(libs.androidx.work.testing)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.room.testing)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.espresso.core)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
