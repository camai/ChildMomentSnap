plugins {
    alias(libs.plugins.cms.android.library)
    alias(libs.plugins.cms.hilt)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.jg.childmomentsnap.core.data"
    testOptions.unitTests.isIncludeAndroidResources = true
    // The regular unit suite never needs a server or test credentials.
    if (providers.gradleProperty("cmsLocalSupabaseTest").orNull == "true") {
        sourceSets.getByName("test").java.srcDir("src/localTest/kotlin")
        tasks.withType<Test>().configureEach {
            outputs.upToDateWhen { false }
            outputs.doNotCacheIf("Temporary accounts and a live loopback server") { true }
        }
    }
}

dependencies {
    implementation(libs.kotlinx.serialization.json)

    api(projects.core.common)
    api(projects.core.model)

    implementation(projects.core.domain)
    implementation(projects.core.database)
    implementation(projects.core.datastore)
    implementation(projects.core.network)
    implementation(libs.room.runtime)
    implementation(libs.okhttp)
    implementation(libs.androidx.exifinterface)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.retrofit)
}
