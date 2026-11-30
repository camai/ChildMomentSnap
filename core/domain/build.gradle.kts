plugins {
    alias(libs.plugins.cms.android.library)
    alias(libs.plugins.cms.hilt)
}

android {
    namespace = "com.jg.childmomentsnap.core.domain"
}

dependencies {
    implementation(projects.core.model)
    implementation(projects.core.common)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
