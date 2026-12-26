import java.util.Properties
import org.gradle.api.tasks.testing.logging.TestExceptionFormat

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

// The private signing key stays outside the repository. This setting points to a properties file with
// storeFile, storePassword, keyAlias and keyPassword (see README). Without it the release APK is
// left unsigned: it is never signed with a test key.
val signingSettings =
    providers.gradleProperty("maisonrguig.signing").orElse(providers.environmentVariable("MAISONRGUIG_SIGNING")).orNull
        ?.let { path -> Properties().apply { file(path).inputStream().use(::load) } }

android {
    namespace = "com.maisonrguig.app"
    // Compose 1.13 (BOM 2026.12.00) requires compiling against API 37.1 or later.
    compileSdk {
        version =
            release(37) {
                minorApiLevel = 1
            }
    }

    defaultConfig {
        // Never change this: Android would install a second, empty app instead of an update.
        applicationId = "com.maisonrguig.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
    }

    signingConfigs {
        if (signingSettings != null) {
            create("release") {
                storeFile = file(signingSettings.getProperty("storeFile"))
                storePassword = signingSettings.getProperty("storePassword")
                keyAlias = signingSettings.getProperty("keyAlias")
                keyPassword = signingSettings.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // Installs beside the client's app, so a test build can never replace it or its data.
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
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
                // Real drawing, so tests can render the screens to pictures.
                it.systemProperty("robolectric.graphicsMode", "NATIVE")
                // Print each test result so CI logs show what ran.
                it.testLogging {
                    events("passed", "skipped", "failed")
                    exceptionFormat = TestExceptionFormat.FULL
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
}
