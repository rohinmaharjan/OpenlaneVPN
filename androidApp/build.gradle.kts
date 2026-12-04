import java.util.Properties

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.kotlinAndroid)
    alias(libs.plugins.composeCompiler)
}

android {
    namespace = "com.openlane.vpn"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.openlane.vpn"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 2
        versionName = "2.0"
    }
    buildFeatures {
        compose = true
    }
    // The Play upload key. keystore.properties (next to settings.gradle.kts, never committed) names the key:
    // storeFile and keyAlias, plus either keychainService (the password is read from the macOS Keychain)
    // or storePassword/keyPassword. Without it, release builds come out unsigned.
    val keystoreFile = rootProject.file("keystore.properties")
    val release = if (keystoreFile.exists()) {
        val keys = Properties().apply { keystoreFile.inputStream().use { load(it) } }
        val keychainPassword = keys.getProperty("keychainService")?.let { service ->
            providers.exec { commandLine("security", "find-generic-password", "-s", service, "-w") }
                .standardOutput.asText.get().trim()
        }
        signingConfigs.create("release") {
            storeFile = file(keys.getProperty("storeFile").replaceFirst("~", System.getProperty("user.home")))
            storePassword = keychainPassword ?: keys.getProperty("storePassword")
            keyAlias = keys.getProperty("keyAlias")
            keyPassword = keychainPassword ?: keys.getProperty("keyPassword")
        }
    } else {
        logger.warn("keystore.properties not found: release builds will be unsigned and can't be uploaded to Play.")
        null
    }
    packaging {
        // OpenVPN runs as a separate program (libovpnexec.so), so native libraries must be unpacked on install.
        jniLibs {
            useLegacyPackaging = true
            // Built by ics-openvpn but never loaded here: the OpenVPN 3 core and an OpenSSL benchmark.
            excludes += listOf("**/libovpn3.so", "**/libosslspeedtest.so")
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    buildTypes {
        getByName("release") {
            // R8 shrinks the Compose and icon libraries down to what the app uses.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = release
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":openvpn"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.play.review.ktx)
    implementation(libs.androidx.fragment)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.compose.material3.navigation.suite)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(platform(libs.compose.bom))
    testImplementation("androidx.compose.runtime:runtime")
}
