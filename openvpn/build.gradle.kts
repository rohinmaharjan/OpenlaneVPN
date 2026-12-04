// The OpenVPN 2 engine from ics-openvpn (third_party/ics-openvpn), built as a library.
// ics-openvpn is GPL v2: an app that ships this module must be distributed under the GPL too.
plugins {
    alias(libs.plugins.androidLibrary)
    alias(libs.plugins.kotlinAndroid)
}

val ics = rootProject.file("third_party/ics-openvpn/main")

/**
 * Copies the engine's Java sources and adds two calls to [TunnelHold], so the kill switch can keep the
 * tunnel's interface open when OpenVPN dies. The submodule stays untouched, and a subclass can't do this:
 * Android requires the class that sets up a VPN to be the service in the manifest, and the engine starts
 * OpenVPNService by name.
 */
abstract class PatchEngine : DefaultTask() {
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val source: DirectoryProperty
    @get:OutputDirectory abstract val output: DirectoryProperty
    @get:javax.inject.Inject abstract val files: FileSystemOperations

    @TaskAction fun patch() {
        files.sync { from(source); into(output) }
        val service = output.get().file("de/blinkt/openvpn/core/OpenVPNService.java").asFile
        var code = service.readText()
        fun insertAfter(line: String, added: String) {
            check(code.split(line).size == 2) { "ics-openvpn changed: expected exactly one \"$line\" in OpenVPNService.java" }
            code = code.replace(line, "$line $added")
        }
        insertAfter(
            "ParcelFileDescriptor pfd = openTun(tunConfig);",
            "com.quietroute.openvpn.TunnelHold.opened(pfd, mProfile != null && mProfile.mPersistTun);",
        )
        insertAfter("private void endVpnService() {", "com.quietroute.openvpn.TunnelHold.ended();")
        service.writeText(code)
    }
}

val patchEngine = tasks.register<PatchEngine>("patchEngine") {
    source.set(ics.resolve("src/main/java"))
}

androidComponents.onVariants { variant ->
    variant.sources.java?.addGeneratedSourceDirectory(patchEngine, PatchEngine::output)
}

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
            // src/main/java comes from patchEngine below.
            java.srcDirs("src/main/java", ics.resolve("src/skeleton/java"))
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
