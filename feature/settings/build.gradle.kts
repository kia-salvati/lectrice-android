// A feature: screens and ViewModels. Sees only core:model interfaces and the design system.
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android { buildFeatures { compose = true } }

/** With the stand-ins for what the core does. */
extensions.configure<com.android.build.api.dsl.LibraryExtension> { sourceSets.named("test") { kotlin.directories += "../../core/model/src/sharedTest/kotlin" } }

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:designsystem"))
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.compose.ui.test.manifest)
}
