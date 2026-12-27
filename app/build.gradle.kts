import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.room)
}

// ---- Version: one place (version.properties), versionCode derived from it ----------------------------------
// versionCode = MAJOR*1000000 + MINOR*10000 + PATCH*100 + BUILD, BUILD = N for beta.N, 50+N for rc.N, 99 for a release.
val appVersionName: String = Properties().apply { rootProject.file("version.properties").inputStream().use(::load) }
    .getProperty("VERSION_NAME") ?: error("VERSION_NAME missing in version.properties")

fun versionCodeOf(name: String): Int {
    val m = Regex("""^(\d+)\.(\d+)\.(\d+)(?:-(beta|rc)\.(\d+))?$""").matchEntire(name)
        ?: error("Version '$name' must look like 1.2.3, 1.2.3-beta.4 or 1.2.3-rc.1")
    val (major, minor, patch, kind, n) = m.destructured
    val build = when (kind) { "beta" -> n.toInt(); "rc" -> 50 + n.toInt(); else -> 99 }
    require(kind != "beta" || n.toInt() in 1..49) { "beta.N must be 1..49 in $name" }
    require(kind != "rc" || n.toInt() in 1..48) { "rc.N must be 1..48 in $name" }
    return major.toInt() * 1_000_000 + minor.toInt() * 10_000 + patch.toInt() * 100 + build
}

// ---- Build ID (git short sha, "-dirty.<hash>" for uncommitted changes): scripts/build-id.cjs --------------
// The script honours env ULTRAVIOLET_BUILD_ID (the build scripts compute it once per run) and warns on stderr.
// Without node: the env value, else "nogit".
val appBuildId: String = runCatching {
    val run = providers.exec {
        commandLine("node", rootProject.file("scripts/build-id.cjs").path)
        workingDir = rootProject.projectDir
        isIgnoreExitValue = true
    }
    run.standardError.asText.get().lines().filter { it.isNotBlank() }.forEach { logger.warn(it) }
    run.standardOutput.asText.get().trim()
}.getOrNull()?.takeIf { it.isNotBlank() }
    ?: System.getenv("ULTRAVIOLET_BUILD_ID")?.takeIf { it.isNotBlank() }
    ?: "nogit".also { logger.warn("build-id: node not found; using \"nogit\"") }
logger.lifecycle("Ultraviolet $appVersionName (build $appBuildId)")

// ---- Config from local.properties or the environment (never committed) ------------------------------------
val localProps = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use(::load)
}
fun config(key: String, env: String): String? =
    (System.getenv(env) ?: localProps.getProperty(key))?.takeIf { it.isNotBlank() }

android {
    namespace = "app.ultraviolet"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "app.ultraviolet"
        minSdk = 26
        targetSdk = 36
        versionName = appVersionName
        versionCode = versionCodeOf(appVersionName)
        // Twitch app Client ID (dev.twitch.tv > Applications, client type "Public"; not a secret): env TWITCH_CLIENT_ID,
        // else local.properties `twitch.clientId=...`, else the committed default in gradle.properties.
        buildConfigField("String", "BUILD_ID", "\"$appBuildId\"")
        val clientId = config("twitch.clientId", "TWITCH_CLIENT_ID") ?: providers.gradleProperty("twitch.clientId").orNull ?: ""
        buildConfigField("String", "TWITCH_CLIENT_ID", "\"$clientId\"")
    }

    signingConfigs {
        create("release") {
            // Set by the release scripts / CI; see docs/DEVELOPMENT.md, "Scripts" and "Releases". Without them release builds stay unsigned.
            config("release.storeFile", "UV_KEYSTORE_FILE")?.let { storeFile = file(it) }
            storePassword = config("release.storePassword", "UV_KEYSTORE_PASSWORD")
            keyAlias = config("release.keyAlias", "UV_KEY_ALIAS")
            keyPassword = config("release.keyPassword", "UV_KEY_PASSWORD") ?: storePassword
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            val release = signingConfigs.getByName("release")
            if (release.storeFile != null) signingConfig = release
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

    // The app can show another language than the phone (language/AppLanguage): every install needs them all.
    bundle.language.enableSplit = false

    testOptions.unitTests.isReturnDefaultValues = true

    lint {
        // targetSdk stays at 36 until the app has been tested against Android 17's behavior changes.
        disable += "OldTargetApi"
        // A new text may go out before it is translated: the app shows it in English. As an error it would stop release builds.
        informational += "MissingTranslation"
    }
}

// ---- The changelog in the app (Settings › Changelog, update/Changelog.kt) ----------------------------------
/** CHANGELOG.md with the fragments of changelog.d/ under [Unreleased], so a build between releases lists its changes too. */
abstract class PackageChangelog : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE)
    abstract val changelog: RegularFileProperty

    @get:InputFiles @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val fragments: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val assets: DirectoryProperty

    @TaskAction
    fun run() {
        val heading = "## [Unreleased]"
        val (before, after) = changelog.get().asFile.readText().split(heading, limit = 2).also {
            require(it.size == 2) { "CHANGELOG.md has no \"$heading\" heading" }
        }
        val pending = fragments.files.sortedBy { it.name }.joinToString("\n\n") { it.readText() }
        assets.get().file("changelog.md").asFile.writeText("$before$heading\n\n$pending\n$after")
    }
}

val packageChangelog = tasks.register<PackageChangelog>("packageChangelog") {
    changelog = rootProject.layout.projectDirectory.file("CHANGELOG.md")
    fragments.from(rootProject.fileTree("changelog.d") { include("*.md"); exclude("README.md") })
}
androidComponents.onVariants { it.sources.assets?.addGeneratedSourceDirectory(packageChangelog, PackageChangelog::assets) }

// ---- The event book (events/README.md): the app fetches it from GitHub; this copy is for when it can't ----------
abstract class PackageEvents : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE)
    abstract val book: RegularFileProperty

    @get:OutputDirectory
    abstract val assets: DirectoryProperty

    @TaskAction
    fun run() {
        book.get().asFile.copyTo(assets.get().file("events.json").asFile, overwrite = true)
    }
}

val packageEvents = tasks.register<PackageEvents>("packageEvents") {
    book = rootProject.layout.projectDirectory.file("events/events.json")
}
androidComponents.onVariants { it.sources.assets?.addGeneratedSourceDirectory(packageEvents, PackageEvents::assets) }

// Room's schema history (app/schemas), committed so database migrations can be checked against it.
room {
    schemaDirectory("$projectDir/schemas")
}

kotlin {
    compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
}

dependencies {
    implementation(project(":core:twitch"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    // Installs the baseline profile (src/main/baseline-prof.txt) on sideloaded installs, where Play's cloud profiles
    // never come: ART compiles those code paths ahead of time after install.
    implementation(libs.androidx.profileinstaller)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.hilt.viewmodel.compose)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.session)
    implementation(libs.media3.ui.compose)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.media3.database) // offline downloads' index

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.coil.gif)

    testImplementation(testFixtures(project(":core:twitch")))
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
