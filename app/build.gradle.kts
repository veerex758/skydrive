import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.Base64
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.kapt")
}

val releaseStorePath = providers.environmentVariable("SPACEDRIVE_KEYSTORE_FILE").orNull
val releaseStorePassword = providers.environmentVariable("SPACEDRIVE_KEYSTORE_PASSWORD").orNull
val releaseKeyAlias = providers.environmentVariable("SPACEDRIVE_KEY_ALIAS").orNull
val releaseKeyPassword = providers.environmentVariable("SPACEDRIVE_KEY_PASSWORD").orNull
val hasReleaseSigning = listOf(
    releaseStorePath, releaseStorePassword, releaseKeyAlias, releaseKeyPassword
).all { !it.isNullOrBlank() }

fun buildConfigString(value: String): String {
    val escaped = value.replace("\\", "\\\\").replace("\"", "\\\"")
    return "\"" + escaped + "\""
}

fun validatedPlanEndpoint(rawValue: String, environment: String): String {
    if (rawValue.isBlank()) return ""
    val endpoint = rawValue.trim()
    val uri = runCatching { URI(endpoint) }.getOrNull()
    require(
        uri != null &&
            uri.scheme.equals("https", ignoreCase = true) &&
            !uri.host.isNullOrBlank() &&
            uri.rawUserInfo == null &&
            uri.rawQuery == null &&
            uri.rawFragment == null &&
            uri.path == "/api/v1/plan"
    ) {
        "SPACEDRIVE_CLOUD_AI_URL for " + environment + " must be an HTTPS /api/v1/plan endpoint without credentials, query parameters or fragments."
    }
    return uri.toASCIIString()
}

fun validateSupabaseConfiguration(url: String, anonKey: String, environment: String) {
    require(url.isBlank() == anonKey.isBlank()) {
        "Configure both Supabase URL and public anon/publishable key for " + environment + ", or leave both empty."
    }
    if (url.isBlank()) return

    val uri = runCatching { URI(url.trim()) }.getOrNull()
    require(
        uri != null &&
            uri.scheme.equals("https", ignoreCase = true) &&
            !uri.host.isNullOrBlank() &&
            uri.rawUserInfo == null &&
            uri.rawQuery == null &&
            uri.rawFragment == null &&
            (uri.path.isNullOrEmpty() || uri.path == "/")
    ) {
        "The Supabase project URL for " + environment + " must be HTTPS without credentials, paths, query parameters or fragments."
    }

    require(!anonKey.startsWith("sb_secret_", ignoreCase = true)) {
        "A Supabase secret key must never be embedded in an Android build."
    }
    val parts = anonKey.split(".")
    if (parts.size == 3) {
        val payload = runCatching {
            String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8)
        }.getOrNull().orEmpty()
        val role = Regex("\"role\"\\s*:\\s*\"([^\"]+)\"")
            .find(payload)
            ?.groupValues
            ?.getOrNull(1)
        require(role != "service_role") {
            "A Supabase service-role key must never be embedded in an Android build."
        }
    }
}

val previewCloudAiUrl = validatedPlanEndpoint(
    providers.gradleProperty("SPACEDRIVE_CLOUD_AI_URL_PREVIEW").orNull
        ?: providers.environmentVariable("SPACEDRIVE_CLOUD_AI_URL_PREVIEW").orNull
        ?: providers.gradleProperty("SPACEDRIVE_CLOUD_AI_URL").orNull
        ?: providers.environmentVariable("SPACEDRIVE_CLOUD_AI_URL").orNull.orEmpty(),
    "PREVIEW"
)
val productionCloudAiUrl = validatedPlanEndpoint(
    providers.gradleProperty("SPACEDRIVE_CLOUD_AI_URL_PRODUCTION").orNull
        ?: providers.environmentVariable("SPACEDRIVE_CLOUD_AI_URL_PRODUCTION").orNull.orEmpty(),
    "PRODUCTION"
)

val previewSupabaseUrl =
    providers.gradleProperty("SPACEDRIVE_SUPABASE_URL_PREVIEW").orNull
        ?: providers.environmentVariable("SPACEDRIVE_SUPABASE_URL_PREVIEW").orNull
        ?: providers.gradleProperty("SPACEDRIVE_SUPABASE_URL").orNull
        ?: providers.environmentVariable("SPACEDRIVE_SUPABASE_URL").orNull.orEmpty()
val previewSupabaseAnonKey =
    providers.gradleProperty("SPACEDRIVE_SUPABASE_ANON_KEY_PREVIEW").orNull
        ?: providers.environmentVariable("SPACEDRIVE_SUPABASE_ANON_KEY_PREVIEW").orNull
        ?: providers.gradleProperty("SPACEDRIVE_SUPABASE_ANON_KEY").orNull
        ?: providers.environmentVariable("SPACEDRIVE_SUPABASE_ANON_KEY").orNull.orEmpty()
val productionSupabaseUrl =
    providers.gradleProperty("SPACEDRIVE_SUPABASE_URL_PRODUCTION").orNull
        ?: providers.environmentVariable("SPACEDRIVE_SUPABASE_URL_PRODUCTION").orNull.orEmpty()
val productionSupabaseAnonKey =
    providers.gradleProperty("SPACEDRIVE_SUPABASE_ANON_KEY_PRODUCTION").orNull
        ?: providers.environmentVariable("SPACEDRIVE_SUPABASE_ANON_KEY_PRODUCTION").orNull.orEmpty()

validateSupabaseConfiguration(previewSupabaseUrl, previewSupabaseAnonKey, "Preview")
validateSupabaseConfiguration(productionSupabaseUrl, productionSupabaseAnonKey, "Production")

android {
    namespace = "com.skydive.agent"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.skydive.agent"
        minSdk = 26
        targetSdk = 36
        versionCode = 6
        versionName = "0.4.2"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    if (hasReleaseSigning) {
        signingConfigs {
            create("release") {
                storeFile = file(checkNotNull(releaseStorePath))
                storePassword = checkNotNull(releaseStorePassword)
                keyAlias = checkNotNull(releaseKeyAlias)
                keyPassword = checkNotNull(releaseKeyPassword)
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            buildConfigField("String", "SPACEDRIVE_CLOUD_AI_URL", buildConfigString(previewCloudAiUrl))
            buildConfigField("String", "SPACEDRIVE_SUPABASE_URL", buildConfigString(previewSupabaseUrl))
            buildConfigField("String", "SPACEDRIVE_SUPABASE_ANON_KEY", buildConfigString(previewSupabaseAnonKey))
        }
        release {
            // Release builds never inherit Preview. Cloud features remain off until
            // an explicitly verified Production endpoint and project are configured.
            buildConfigField("String", "SPACEDRIVE_CLOUD_AI_URL", buildConfigString(productionCloudAiUrl))
            buildConfigField("String", "SPACEDRIVE_SUPABASE_URL", buildConfigString(productionSupabaseUrl))
            buildConfigField("String", "SPACEDRIVE_SUPABASE_ANON_KEY", buildConfigString(productionSupabaseAnonKey))
            isMinifyEnabled = true
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.10.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.10.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    val cameraXVersion = "1.7.0"
    implementation("androidx.camera:camera-camera2:$cameraXVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraXVersion")
    implementation("androidx.camera:camera-view:$cameraXVersion")
    implementation("androidx.camera:camera-video:$cameraXVersion")

    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    kapt("androidx.room:room-compiler:2.8.5")
    // Room 2.8.5 may resolve an older reader that cannot parse Kotlin 2.5 metadata.
    kapt("org.jetbrains.kotlin:kotlin-metadata-jvm:2.5.0")

    implementation("com.google.ai.edge.litertlm:litertlm-android:0.19.0")

    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20261213")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:core:1.7.0")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4:1.7.3")
    debugImplementation("androidx.compose.ui:ui-test-manifest:1.7.3")
}

kapt {
    correctErrorTypes = true
}
