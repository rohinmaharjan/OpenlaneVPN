// The OpenVPN 2 engine from ics-openvpn (third_party/ics-openvpn), built as a library.
// ics-openvpn is GPL v2: an app that ships this module must be distributed under the GPL too.
plugins {
    alias(libs.plugins.androidLibrary)
    alias(libs.plugins.kotlinAndroid)
}

val ics = rootProject.file("third_party/ics-openvpn/main")

android {
    namespace = "de.blinkt.openvpn"
    compileSdk = 37
    ndkVersion = "30.0.14904198"

    defaultConfig {
        minSdk = libs.versions.android.minSdk.get().toInt()
        buildConfigField("boolean", "openvpn3", "false")
        buildConfigField("String", "FLAVOR", "\"skeleton\"")
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
        consumerProguardFiles("consumer-rules.pro")
    }
    buildFeatures {
        aidl = true
        buildConfig = true
    }
    externalNativeBuild {
        cmake { path = ics.resolve("src/main/cpp/CMakeLists.txt") }
    }
    sourceSets {
        getByName("main") {
            manifest.srcFile("src/main/AndroidManifest.xml")
            java.srcDirs(ics.resolve("src/main/java"), ics.resolve("src/skeleton/java"))
            aidl.srcDirs(ics.resolve("src/main/aidl"))
            res.srcDirs(ics.resolve("src/main/res"), ics.resolve("src/skeleton/res"))
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint { abortOnError = false }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation("androidx.annotation:annotation:1.9.1")
    implementation(libs.androidx.core.ktx)
}
