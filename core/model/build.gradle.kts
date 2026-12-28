// The domain layer: pure Kotlin types, interfaces and helpers. No Android imports (an Android library only to share the
// build setup); its tests run on the JVM.
plugins {
    alias(libs.plugins.android.library)
}

/** The stand-ins for what the core does. The tests of other modules use them, too. */
extensions.configure<com.android.build.api.dsl.LibraryExtension> { sourceSets.named("test") { kotlin.directories += "src/sharedTest/kotlin" } }

dependencies {
    api(libs.coroutines.core)
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}
