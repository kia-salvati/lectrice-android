// The domain layer: pure Kotlin types, interfaces and helpers. No Android imports (an Android library only to share the
// build setup); its tests run on the JVM.
plugins {
    alias(libs.plugins.android.library)
}

dependencies {
    api(libs.coroutines.core)
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}

/**
 * Cases that both apps run (the speed grid) live in the core's repo, `shared-cases/`: in the checkout that
 * `.cargo/config.toml` points at, else in ../lectrice. Without them the tests fail; they are never skipped.
 */
val coreCheckout: Provider<String> = providers.fileContents(rootProject.layout.projectDirectory.file(".cargo/config.toml")).asText
    .map { Regex("""lectrice-domain\s*=\s*\{\s*path\s*=\s*"(.+?)/backend/""").find(it)?.groupValues?.get(1).orEmpty() }
    .filter(String::isNotEmpty)
val sharedCases: File = rootProject.file(coreCheckout.getOrElse("../lectrice")).resolve("shared-cases")

tasks.withType<Test>().configureEach {
    inputs.dir(sharedCases).withPropertyName("sharedCases").withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("lectrice.sharedCases", sharedCases.path)
}
