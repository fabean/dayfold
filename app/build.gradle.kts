plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.bluedroplabs.dayfold"
    compileSdk = 36
    buildToolsVersion = "35.0.0"
    // Encrypted dependency metadata is randomized on each build.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
    defaultConfig {
        applicationId = "com.bluedroplabs.dayfold"
        minSdk = 28
        targetSdk = 36
        versionCode = 3
        versionName = "0.3.0"
    }
    buildFeatures { compose = true }
    buildTypes {
        getByName("release") {
            // F-Droid can build from an archive with no .git directory.
            vcsInfo.include = false
        }
        create("local") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.tracing:tracing:1.2.0")
    implementation(platform("androidx.compose:compose-bom:2025.05.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core:1.7.8")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250107")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}

// Keep assembleRelease unsigned for F-Droid. The separate signing task reads
// the keystore password from stdin, never from a Gradle property or argument.
val androidSdk = androidComponents.sdkComponents.sdkDirectory
val signer = androidSdk.map { it.file("build-tools/${android.buildToolsVersion}/apksigner") }
val releaseStore = providers.environmentVariable("DAYFOLD_KEYSTORE")
val outputName = "Dayfold-${android.defaultConfig.versionName}.apk"
tasks.register<Exec>("signDayfoldRelease") {
    group = "distribution"
    description = "Sign the unsigned APK with an external Dayfold keystore"
    dependsOn("assembleRelease")
    val apkDir = layout.buildDirectory.dir("outputs/apk/release")
    standardInput = System.`in`
    doFirst {
        val store = releaseStore.orNull ?: error("Set DAYFOLD_KEYSTORE to the external PKCS12 file.")
        val dir = apkDir.get().asFile
        commandLine(
            signer.get().asFile, "sign", "--ks", store, "--ks-type", "PKCS12",
            "--ks-key-alias", "dayfold", "--ks-pass", "stdin", "--v4-signing-enabled", "false",
            // Keep AGP zip alignment intact so the published signature can be copied onto a rebuild.
            // Android 9+ supports v3. Skip the redundant JAR signature and its ZIP metadata.
            "--alignment-preserved", "true", "--v1-signing-enabled", "false",
            "--out", dir.resolve(outputName), dir.resolve("app-release-unsigned.apk")
        )
    }
}
