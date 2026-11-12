import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
    alias(libs.plugins.spotless)
}

// Secrets come from local.properties (not in git). Empty values still build:
// the app then shows "no API key" instead of calling Claude or Telegram.
val localProperties = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
fun secret(name: String): String = (localProperties.getProperty(name) ?: "").trim()

// Debug only: point the Claude SDK at a local mock server (tools/mock_claude_server.py) to test
// the SDK on a device without a real key. Example:
//   ./gradlew installDebug -PclaudeBaseUrl=http://10.0.2.2:8787 -PclaudeApiKey=dummy
val debugClaudeBaseUrl = (providers.gradleProperty("claudeBaseUrl").orNull ?: "").trim()
val debugClaudeKeyOverride = (providers.gradleProperty("claudeApiKey").orNull ?: "").trim()

android {
    namespace = "com.dong.homeworkbuddy"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.dong.homeworkbuddy"
        // Jackson (inside anthropic-java) needs API 26 or newer.
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // The key ships inside the APK on purpose (family tablet, no backend).
        // Keep a small balance and a spend limit on the Claude account. See DECISIONS in the plan.
        buildConfigField("String", "CLAUDE_API_KEY", "\"${secret("claude.apiKey")}\"")
        buildConfigField("String", "TELEGRAM_BOT_TOKEN", "\"${secret("telegram.botToken")}\"")
        buildConfigField("String", "TELEGRAM_CHAT_ID", "\"${secret("telegram.chatId")}\"")
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            buildConfigField("String", "CLAUDE_BASE_URL", "\"$debugClaudeBaseUrl\"")
            if (debugClaudeKeyOverride.isNotEmpty()) {
                buildConfigField("String", "CLAUDE_API_KEY", "\"$debugClaudeKeyOverride\"")
            }
        }
        release {
            // Release always talks to the real Claude API.
            buildConfigField("String", "CLAUDE_BASE_URL", "\"\"")
            // R8 is off, like in Lexio and Remna. This also keeps anthropic-java away from R8 problems.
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
            // Jackson and other JVM libraries ship these files more than once.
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
    }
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

    implementation(libs.anthropic.java)
    implementation(libs.okhttp.core)

    testImplementation("junit:junit:4.13.2")
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.turbine)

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
