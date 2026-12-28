// Media3 playback: the MediaSessionService, the sentence DataSource, the read-ahead governor and the sleep timer.
plugins {
    alias(libs.plugins.android.library)
}

/** The invented books, speech and settings. The app's own tests use them, too. */
extensions.configure<com.android.build.api.dsl.LibraryExtension> { sourceSets.named("test") { kotlin.directories += "src/sharedTest/kotlin" } }

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:data"))
    api(libs.media3.exoplayer)
    implementation(libs.media3.datasource)
    api(libs.media3.session)
    implementation(libs.coroutines.android)
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}
