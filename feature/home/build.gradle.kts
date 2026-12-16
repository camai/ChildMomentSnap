plugins {
    alias(libs.plugins.cms.android.library.compose)
    alias(libs.plugins.cms.android.feature)
}

android {
    namespace = "com.jg.childmomentsnap.home"
    defaultConfig.minSdk = 27
    testOptions.unitTests.isIncludeAndroidResources = true
}

dependencies {
    implementation(projects.feature.moment)
    implementation(projects.feature.feed)
    implementation(projects.feature.my)
    implementation(projects.feature.diary)

    implementation(projects.core.model)
    implementation(projects.core.common)

    implementation(libs.coil.compose)

    testImplementation(libs.junit)
    testImplementation(libs.androidx.ui.test.junit4)
    debugImplementation(libs.androidx.ui.test.manifest)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}
