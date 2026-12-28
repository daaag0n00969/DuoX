plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.compiler)
}

val releaseCert = rootProject.file("app/release-cert.sha256").takeIf { it.isFile }
    ?.readText()?.trim().orEmpty()
require(releaseCert.isEmpty() || releaseCert.matches(Regex("[a-f0-9]{64}"))) { "Invalid public release certificate SHA-256" }

val injectedVersionName = (findProperty("versionName") as String?)?.takeIf { it.isNotBlank() } ?: "0.1.0"
val injectedVersionCode = (findProperty("versionCode") as String?)?.toIntOrNull() ?: 1

fun localProperty(key: String): String? {
    val file = rootProject.file("local.properties")
    if (!file.exists()) return null
    return file.readLines()
        .map { it.trim() }
        .firstOrNull { it.startsWith("$key=") }
        ?.substringAfter("=")
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
}

// Public OAuth application ID; never put the OAuth secret or access token here.
val registeredYandexClientId = rootProject.file("app/yandex-client-id.txt").readText().trim()
require(registeredYandexClientId.matches(Regex("[a-f0-9]{32}"))) { "Missing or invalid DuoX public Yandex client ID" }
val selectedYandexClientId = sequenceOf(
    findProperty("YANDEX_OAUTH_CLIENT_ID") as String?,
    localProperty("YANDEX_OAUTH_CLIENT_ID"),
    System.getenv("YANDEX_OAUTH_CLIENT_ID"),
).mapNotNull { it?.trim()?.takeIf(String::isNotBlank) }.firstOrNull() ?: registeredYandexClientId
require(selectedYandexClientId.matches(Regex("[a-fA-F0-9]{32}"))) { "Invalid public Yandex client ID" }
if (System.getenv("DUOX_FULL_RELEASE") == "1") {
    require(selectedYandexClientId == registeredYandexClientId) { "Stable release must use the registered DuoX Yandex client" }
}
val yandexClientId = selectedYandexClientId
    .replace("\\", "\\\\")
    .replace("\"", "\\\"")

android {
    namespace = "io.duox.filemanager"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.duox.filemanager"
        minSdk = 26
        targetSdk = 35
        versionCode = injectedVersionCode
        versionName = injectedVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true
        buildConfigField("String", "YANDEX_OAUTH_CLIENT_ID", "\"$yandexClientId\"")
        buildConfigField("String", "RELEASE_CERT_SHA256", "\"$releaseCert\"")
    }

    val keystorePath = System.getenv("DUOX_KEYSTORE_PATH")
    val keystorePassword = System.getenv("KEYSTORE_PASSWORD")
    val keyAlias = System.getenv("KEY_ALIAS")
    val keyPassword = System.getenv("KEY_PASSWORD")
    val canSignRelease = !keystorePath.isNullOrBlank() &&
        !keystorePassword.isNullOrBlank() &&
        !keyAlias.isNullOrBlank() &&
        !keyPassword.isNullOrBlank() &&
        file(keystorePath).exists()

    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            this.keyAlias = "androiddebugkey"
            this.keyPassword = "android"
        }
        if (canSignRelease) {
            create("release") {
                storeFile = file(keystorePath!!)
                storePassword = keystorePassword
                this.keyAlias = keyAlias
                this.keyPassword = keyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (canSignRelease) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            signingConfig = signingConfigs.getByName("debug")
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
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    lint {
        abortOnError = true
        warningsAsErrors = false
        checkReleaseBuilds = false
        disable += setOf(
            "MissingTranslation",
            "ExtraTranslation",
            "OldTargetApi",
            "GradleDependency",
            "NewerVersionAvailable",
            "AndroidGradlePluginVersion",
        )
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.foundation)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.truth)
    testImplementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.okhttp.mockwebserver)
}
