plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.compose) apply false
}

// Shared settings for every Android library module (namespace = app.lectrice.<path>). Kept here instead of a buildSrc
// plugin, which would need the kotlin-dsl plugin from the plugin portal.
subprojects {
    plugins.withId("com.android.library") {
        val catalog = rootProject.extensions.getByType<VersionCatalogsExtension>().named("libs")
        extensions.configure<com.android.build.api.dsl.LibraryExtension> {
            namespace = "app.lectrice." + path.removePrefix(":").replace(':', '.')
            compileSdk = catalog.findVersion("compileSdk").get().requiredVersion.toInt()
            buildToolsVersion = catalog.findVersion("buildTools").get().requiredVersion
            defaultConfig { minSdk = catalog.findVersion("minSdk").get().requiredVersion.toInt() }
            testOptions { unitTests.isReturnDefaultValues = true }
        }
    }
}

/**
 * Modules whose JVM tests run Android's own code (Robolectric): screens that are laid out and drawn, the player, and an Activity that is made
 * anew. Android itself comes from Gradle like every other file, so its signature is checked; Robolectric would load it unchecked.
 */
val testedOnAndroid = setOf(":app", ":core:data", ":core:designsystem", ":core:playback", ":core:work", ":feature:reader", ":feature:settings")
subprojects {
    if (path !in testedOnAndroid) return@subprojects
    val catalog = rootProject.extensions.getByType<VersionCatalogsExtension>().named("libs")
    fun testOnAndroid() {
        extensions.configure<com.android.build.api.dsl.CommonExtension> { testOptions.unitTests.isIncludeAndroidResources = true }
        val android = configurations.create("androidAll") { isCanBeConsumed = false; isTransitive = false }
        dependencies.add(android.name, catalog.findLibrary("android-all").get())
        dependencies.add("testImplementation", catalog.findLibrary("robolectric").get())
        tasks.withType<Test>().configureEach { jvmArgumentProviders += AndroidForTests(files(android)) }
    }
    plugins.withId("com.android.application") { testOnAndroid() }
    plugins.withId("com.android.library") {
        // Else the newest Android that the app is compiled against, which is not the one below. The app has its own number.
        extensions.configure<com.android.build.api.dsl.LibraryExtension> { testOptions.targetSdk = catalog.findVersion("targetSdk").get().requiredVersion.toInt() }
        testOnAndroid()
    }
}

class AndroidForTests(@get:Classpath val jar: FileCollection) : CommandLineArgumentProvider {
    override fun asArguments() = listOf("-Drobolectric.offline=true", "-Drobolectric.dependency.dir=${jar.singleFile.parent}", "-Drobolectric.graphicsMode=NATIVE", "-Drobolectric.enabledSdks=36")
}

/**
 * Cases that both apps run (the speed grid, which book is heard) live in the core's repo, `shared-cases/`: in the checkout that
 * `.cargo/config.toml` points at, else in ../lectrice. Without them the tests fail; they are never skipped.
 */
val coreCheckout: Provider<String> = providers.fileContents(layout.projectDirectory.file(".cargo/config.toml")).asText
    .map { Regex("""lectrice-domain\s*=\s*\{\s*path\s*=\s*"(.+?)/backend/""").find(it)?.groupValues?.get(1).orEmpty() }
    .filter(String::isNotEmpty)
val sharedCases: File = file(coreCheckout.getOrElse("../lectrice")).resolve("shared-cases")
val runSharedCases = setOf(":core:model", ":core:designsystem", ":core:playback", ":feature:reader")
subprojects {
    if (path !in runSharedCases) return@subprojects
    tasks.withType<Test>().configureEach {
        inputs.dir(sharedCases).withPropertyName("sharedCases").withPathSensitivity(PathSensitivity.RELATIVE)
        systemProperty("lectrice.sharedCases", sharedCases.path)
    }
}
