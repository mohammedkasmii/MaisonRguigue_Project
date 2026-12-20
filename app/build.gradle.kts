plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

// Backend address and publishable key for this build. Never committed: set them in
// ~/.gradle/gradle.properties, with -P, or as environment variables (see README).
// Empty values build an app that saves locally and reports that the server is not configured.
fun backendSetting(property: String, environmentVariable: String): String =
    providers.gradleProperty(property).orElse(providers.environmentVariable(environmentVariable)).getOrElse("")

android {
    // Package name is provisional: confirm branding (PROJECT_PLAN.md §1) before the first pilot install.
    namespace = "com.maisonrguig.app"
    // Compose 1.13 (BOM 2026.12.00) requires compiling against API 37.1 or later.
    compileSdk {
        version =
            release(37) {
                minorApiLevel = 1
            }
    }

    defaultConfig {
        applicationId = "com.maisonrguig.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"

        buildConfigField(
            "String",
            "SUPABASE_URL",
            "\"${backendSetting("maisonrguig.supabaseUrl", "MAISONRGUIG_SUPABASE_URL")}\"",
        )
        buildConfigField(
            "String",
            "SUPABASE_KEY",
            "\"${backendSetting("maisonrguig.supabaseKey", "MAISONRGUIG_SUPABASE_KEY")}\"",
        )
    }

    buildTypes {
        release {
            isMinifyEnabled = false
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

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            // Robolectric's getting-started guide lists these for JDK 17+.
            all {
                it.jvmArgs(
                    "--add-opens=java.base/java.lang=ALL-UNNAMED",
                    "--add-opens=java.base/java.util=ALL-UNNAMED",
                    "--add-opens=java.base/java.io=ALL-UNNAMED",
                    "--add-opens=java.base/java.net=ALL-UNNAMED",
                    "--add-opens=java.base/java.security=ALL-UNNAMED",
                    "--add-opens=java.base/java.text=ALL-UNNAMED",
                    "--add-opens=java.base/jdk.internal.access=ALL-UNNAMED",
                    "--add-opens=java.desktop/java.awt.font=ALL-UNNAMED",
                    "--add-opens=jdk.compiler/com.sun.tools.javac.api=ALL-UNNAMED",
                )
                // The two-tablet integration test reads the local stack's address and tablet accounts.
                listOf(
                    "MAISONRGUIG_IT_SUPABASE_URL",
                    "MAISONRGUIG_IT_SUPABASE_KEY",
                    "MAISONRGUIG_IT_TABLET_A",
                    "MAISONRGUIG_IT_TABLET_B",
                    "MAISONRGUIG_IT_TABLET_P",
                ).forEach { name -> System.getenv(name)?.let { value -> it.environment(name, value) } }
                // Print each test result so CI logs show what ran.
                it.testLogging {
                    events("passed", "skipped", "failed")
                }
            }
        }
    }
}

room {
    // Exported schemas are reviewed in Git so later migrations can be tested.
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.kotlinx.serialization.json)

    implementation(platform(libs.supabase.bom))
    implementation(libs.supabase.auth)
    implementation(libs.supabase.postgrest)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.androidx.work.runtime)

    debugImplementation(libs.androidx.compose.ui.tooling)
    // Provides the host activity for Compose UI tests (createComposeRule) in debug builds only.
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.work.testing)
}
