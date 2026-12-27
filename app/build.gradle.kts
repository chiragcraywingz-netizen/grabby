import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

fun prop(name: String) = providers.gradleProperty(name).getOrElse("")
val keys = Properties().apply {
    val f = file("D:/sahej-keys/keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val engine = Properties().apply { rootProject.file("engine.properties").inputStream().use { load(it) } }

android {
    namespace = "com.grabby.app"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig {
        applicationId = "com.grabby.app"
        minSdk = 29
        targetSdk = 36
        versionCode = prop("grabby.versionCode").toInt()
        versionName = prop("grabby.versionName")
        buildConfigField("String", "UPDATE_REPO", "\"${prop("grabby.updateRepo")}\"")
        // Only set for local update tests; release builds use GitHub.
        buildConfigField("String", "UPDATE_FEED", "\"${prop("grabby.updateFeed")}\"")
        buildConfigField("String", "YTDLP", "\"${engine["ytdlp"]}\"")
        manifestPlaceholders["cleartext"] = prop("grabby.updateFeed").startsWith("http://").toString()
    }
    signingConfigs {
        if (keys.isNotEmpty()) create("release") {
            storeFile = file(keys.getProperty("storeFile"))
            storePassword = keys.getProperty("storePassword")
            keyAlias = keys.getProperty("keyAlias")
            keyPassword = keys.getProperty("keyPassword")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = false
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // The engines run as native processes, so they must be unpacked on install.
    packaging {
        jniLibs { useLegacyPackaging = true; keepDebugSymbols += "**/*.zip.so" }
        resources.excludes += setOf("META-INF/{AL2.0,LGPL2.1}", "META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*")
    }
    androidResources { noCompress += listOf("zip"); localeFilters += "en" }
    lint { checkReleaseBuilds = false }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.core:core-splashscreen:1.2.0")
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("io.coil-kt.coil3:coil-compose:3.7.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.7.0")
    implementation("io.coil-kt.coil3:coil-video:3.7.0")
    implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1")
}
