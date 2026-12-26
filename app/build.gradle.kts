plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "cx.exc.daash"
    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }

    // Slim is the default ship shape: one ABI + R8. Opt out with -PslimApk=false (fat debug/CI).
    // -Pabi=armeabi-v7a ships the 32-bit ARM APK for phones whose Android is still 32-bit.
    val slimApk = (project.findProperty("slimApk") as String?)?.equals("false", ignoreCase = true) != true
    val abiFilter = (project.findProperty("abi") as String?)?.trim().orEmpty()

    // The libraries bring dozens of languages; only the app's own (Language.kt), so that a screen is never in two.
    androidResources {
        localeFilters += listOf("en", "th")
    }

    defaultConfig {
        applicationId = "cx.exc.daash"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        // CI passes -PappVersion (from the release tag, e.g. "1", "1.1") and -PversionSuffix ("" for a release,
        // "-dev" otherwise). Shown as "v<versionName>".
        versionName = ((project.findProperty("appVersion") as String?) ?: "1") +
            ((project.findProperty("versionSuffix") as String?) ?: "-dev")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Short git hash for Share Logs triage (configuration-cache safe).
        val gitHash = providers.exec {
            commandLine("git", "rev-parse", "--short", "HEAD")
            workingDir(rootProject.projectDir)
            isIgnoreExitValue = true
        }.standardOutput.asText.map { text ->
            val t = text.trim()
            if (t.matches(Regex("[0-9a-f]{4,40}"))) t else "unknown"
        }.orElse("unknown")
        // Google Maps key for the saved-rides map: MAPS_API_KEY in local.properties (not in git) or the environment.
        // It only works for this package and signing certificate. Without one the map is blank, but the route shows.
        val mapsKey = providers.fileContents(rootProject.layout.projectDirectory.file("local.properties")).asText
            .map { text -> text.lineSequence().firstOrNull { it.startsWith("MAPS_API_KEY=") }?.substringAfter("=")?.trim().orEmpty() }
            .orElse("").get().ifEmpty { providers.environmentVariable("MAPS_API_KEY").getOrElse("") }
        manifestPlaceholders["MAPS_API_KEY"] = mapsKey
        buildConfigField("String", "GIT_HASH", "\"${gitHash.get()}\"")

        if (slimApk || abiFilter.isNotEmpty()) {
            ndk {
                abiFilters += listOf(abiFilter.ifEmpty { "arm64-v8a" })
            }
        }
    }

    signingConfigs {
        create("debugRelease") {
            storeFile = file("${System.getProperty("user.home")}/.android/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = slimApk
            isShrinkResources = slimApk
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debugRelease")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    buildFeatures {
        buildConfig = true
    }

    // Wireless Android Auto needs the packaged aa_privkey (same as prior releases).
    lint {
        disable += "PackagedPrivateKey"
        checkReleaseBuilds = true
    }
}

dependencies {
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.core.ktx)
    implementation(libs.material)
    implementation(libs.mlkit.barcodescanner)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.protobuf.java)
    implementation(libs.conscrypt.android)
    implementation(libs.play.services.maps)
    testImplementation(libs.junit)
    testImplementation("org.json:json:20240303") // real org.json for JVM unit tests (Android's is a stub)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}