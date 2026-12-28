import com.android.build.api.artifact.SingleArtifact
import java.util.Properties

// The composition root: MainActivity, the navigator and AppContainer (hand-written dependency injection).
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

/**
 * Release signing from the gitignored keystore.properties (storeFile, storePassword, keyAlias, keyPassword);
 * `-Plectrice.keystoreProperties=<file>` names another file.
 */
val keystoreProperties = rootProject.file(providers.gradleProperty("lectrice.keystoreProperties").getOrElse("keystore.properties"))
val signing = Properties().apply {
    keystoreProperties.takeIf { it.isFile }?.inputStream()?.use(::load)
}
val hasReleaseKey = signing.getProperty("storeFile") != null

/** Phone tests only: `-Plectrice.debugSignedRelease=true` signs a release build with the debug key. Never upload one. */
val debugSignedRelease = providers.gradleProperty("lectrice.debugSignedRelease").map(String::toBoolean).getOrElse(false)

/**
 * `-Plectrice.unsignedRelease=true` leaves the release APK without any signature, also where the key is. No phone installs such a
 * file. GitHub builds it that way, and scripts/sign-release.sh signs it (docs/android-release.md).
 */
val unsignedRelease = providers.gradleProperty("lectrice.unsignedRelease").map(String::toBoolean).getOrElse(false)

/**
 * A release build without the release key fails here. It must never fall back to the debug key by itself: such an APK
 * looks like a release, and whoever installs it can't update to the real one without losing their library.
 */
val checkReleaseSigning = tasks.register("checkReleaseSigning") {
    val allowed = hasReleaseKey || debugSignedRelease || unsignedRelease
    val debugSigned = !hasReleaseKey && debugSignedRelease && !unsignedRelease
    val expected = keystoreProperties.path
    doLast {
        if (!allowed) {
            throw GradleException(
                "Release signing is not set up: $expected is missing or has no storeFile. " +
                    "For a phone test only, add -Plectrice.debugSignedRelease=true (signs with the debug key; never upload that APK).",
            )
        }
        if (debugSigned) logger.warn("WARNING: this release build is signed with the DEBUG key (-Plectrice.debugSignedRelease). Do not upload it.")
    }
}
tasks.configureEach { if (name == "preReleaseBuild") dependsOn(checkReleaseSigning) }

/** A release APK with debug-only code in it (the download override for tests, the debug start options), or whose data Android may take along, fails the build. */
androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        val apkFolder = variant.artifacts.get(SingleArtifact.APK)
        val checkReleaseApk = tasks.register<Exec>("checkReleaseApk") {
            inputs.dir(apkFolder)
            executable = rootProject.file("scripts/check-release-apk.sh").path
            argumentProviders.add(CommandLineArgumentProvider { apkFolder.get().asFileTree.matching { include("*.apk") }.map { it.path } })
        }
        val checkTransferRules = tasks.register<Exec>("checkTransferRules") {
            inputs.dir(apkFolder)
            executable = rootProject.file("scripts/check-transfer-rules.sh").path
            environment("ANDROID_HOME", sdkComponents.sdkDirectory.get().asFile.path)
            argumentProviders.add(CommandLineArgumentProvider { apkFolder.get().asFileTree.matching { include("*.apk") }.map { it.path } })
        }
        tasks.configureEach { if (name == "assembleRelease") dependsOn(checkReleaseApk, checkTransferRules) }
    }
}

android {
    namespace = "app.lectrice"
    compileSdk = libs.versions.compileSdk.get().toInt()
    buildToolsVersion = libs.versions.buildTools.get()
    ndkVersion = libs.versions.ndk.get()

    defaultConfig {
        applicationId = "app.lectrice"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = providers.gradleProperty("lectrice.versionCode").get().toInt()
        versionName = providers.gradleProperty("lectrice.versionName").get()
        ndk { abiFilters += "arm64-v8a" }
    }

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = rootProject.file(signing.getProperty("storeFile"))
                storePassword = signing.getProperty("storePassword")
                keyAlias = signing.getProperty("keyAlias")
                keyPassword = signing.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug { applicationIdSuffix = ".debug" }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Without the release key the build fails (checkReleaseSigning) unless the debug key or no signature was asked for by name.
            signingConfig = when {
                unsignedRelease -> null
                else -> signingConfigs.findByName("release") ?: signingConfigs.getByName("debug").takeIf { debugSignedRelease }
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions { unitTests.isReturnDefaultValues = true }

    /** The stand-ins for the core, for the tests that let the real player run in the app. */
    sourceSets.named("test") { kotlin.directories += listOf("../core/model/src/sharedTest/kotlin", "../core/playback/src/sharedTest/kotlin") }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:data"))
    implementation(project(":core:playback"))
    implementation(project(":core:work"))
    implementation(project(":core:link"))
    implementation(project(":core:designsystem"))
    implementation(project(":feature:library"))
    implementation(project(":feature:reader"))
    implementation(project(":feature:settings"))
    implementation(libs.activity.compose)
    implementation(libs.core.ktx)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.process)
    implementation(libs.coroutines.android)
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
}
