plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.example.task_app"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.example.task_app"
        minSdk = 29
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            optimization {
                enable = false
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
}

abstract class BundleLiveSync : Exec() {
    @get:OutputDirectory
    abstract val assetDirectory: DirectoryProperty
}

val liveSyncProject = layout.projectDirectory.dir("livesync")
val onWindows = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)

val installLiveSync = tasks.register<Exec>("installLiveSync") {
    workingDir(liveSyncProject)
    commandLine(
        (if (onWindows) listOf("cmd.exe", "/d", "/c", "npm.cmd") else listOf("npm")) +
            listOf("ci", "--no-audit", "--no-fund"),
    )
    inputs.files(liveSyncProject.file("package.json"), liveSyncProject.file("package-lock.json"))
    outputs.dir(liveSyncProject.dir("node_modules"))
}

val bundleLiveSync = tasks.register<BundleLiveSync>("bundleLiveSync") {
    dependsOn(installLiveSync)
    workingDir(liveSyncProject)
    inputs.files(fileTree(liveSyncProject) { include("*.mjs", "package-lock.json", "licenses/*.txt") })
    assetDirectory.set(layout.buildDirectory.dir("generated/livesync/assets"))
    commandLine(
        "node", "bundle.mjs", assetDirectory.file("livesync/runtime.js").get().asFile.absolutePath,
    )
}

androidComponents.onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(bundleLiveSync, BundleLiveSync::assetDirectory)
}

dependencies {
    implementation(libs.androidx.room.runtime)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.work.runtime)
    implementation(libs.okhttp.client)
    implementation(libs.jsoup)
    coreLibraryDesugaring(libs.desugar.nio)
    implementation(libs.diff.utils)
    implementation(libs.commonmark)
    implementation(libs.commonmark.autolink)
    implementation(libs.commonmark.tables)
    implementation(libs.commonmark.strikethrough)
    implementation(libs.commonmark.tasklist)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.location.button.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    testImplementation(libs.junit)
    testImplementation(libs.json)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}