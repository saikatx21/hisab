plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp")          // Room annotation processing
}

val appVersion = groovy.json.JsonSlurper().parse(rootProject.file("version.json")) as Map<*, *>
val baseVersionCode = (appVersion["versionCode"] as? Number)?.toInt()
    ?: error("android/version.json must contain an integer versionCode")
val baseVersionName = appVersion["versionName"] as? String
    ?: error("android/version.json must contain a string versionName")

/**
 * Auto-progressing version so every update installs over the last one.
 *
 * The old build read versionCode straight from version.json (a hardcoded 1), so
 * every APK was version 1 and Android treated each as the SAME version — no
 * progression, and an "update" would not replace the installed app by version.
 *
 * We derive a monotonic increment that works both in CI and locally:
 *   - CI build number: GitHub Actions GITHUB_RUN_NUMBER, or Codemagic
 *     BUILD_NUMBER / PROJECT_BUILD_NUMBER. These only ever go up.
 *   - Local fallback: the git commit count (also monotonic across commits).
 *   - Last resort: 0 (so a bare local build is still base).
 * versionCode = baseVersionCode + increment, so a bump of baseVersionCode in
 * version.json still raises the floor for a marketing release.
 */
fun buildIncrement(): Int {
    val ci = sequenceOf("GITHUB_RUN_NUMBER", "BUILD_NUMBER", "PROJECT_BUILD_NUMBER")
        .mapNotNull { System.getenv(it)?.trim()?.toIntOrNull() }
        .firstOrNull()
    if (ci != null) return ci
    return runCatching {
        val p = ProcessBuilder("git", "rev-list", "--count", "HEAD")
            .directory(rootProject.rootDir)
            .redirectErrorStream(true)
            .start()
        val out = p.inputStream.bufferedReader().readText().trim()
        p.waitFor()
        out.toIntOrNull() ?: 0
    }.getOrDefault(0)
}

val versionIncrement = buildIncrement()
val appVersionCode = baseVersionCode + versionIncrement
// Keep the marketing name from version.json, but append the build number for
// non-release channels so progression is visible on the About screen.
val appVersionName = baseVersionName

android {
    namespace = "com.example.pos"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.hisab.pos"
        minSdk = 24
        targetSdk = 34
        // Auto-progressing version so each update installs over the last.
        // versionCode = base (version.json) + CI build number / git commit count.
        versionCode = appVersionCode
        versionName = appVersionName

        // Injected from gradle properties / CI secrets, never hardcoded in
        // source. Read at runtime as BuildConfig.API_BASE / API_TOKEN.
        buildConfigField("String", "API_BASE",
            "\"${project.findProperty("apiBase") ?: ""}\"")
        buildConfigField("String", "API_TOKEN",
            "\"${project.findProperty("apiToken") ?: ""}\"")
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    signingConfigs {
        create("hisab") {
            val keystorePath = System.getenv("CM_KEYSTORE_PATH")
            if (!keystorePath.isNullOrBlank()) {
                storeFile = file(keystorePath)
                storePassword = System.getenv("CM_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("CM_KEY_ALIAS")
                keyPassword = System.getenv("CM_KEY_PASSWORD")
            }
        }
        create("hisabDebug") {
            val keystorePath = System.getenv("CM_DEBUG_KEYSTORE_PATH")
            if (!keystorePath.isNullOrBlank()) {
                storeFile = file(keystorePath)
                storePassword = System.getenv("CM_DEBUG_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("CM_DEBUG_KEY_ALIAS")
                keyPassword = System.getenv("CM_DEBUG_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            // Make progression visible on the debug app: 1.0.0-debug.<increment>.
            // The versionCode still increments too, so each debug update
            // installs over the last.
            versionNameSuffix = "-debug.$versionIncrement"
            // Codemagic supplies a dedicated, stable debug key. Local builds
            // without that key continue to use Android's normal debug signer.
            if (!System.getenv("CM_DEBUG_KEYSTORE_PATH").isNullOrBlank()) {
                signingConfig = signingConfigs.getByName("hisabDebug")
            }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.getByName("hisab")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

/**
 * Export the Room schema to app/schemas/ as JSON, one file per version.
 *
 * These files are checked in on purpose. A migration can only be *tested* against
 * a real record of the previous schema — without one, `MIGRATION_1_2` is verified
 * against a remembered shape, and Room's runtime validation is the first thing
 * that notices a mismatch. On a till that is holding sales which have not reached
 * the server, that surfaces as a crash loop whose only field fix is uninstalling,
 * which destroys the record of money already taken.
 *
 * Also silences the "Schema export directory was not provided" build warning.
 */
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.activity:activity-ktx:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")

    // Local offline queue
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // Deferred background sync with a "network connected" constraint
    implementation("androidx.work:work-runtime-ktx:2.9.1")

    // HTTP to the POS Worker API. JSON handled by org.json, which is in the platform.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // Tile images. Coil handles the memory and disk caching, which is what makes
    // a photo load once per device and then show offline. Writing that by hand
    // against OkHttp would be a cache implementation nobody needs to own.
    implementation("io.coil-kt:coil:2.7.0")

    testImplementation("junit:junit:4.13.2")
}
