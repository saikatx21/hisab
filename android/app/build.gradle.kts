import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.process.CommandLineArgumentProvider
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.io.File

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
 * The increment comes from the CI build number, which only ever goes up:
 * GitHub Actions GITHUB_RUN_NUMBER, else Codemagic BUILD_NUMBER /
 * PROJECT_BUILD_NUMBER. A plain local build (no CI var) stays at the base
 * versionCode — deliberately NO git subprocess here, because spawning a process
 * during Gradle configuration is a hang risk and the CI checkout is shallow
 * (so a commit count would be meaningless anyway).
 */
fun buildIncrement(): Int =
    sequenceOf("GITHUB_RUN_NUMBER", "BUILD_NUMBER", "PROJECT_BUILD_NUMBER")
        .mapNotNull { System.getenv(it)?.trim()?.toIntOrNull() }
        .firstOrNull()
        ?: 0

/**
 * Use the release tag as the shared version source in Codemagic and GitHub
 * Actions. Their independent run counters cannot safely identify one OTA
 * release because both pipelines publish into the same R2 version namespace.
 */
fun taggedReleaseVersionCode(): Int? {
    val isGitHubTag = System.getenv("GITHUB_REF_TYPE") == "tag"
    val tag = System.getenv("CM_TAG")?.trim()?.takeIf { it.isNotEmpty() }
        ?: System.getenv("GITHUB_REF_NAME")?.trim()?.takeIf { isGitHubTag && it.isNotEmpty() }
        ?: return null
    val match = Regex("^v(\\d+)\\.(\\d+)\\.(\\d+)$").matchEntire(tag)
        ?: error("Release tag must use vMAJOR.MINOR.PATCH, got '$tag'")
    val (major, minor, patch) = match.destructured
    val tagVersionName = "$major.$minor.$patch"
    require(tagVersionName == baseVersionName) {
        "Release tag $tag does not match android/version.json versionName $baseVersionName"
    }
    val majorNumber = major.toLong()
    val minorNumber = minor.toLong()
    val patchNumber = patch.toLong()
    require(majorNumber <= 599 && minorNumber <= 999 && patchNumber <= 999) {
        "Release version $tag exceeds the supported Android versionCode mapping"
    }
    // 1.5B is reserved for stable tags; branch builds stay below this value.
    // This allows an official OTA update to upgrade every signed CI APK.
    val code = 1_500_000_000L + majorNumber * 1_000_000L + minorNumber * 1_000L + patchNumber
    require(code in 1..2_100_000_000L) { "Release version $tag has an invalid Android versionCode" }
    return code.toInt()
}

val taggedVersionCode = taggedReleaseVersionCode()
val versionIncrement = if (taggedVersionCode == null) buildIncrement() else 0
val appVersionCode = taggedVersionCode ?: (baseVersionCode + versionIncrement)
require(taggedVersionCode != null || appVersionCode < 1_500_000_000) {
    "Branch versionCode reached the stable release range; create a version tag instead"
}
val appVersionName = baseVersionName

/** Declares Room's schema directory as a Gradle input for correct cached KSP builds. */
class RoomSchemaArgProvider(
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    val schemaDir: File,
) : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> =
        listOf("room.schemaLocation=${schemaDir.path}")
}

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

    testOptions {
        unitTests.isIncludeAndroidResources = true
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
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.fromTarget("17")
    }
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
    arg(RoomSchemaArgProvider(File(projectDir, "schemas")))
}

// Room exports schemas beside its checked-in inputs. The current version's
// snapshot is generated when KSP first runs, so don't let variants race to
// create/read that shared file. In verification builds, debug KSP is already a
// dependency of unit tests and lint; run it before release KSP.
tasks.configureEach {
    if (name.startsWith("ksp") && name.endsWith("Kotlin")) {
        outputs.cacheIf("Room schema exports must not be replayed from build cache") { false }
    }
    if (name == "kspReleaseKotlin") {
        mustRunAfter("kspDebugKotlin")
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation("androidx.activity:activity-ktx:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")

    // Local offline queue
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")

    // Deferred background sync with a "network connected" constraint
    implementation("androidx.work:work-runtime-ktx:2.9.1")

    // Battery-optimized background party geofencing and foreground fixes.
    implementation("com.google.android.gms:play-services-location:21.4.0")

    // HTTP to the POS Worker API. JSON handled by org.json, which is in the platform.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // Barcode scanning (F10). IntentIntegrator launches a complete scan Activity
    // and hands back the decoded text — no CameraX/MLKit pipeline to own.
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")

    // Tile images. Coil handles the memory and disk caching, which is what makes
    // a photo load once per device and then show offline. Writing that by hand
    // against OkHttp would be a cache implementation nobody needs to own.
    implementation("io.coil-kt:coil:2.7.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
}
