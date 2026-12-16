import java.net.URI
import java.util.Properties

plugins {
    alias(libs.plugins.cms.android.application)
    alias(libs.plugins.cms.android.application.compose)
    alias(libs.plugins.cms.hilt)
    alias(libs.plugins.kotlin.serialization)
}

// Previously used credential files must not become packaged Android resources,
// even on a machine where the local, ignored file has been restored.
val checkPrivateResources = tasks.register("checkPrivateResources") {
    val credentials = fileTree("src") { include("**/res/raw*/google_credentials.json") }
    doLast {
        check(credentials.isEmpty) {
            "Remove google_credentials.json from Android resources before building."
        }
    }
}

tasks.named("preBuild") { dependsOn(checkPrivateResources) }

// A build can target a temporary development server without editing local.properties.
fun configuredValue(name: String): String =
    (providers.environmentVariable(name).orNull ?: getLocalProperty(name)).trim().removeSurrounding("\"")

fun validatedEndpoint(value: String): String {
    val endpoint = value.trimEnd('/')
    require(endpoint.isEmpty() || endpoint.matches(Regex("https?://[a-zA-Z0-9.-]+(:[0-9]+)?"))) {
        "A Supabase endpoint must be an origin without user information, path or query."
    }
    if (endpoint.isNotEmpty()) {
        val uri = URI(endpoint)
        require(!uri.host.isNullOrBlank() && (uri.port == -1 || uri.port in 1..65535) &&
            (uri.scheme == "https" || uri.host in setOf("127.0.0.1", "10.0.2.2", "localhost"))) {
            "Use HTTPS for Supabase except on a loopback development server."
        }
    }
    return endpoint
}

fun validatedPublicKey(value: String): String {
    require(value.isEmpty() || value.matches(Regex("sb_publishable_[a-zA-Z0-9_-]+"))) {
        "Only a Supabase publishable key can be embedded in the app."
    }
    return value
}

val publicSite = configuredValue("CMS_PUBLIC_SITE_URL").trimEnd('/')
if (publicSite.isNotEmpty()) {
    val site = runCatching { URI(publicSite) }.getOrNull()
    require(site?.scheme == "https" && !site.host.isNullOrBlank() && site.userInfo == null &&
        site.rawQuery == null && site.rawFragment == null && site.port == -1 &&
        site.rawPath.matches(Regex("(/[a-zA-Z0-9_-]+)*"))) {
        "CMS_PUBLIC_SITE_URL must be an HTTPS site with an optional directory path."
    }
}

fun checkPublicOrigin(origin: String, name: String) {
    val uri = runCatching { URI(origin) }.getOrNull()
    val host = uri?.host.orEmpty()
    require(uri?.scheme == "https" && uri.port == -1 &&
        host.matches(Regex("[a-zA-Z0-9.-]+[.][a-zA-Z]{2,63}")) &&
        host.substringAfterLast('.').lowercase() !in setOf("local", "internal", "localhost")) {
        "$name must be a public HTTPS address for a release build."
    }
}

val signUpload = providers.gradleProperty("cmsSignUpload").orNull == "true"
val releaseEndpoint = validatedEndpoint(providers.environmentVariable("CMS_RELEASE_SUPABASE_URL").orNull.orEmpty())
val releaseKey = validatedPublicKey(providers.environmentVariable("CMS_RELEASE_SUPABASE_PUBLISHABLE_KEY").orNull.orEmpty())
require(releaseEndpoint.isEmpty() == releaseKey.isEmpty()) {
    "Use both CMS_RELEASE_SUPABASE_URL and CMS_RELEASE_SUPABASE_PUBLISHABLE_KEY."
}
if (releaseEndpoint.isNotEmpty() || signUpload) {
    checkPublicOrigin(releaseEndpoint, "CMS_RELEASE_SUPABASE_URL")
}
if (signUpload) {
    checkPublicOrigin(publicSite, "CMS_PUBLIC_SITE_URL")
    require(!providers.environmentVariable("CMS_PUBLIC_SITE_URL").orNull.isNullOrBlank()) {
        "Provide the reviewed CMS_PUBLIC_SITE_URL explicitly for an upload."
    }
}

android {
    buildFeatures {
        buildConfig = true
    }

    compileSdk = 36
    testOptions.unitTests.isIncludeAndroidResources = true

    defaultConfig {
        applicationId = "com.jg.childmomentsnap"
        minSdk = 27
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "PUBLIC_SITE_URL", "\"$publicSite\"")
    }

    val uploadSigning = if (signUpload) {
        fun signingValue(name: String) = providers.environmentVariable(name).orNull
            ?.takeIf { it.isNotBlank() } ?: error("Missing required environment variable $name")
        signingConfigs.create("upload") {
            storeFile = rootProject.file(signingValue("CMS_UPLOAD_STORE_FILE")).also {
                require(it.isFile) { "CMS_UPLOAD_STORE_FILE must point to the upload keystore" }
            }
            storePassword = signingValue("CMS_UPLOAD_STORE_PASSWORD")
            keyAlias = signingValue("CMS_UPLOAD_KEY_ALIAS")
            keyPassword = signingValue("CMS_UPLOAD_KEY_PASSWORD")
        }
    } else null

    buildTypes {
        debug {
            val url = providers.environmentVariable("CMS_DEBUG_SUPABASE_URL").orNull
            val key = providers.environmentVariable("CMS_DEBUG_SUPABASE_PUBLISHABLE_KEY").orNull
            val debugOverride = url != null || key != null
            val endpoint = validatedEndpoint(if (debugOverride) url.orEmpty()
                else getLocalProperty("SUPABASE_URL").trim().removeSurrounding("\""))
            val publicKey = validatedPublicKey(if (debugOverride) key.orEmpty()
                else getLocalProperty("SUPABASE_PUBLISHABLE_KEY").trim().removeSurrounding("\""))
            require(endpoint.isEmpty() == publicKey.isEmpty() && (!debugOverride || endpoint.isNotEmpty())) {
                "Configure both the debug endpoint and its publishable key."
            }
            buildConfigField("String", "SUPABASE_URL", "\"$endpoint\"")
            buildConfigField("String", "SUPABASE_PUBLISHABLE_KEY", "\"$publicKey\"")
        }
        release {
            // Never inherit the local development project, even if it uses HTTPS.
            buildConfigField("String", "SUPABASE_URL", "\"$releaseEndpoint\"")
            buildConfigField("String", "SUPABASE_PUBLISHABLE_KEY", "\"$releaseKey\"")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = uploadSigning
        }
    }
    packaging {
        resources {
            excludes.add("/META-INF/{AL2.0,LGPL2.1}")
            excludes.add("META-INF/versions/9/OSGI-INF/MANIFEST.MF")
            excludes.add("**/OSGI-INF/MANIFEST.MF")
            excludes.add("META-INF/DEPENDENCIES")
            excludes.add("META-INF/INDEX.LIST")
            excludes.add("META-INF/LICENSE")
            excludes.add("META-INF/LICENSE.txt")
            excludes.add("META-INF/license.txt")
            excludes.add("META-INF/NOTICE")
            excludes.add("META-INF/NOTICE.txt")
            excludes.add("META-INF/notice.txt")
            excludes.add("META-INF/ASL2.0")
            pickFirsts.add("META-INF/versions/9/OSGI-INF/MANIFEST.MF")
            pickFirsts.add("META-INF/flogger_logger_backend_configuration.properties")
        }
    }
    
    namespace = "com.jg.childmomentsnap.apps"
}

dependencies {

    implementation(projects.core.data)
    implementation(projects.core.database)
    implementation(projects.core.datastore)
    implementation(projects.core.model)
    implementation(projects.core.network)
    implementation(projects.core.ui)
    implementation(projects.core.commonAndroid)
    implementation(projects.core.common)

    implementation(projects.feature.home)
    implementation(projects.feature.feed)
    implementation(projects.feature.diary)
    implementation(projects.feature.moment)
    implementation(projects.feature.onboarding)

    implementation(projects.feature.splash)

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material3.adaptive)
    implementation(libs.androidx.compose.material3.adaptive.layout)
    implementation(libs.androidx.compose.material3.adaptive.navigation)
    implementation(libs.androidx.compose.material3.windowSizeClass)
    implementation(libs.androidx.compose.runtime.tracing)
    implementation(libs.androidx.core.ktx)
    implementation(libs.hilt.navigation.compose)
    implementation(libs.androidx.lifecycle.runtimeCompose)
    implementation(libs.androidx.lifecycle.viewModelCompose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.coil.compose)
    implementation(libs.kotlinx.serialization.json)

    ksp(libs.hilt.compiler)

    kspTest(libs.hilt.compiler)

    testImplementation(libs.junit)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.junit)
    testImplementation(libs.androidx.ui.test.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.room.runtime)
    testImplementation(libs.okhttp)
    androidTestImplementation(libs.room.runtime)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.ui.test.junit4)
    androidTestImplementation(libs.hilt.android.testing)
    androidTestImplementation(libs.kotlin.test)
    debugImplementation(libs.androidx.ui.tooling)
    debugImplementation(libs.androidx.ui.test.manifest)

    //testImplementation(libs.androidx.navigation.testing)
}

fun getLocalProperty(key: String): String {
    val properties = Properties()
    val localPropertiesFile = rootProject.file("local.properties")
    if (localPropertiesFile.exists()) {
        localPropertiesFile.inputStream().use { properties.load(it) }
    }
    return properties.getProperty(key) ?: ""
}
