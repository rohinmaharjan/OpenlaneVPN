import java.util.Properties

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.kotlinAndroid)
    alias(libs.plugins.composeCompiler)
}

android {
    namespace = "com.quietroute.vpn"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.quietroute.vpn"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 2
        versionName = "2.0"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // Two builds of the same app. "plain" has no ads and only GPL-compatible libraries; it is the one
    // published today. "ads" adds Google AdMob and Google's consent form (both closed source). It must
    // not be distributed until ics-openvpn's author has granted a licence that allows it (see NOTICE.md).
    // The AdMob IDs come from ads.properties (appId, nativeUnit, interstitialUnit); without it, ads
    // builds use Google's test IDs and a release ads build refuses to build.
    val adIds = rootProject.file("ads.properties").takeIf { it.exists() }
        ?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }
    flavorDimensions += "ads"
    productFlavors {
        create("plain") {
            dimension = "ads"
            isDefault = true
        }
        create("ads") {
            dimension = "ads"
            manifestPlaceholders["admobAppId"] = adIds?.getProperty("appId") ?: "ca-app-pub-3940256099942544~3347511713"
            buildConfigField("String", "AD_NATIVE", "\"${adIds?.getProperty("nativeUnit") ?: "ca-app-pub-3940256099942544/2247696110"}\"")
            buildConfigField("String", "AD_INTERSTITIAL", "\"${adIds?.getProperty("interstitialUnit") ?: "ca-app-pub-3940256099942544/1033173712"}\"")
        }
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

// Google's test ad IDs must never reach a store build.
tasks.matching { it.name == "preAdsReleaseBuild" }.configureEach {
    val hasIds = rootProject.file("ads.properties").exists()
    doFirst { if (!hasIds) throw GradleException("Release ads build needs ads.properties with your AdMob appId, nativeUnit and interstitialUnit.") }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":openvpn"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)
    "adsImplementation"(libs.play.services.ads)
    "adsImplementation"(libs.ump)
    // play-services-ads brings Fragment 1.1, which breaks registerForActivityResult (the VPN and
    // notification permission prompts) and fails release lint. Raise it for the ads build.
    "adsImplementation"(libs.androidx.fragment)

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
