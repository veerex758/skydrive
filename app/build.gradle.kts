import java.net.URI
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

android {
    namespace = "com.skydive.agent"
    compileSdk = 36

    defaultConfig {
        // Public gateway URL. Provider credentials and beta tokens must never be compiled into the APK.
        val configuredCloudAiUrl = providers.gradleProperty("SPACEDRIVE_CLOUD_AI_URL").orNull
            ?: providers.environmentVariable("SPACEDRIVE_CLOUD_AI_URL").orNull
        val cloudAiUrl = configuredCloudAiUrl?.takeIf { it.isNotBlank() }
            ?: "https://spacedrive-n8op5fxaq-victor-35bc.vercel.app/api/v1/plan"
        val cloudAiUri = runCatching { URI(cloudAiUrl) }.getOrNull()
        require(
            cloudAiUri != null &&
                cloudAiUri.scheme.equals("https", ignoreCase = true) &&
                !cloudAiUri.host.isNullOrBlank() &&
                cloudAiUri.rawUserInfo == null &&
                cloudAiUri.rawQuery == null &&
                cloudAiUri.rawFragment == null &&
                cloudAiUri.path == "/api/v1/plan"
        ) {
            "SPACEDRIVE_CLOUD_AI_URL must be an HTTPS /api/v1/plan endpoint without embedded credentials, query parameters or fragments."
        }
        val escapedCloudAiUrl = cloudAiUrl.replace("\\", "\\\\").replace("\"", "\\\"")
        buildConfigField("String", "SPACEDRIVE_CLOUD_AI_URL", "\"$escapedCloudAiUrl\"")

        val configuredSupabaseUrl = providers.gradleProperty("SPACEDRIVE_SUPABASE_URL").orNull
            ?: providers.environmentVariable("SPACEDRIVE_SUPABASE_URL").orNull.orEmpty()
        val configuredSupabaseAnonKey = providers.gradleProperty("SPACEDRIVE_SUPABASE_ANON_KEY").orNull
            ?: providers.environmentVariable("SPACEDRIVE_SUPABASE_ANON_KEY").orNull.orEmpty()
        require(configuredSupabaseUrl.isBlank() == configuredSupabaseAnonKey.isBlank()) {
            "Configure both SPACEDRIVE_SUPABASE_URL and SPACEDRIVE_SUPABASE_ANON_KEY, or leave both empty."
        }
        if (configuredSupabaseUrl.isNotBlank()) {
            val supabaseUri = runCatching { URI(configuredSupabaseUrl) }.getOrNull()
            require(
                supabaseUri != null &&
                    supabaseUri.scheme.equals("https", ignoreCase = true) &&
                    !supabaseUri.host.isNullOrBlank() &&
                    supabaseUri.rawUserInfo == null &&
                    supabaseUri.rawQuery == null &&
                    supabaseUri.rawFragment == null &&
                    (supabaseUri.path.isNullOrEmpty() || supabaseUri.path == "/")
            ) {
                "SPACEDRIVE_SUPABASE_URL must be an HTTPS Supabase project URL without credentials, paths, query parameters or fragments."
            }
        }
        val escapedSupabaseUrl = configuredSupabaseUrl.replace("\\", "\\\\").replace("\"", "\\\"")
        val escapedSupabaseAnonKey = configuredSupabaseAnonKey.replace("\\", "\\\\").replace("\"", "\\\"")
        buildConfigField("String", "SPACEDRIVE_SUPABASE_URL", "\"$escapedSupabaseUrl\"")
        buildConfigField("String", "SPACEDRIVE_SUPABASE_ANON_KEY", "\"$escapedSupabaseAnonKey\"")
        applicationId = "com.skydive.agent"
        minSdk = 26
        targetSdk = 36
        versionCode = 5
        versionName = "0.4.1"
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
        }
        release {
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

    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    kapt("androidx.room:room-compiler:2.8.5")
    // Room 2.8.5 may resolve an older reader that cannot parse Kotlin 2.5 metadata.
    kapt("org.jetbrains.kotlin:kotlin-metadata-jvm:2.5.0")

    implementation("com.google.ai.edge.litertlm:litertlm-android:0.19.0")

    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20261213")
}

kapt {
    correctErrorTypes = true
}
