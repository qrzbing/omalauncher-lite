import java.io.File
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val releaseKey = rootProject.file("keystore.properties").takeIf { it.exists() }
    ?.let { f -> Properties().apply { f.inputStream().use(::load) } }

android {
    namespace = "dev.omalauncher"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    ndkVersion = "30.0.16248370"

    defaultConfig {
        applicationId = "dev.omalauncher.standalone"
        minSdk = 29
        targetSdk = 37
        // Encodes <major><minor:2><patch:2><lite:2>, e.g. 1.19.0-l0 -> 1190000, 1.20.0-l0 -> 1200000.
        versionCode = 1190000
        versionName = "1.19.0-l0"
    }

    buildFeatures { buildConfig = true }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
    flavorDimensions += "store"
    productFlavors {
        create("foss") {
            dimension = "store"
            isDefault = true
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    testOptions { unitTests.isReturnDefaultValues = true }

    signingConfigs {
        create("release") {
            releaseKey?.let {
                val path = it.getProperty("storeFile")
                storeFile = File(path).let { f -> if (f.isAbsolute) f else rootProject.file(f) }
                storePassword = it.getProperty("storePassword")
                keyAlias = it.getProperty("keyAlias")
                keyPassword = it.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            isPseudoLocalesEnabled = true
            ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        }
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-reproducible.pro")
            ndk { abiFilters += "arm64-v8a" }
            signingConfig = signingConfigs.getByName(if (releaseKey != null) "release" else "debug")
        }
    }
}

tasks.withType<Test>().configureEach {
    inputs.dir("src/main/assets/widgets")
    inputs.dir("src/main/cpp")
    inputs.dir("src/main/assets")
    inputs.dir(rootProject.file("owl/src"))
    inputs.dir(rootProject.file("scripts"))
    inputs.files(rootProject.file("build.gradle.kts"), rootProject.file("settings.gradle.kts"), rootProject.file("owl/build.gradle.kts"))
    inputs.files(rootProject.fileTree("store") { include("**/*.py") })
}

composeCompiler {
    stabilityConfigurationFiles.add(rootProject.layout.projectDirectory.file("app/compose-stability.conf"))
}

dependencies {
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigationevent)
    implementation(libs.compose.runtime)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui)
    implementation(libs.commons.compress)
    implementation(libs.androidsvg)
    implementation(libs.zxing.core)
    implementation(project(":owl"))
    testImplementation(libs.junit)
    testImplementation(libs.org.json)
}
