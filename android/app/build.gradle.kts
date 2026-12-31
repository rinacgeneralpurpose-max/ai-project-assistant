import java.io.File
import java.net.URI
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

val sherpaOnnxVersion = "1.13.8"
val sherpaOnnxAarName = "sherpa-onnx-static-link-onnxruntime-$sherpaOnnxVersion.aar"
val sherpaOnnxAarUrl =
    "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$sherpaOnnxVersion/$sherpaOnnxAarName"
val sherpaOnnxAarSha256 = "b22c3fc1b6a45666d28892bb2f7694beeb77a8362d7ebd77c1a5431ec9435471"
val sherpaOnnxAarFile = layout.projectDirectory.file("libs/$sherpaOnnxAarName").asFile

val downloadSherpaOnnxAar by tasks.registering {
    outputs.file(sherpaOnnxAarFile)
    doLast {
        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buf)
                    if (read < 0) break
                    digest.update(buf, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
        if (sherpaOnnxAarFile.isFile && sha256(sherpaOnnxAarFile) == sherpaOnnxAarSha256) {
            return@doLast
        }
        sherpaOnnxAarFile.parentFile.mkdirs()
        val temp = File(sherpaOnnxAarFile.parentFile, "$sherpaOnnxAarName.part")
        logger.lifecycle("Downloading $sherpaOnnxAarName from GitHub Releases…")
        URI(sherpaOnnxAarUrl).toURL().openStream().use { input ->
            temp.outputStream().use { output -> input.copyTo(output) }
        }
        val actual = sha256(temp)
        if (actual != sherpaOnnxAarSha256) {
            temp.delete()
            error("SHA-256 mismatch for $sherpaOnnxAarName: expected $sherpaOnnxAarSha256, got $actual")
        }
        if (sherpaOnnxAarFile.exists()) sherpaOnnxAarFile.delete()
        if (!temp.renameTo(sherpaOnnxAarFile)) {
            temp.copyTo(sherpaOnnxAarFile, overwrite = true)
            temp.delete()
        }
    }
}

android {
    namespace = "com.rinac.projectassistant"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.rinac.projectassistant.rassistblue"
        minSdk = 26
        targetSdk = 35
        versionCode = 17
        versionName = "0.9.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    packaging { resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" } }
}

tasks.matching { it.name == "preBuild" }.configureEach {
    dependsOn(downloadSherpaOnnxAar)
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("com.google.mlkit:language-id:17.0.6")
    implementation("com.google.mlkit:translate:17.0.3")
    implementation(files(sherpaOnnxAarFile))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20261213")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
}
