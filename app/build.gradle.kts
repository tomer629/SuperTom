import java.net.URI
import java.security.MessageDigest

plugins {
    alias(libs.plugins.android)
    alias(libs.plugins.compose)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.tomer629.supertom"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    defaultConfig {
        applicationId = namespace
        minSdk = 29
        targetSdk = 37
        versionCode = 4
        versionName = "0.3.1"
    }
    packaging.jniLibs.excludes += setOf("**/libsherpa-onnx-c-api.so", "**/libsherpa-onnx-cxx-api.so")
    buildTypes.named("release") { ndk.abiFilters.add("arm64-v8a") }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions.unitTests.isIncludeAndroidResources = true
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

ksp { arg("room.schemaLocation", file("schemas").absolutePath) }
// Upstream publishes the Android runtime as a GitHub release asset.
val sherpaVersion = libs.versions.sherpa.get()
val sherpaAar = layout.buildDirectory.file("runtime/sherpa-$sherpaVersion.aar")
val fetchSherpa = tasks.register("fetchSherpa") {
    outputs.file(sherpaAar)
    doLast {
        val target = sherpaAar.get().asFile
        val url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$sherpaVersion/sherpa-onnx-$sherpaVersion.aar"
        val bytes = URI(url).toURL().openStream().use { it.readBytes() }
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        check(digest == "e3905b1258b577d8d374db798618602ceaaff5805cbf9b356ab25267cd98144d")
        target.writeBytes(bytes)
    }
}
dependencies {
    implementation(files(sherpaAar).builtBy(fetchSherpa))
    implementation(libs.compress)
    implementation(project(":core"))
    implementation(platform(libs.compose.bom))
    implementation(libs.material)
    implementation(libs.activity)
    implementation(libs.work)
    implementation(libs.gson)
    implementation(libs.icons)
    implementation(libs.markdown)
    implementation(libs.room.runtime)
    ksp(libs.room.compiler)
    implementation(libs.coroutines)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.test)
    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.coroutines.test)
}

tasks.matching { it.name == "testDebugUnitTest" }.configureEach {
    dependsOn(":core:test")
}
