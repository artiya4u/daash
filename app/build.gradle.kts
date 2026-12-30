import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

/** A key from local.properties (not in git), or else from the environment; empty without one. */
fun localKey(name: String): String =
    providers.fileContents(rootProject.layout.projectDirectory.file("local.properties")).asText
        .map { text -> text.lineSequence().firstOrNull { it.startsWith("$name=") }?.substringAfter("=")?.trim().orEmpty() }
        .orElse("").get().ifEmpty { providers.environmentVariable(name).getOrElse("") }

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
        versionCode = 11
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
        // The key for Google's maps in the app: MAPS_API_KEY in local.properties (not in git) or the environment. The same in every
        // build. Anyone can read it in a published app, so it must be for Maps SDK for Android only, which is free.
        manifestPlaceholders["MAPS_API_KEY"] = localKey("MAPS_API_KEY")
        buildConfigField("String", "GIT_HASH", "\"${gitHash.get()}\"")
        // The global Zontes PKE master key for the optional emergency keyless remote: PKE_MASTER_KEY in
        // local.properties (not in git) or the environment; empty without one (the remote stays unavailable).
        // It is the one key the official Zontes app already ships in the clear, so publishing a build carries no
        // secret of the user's — per-bike values (MCU ID, PKE code, keyless password) are entered on the device.
        buildConfigField("String", "PKE_MASTER_KEY", "\"${localKey("PKE_MASTER_KEY")}\"")

        if (slimApk || abiFilter.isNotEmpty()) {
            ndk {
                abiFilters += listOf(abiFilter.ifEmpty { "arm64-v8a" })
            }
        }
    }

    // The published app's own signature: RELEASE_SIGNING in local.properties is the path of a file, outside the project, with
    // RELEASE_STORE_FILE, RELEASE_STORE_PASSWORD, RELEASE_KEY_ALIAS and RELEASE_KEY_PASSWORD. Every release needs the same one:
    // with another, Android won't update the app.
    val signing = localKey("RELEASE_SIGNING").takeIf { it.isNotEmpty() }?.let { path ->
        val text = providers.fileContents(layout.projectDirectory.file(path)).asText.orNull ?: error("RELEASE_SIGNING: no file at $path")
        Properties().apply { load(text.reader()) } to File(path).parentFile
    }

    signingConfigs {
        if (signing != null) create("published") {
            val (values, folder) = signing
            fun value(name: String) = values.getProperty(name)?.trim() ?: error("RELEASE_SIGNING: no $name")
            // Where it says, or else beside that file.
            storeFile = File(value("RELEASE_STORE_FILE")).let { f -> if (f.isAbsolute && f.exists()) f else File(folder, f.name) }
            storePassword = value("RELEASE_STORE_PASSWORD")
            keyAlias = value("RELEASE_KEY_ALIAS")
            keyPassword = value("RELEASE_KEY_PASSWORD")
        }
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
            signingConfig = signingConfigs.getByName(if (signing != null) "published" else "debugRelease")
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