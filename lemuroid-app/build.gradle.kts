import buildlogic.calculateSha256
import org.gradle.api.provider.ValueSource
import org.gradle.api.provider.ValueSourceParameters
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

plugins {
    id("com.android.application")
    id("kotlin-android")
    id("kotlin-kapt")
    id("androidx.navigation.safeargs.kotlin")
    id("kotlinx-serialization")
    id("androidx.baselineprofile")
    id("org.jetbrains.kotlin.plugin.compose")
}

// A value source lets Gradle invalidate its configuration cache on a new minute.
abstract class JolvenBuildMinute : ValueSource<Long, ValueSourceParameters.None> {
    override fun obtain(): Long = Instant.now().epochSecond / 60L
}

val jolvenMinute =
    providers
        .gradleProperty("jolvenMinute")
        .map { it.toLong() }
        .orElse(providers.of(JolvenBuildMinute::class.java) {})
        .get()

android {
    sourceSets.getByName("main").assets.srcDir(rootProject.file("site/guia"))
    sourceSets.maybeCreate("freeDynamic").assets.srcDir(
        layout.buildDirectory
            .dir("generated/core-hashes")
            .get()
            .asFile,
    )
    defaultConfig {
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        if (!providers.gradleProperty("legacy32").isPresent) {
            ndk { abiFilters += setOf("arm64-v8a", "x86_64") }
        } else {
            ndk { abiFilters += setOf("armeabi-v7a", "x86") }
        }
        versionCode = Math.toIntExact(jolvenMinute)
        versionName =
            DateTimeFormatter
                .ofPattern("yy.MMdd.HHmm", Locale.ROOT)
                .withZone(ZoneId.of("America/Sao_Paulo"))
                .format(Instant.ofEpochSecond(jolvenMinute * 60L))
        applicationId = "br.com.redclaw.jolven"
    }
    flavorDimensions += listOf("opensource", "cores")

    if (usePlayDynamicFeatures()) {
        println("Building Google Play version. Bundling dynamic features.")
        dynamicFeatures.addAll(
            setOf(
                ":lemuroid_core_desmume",
                ":lemuroid_core_dosbox_pure",
                ":lemuroid_core_fbneo",
                ":lemuroid_core_fceumm",
                ":lemuroid_core_gambatte",
                ":lemuroid_core_genesis_plus_gx",
                ":lemuroid_core_handy",
                ":lemuroid_core_mame2003_plus",
                ":lemuroid_core_mednafen_ngp",
                ":lemuroid_core_mednafen_pce_fast",
                ":lemuroid_core_mednafen_wswan",
                ":lemuroid_core_melonds",
                ":lemuroid_core_mgba",
                ":lemuroid_core_mupen64plus_next_gles3",
                ":lemuroid_core_armsx2",
                ":lemuroid_core_pcsx_rearmed",
                ":lemuroid_core_ppsspp",
                ":lemuroid_core_prosystem",
                ":lemuroid_core_snes9x",
                ":lemuroid_core_stella",
                ":lemuroid_core_azahar",
                ":lemuroid_core_citra",
                ":lemuroid_core_dolphin",
            ),
        )
    }

    // Since some dependencies are closed source we make a completely free as in free speech variant.

    productFlavors {

        create("free") {
            dimension = "opensource"
        }

        create("play") {
            dimension = "opensource"
        }

        // Include cores in the final apk
        create("bundle") {
            dimension = "cores"
        }

        // Download cores on demand (from GooglePlay or GitHub)
        create("dynamic") {
            dimension = "cores"
        }
    }

    packagingOptions {
        jniLibs {
            // Stripping created some issues with some libretro cores such as ppsspp
            keepDebugSymbols += setOf("*/*/*_libretro_android.so")
            useLegacyPackaging = true
        }
        resources {
            excludes += setOf("META-INF/versions/9/OSGI-INF/MANIFEST.MF", "META-INF/LICENSE.md", "META-INF/NOTICE.md")
            excludes += setOf("META-INF/DEPENDENCIES", "META-INF/library_release.kotlin_module")
        }
    }

    signingConfigs {
        maybeCreate("debug").apply {
            storeFile = file("$rootDir/debug.keystore")
        }

        maybeCreate("release").apply {
            storeFile = file("$rootDir/release.jks")
            keyAlias = "lemuroid"
            storePassword = "lemuroid"
            keyPassword = "lemuroid"
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            signingConfig = signingConfigs["release"]
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            resValue("string", "lemuroid_name", "Jolven")
        }
        getByName("debug") {
            resValue("string", "lemuroid_name", "Jolven")
        }
    }

    lint {
        disable += setOf("MissingTranslation", "ExtraTranslation", "EnsureInitializerMetadata")
    }

    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }

    kotlinOptions {
        jvmTarget = "17"
    }
    namespace = "com.swordfish.lemuroid"
}

dependencies {
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("junit:junit:4.13.2")

    implementation(project(":retrograde-util"))
    implementation(project(":remote-play"))
    implementation(project(":retrograde-app-shared"))
    implementation(project(":lemuroid-metadata-libretro-db"))
    implementation(project(":lemuroid-touchinput"))

    "baselineProfile"(project(":baselineprofile"))
    implementation(deps.libs.androidx.profileInstaller)

    if (!providers.gradleProperty("legacy32").isPresent) implementation(project(":cartridge-cores"))
    implementation(project(":cartridge-j2me"))
    "bundleImplementation"(project(":bundled-cores"))

    "freeImplementation"(project(":lemuroid-app-ext-free"))
    "playImplementation"(project(":lemuroid-app-ext-play"))

    implementation(deps.libs.androidx.navigation.navigationFragment)
    implementation(deps.libs.androidx.navigation.navigationUi)
    implementation(deps.libs.androidx.navigation.compose)
    implementation(deps.libs.material)
    implementation(deps.libs.coil.coil)
    implementation(deps.libs.coil.coilCompose)
    implementation(deps.libs.androidx.appcompat.constraintLayout)
    implementation(deps.libs.androidx.activity.activity)
    implementation(deps.libs.androidx.activity.activityKtx)
    implementation(deps.libs.androidx.activity.compose)
    implementation(deps.libs.androidx.appcompat.appcompat)
    implementation(deps.libs.androidx.preferences.preferencesKtx)
    implementation(deps.libs.arch.work.runtime)
    implementation(deps.libs.arch.work.runtimeKtx)
    implementation(deps.libs.androidx.lifecycle.commonJava8)
    implementation(deps.libs.androidx.lifecycle.reactiveStreams)

    kapt(deps.libs.androidx.lifecycle.processor)

    implementation(deps.libs.androidx.leanback.leanback)
    implementation(deps.libs.androidx.leanback.leanbackPreference)
    implementation(deps.libs.androidx.leanback.leanbackPaging)

    implementation(deps.libs.androidx.appcompat.recyclerView)
    implementation(deps.libs.androidx.paging.common)
    implementation(deps.libs.androidx.paging.runtime)
    implementation(deps.libs.androidx.room.common)
    implementation(deps.libs.androidx.room.runtime)
    implementation(deps.libs.androidx.room.ktx)
    implementation(deps.libs.dagger.android.core)
    implementation(deps.libs.dagger.android.support)
    implementation(deps.libs.dagger.core)
    implementation(deps.libs.kotlinxCoroutinesAndroid)
    implementation(deps.libs.okHttp3)
    implementation(deps.libs.okio)
    implementation(deps.libs.retrofit)
    implementation(deps.libs.flowPreferences)
    implementation(deps.libs.guava)
    implementation(deps.libs.androidx.documentfile)
    implementation("org.apache.commons:commons-compress:1.28.0")
    implementation("org.tukaani:xz:1.10")
    implementation("androidx.webkit:webkit:1.14.0")
    implementation(deps.libs.androidx.leanback.tvProvider)
    implementation(deps.libs.harmony)
    implementation(deps.libs.startup)
    implementation(deps.libs.kotlin.serialization)
    implementation(deps.libs.kotlin.serializationJson)

    implementation(platform(deps.libs.androidx.compose.composeBom))
    implementation(deps.libs.androidx.compose.foundation)
    implementation(deps.libs.androidx.compose.material3)
    implementation(deps.libs.androidx.compose.material3AdaptiveNavigationSuite)
    implementation(deps.libs.androidx.compose.constraintLayout)
    debugImplementation(deps.libs.androidx.compose.tooling)
    implementation(deps.libs.androidx.compose.toolingPreview)
    implementation(deps.libs.androidx.compose.extendedIcons)
    implementation(deps.libs.androidx.compose.accompanist.systemUiController)
    implementation(deps.libs.androidx.compose.accompanist.drawablePainter)
    implementation(deps.libs.androidx.paging.compose)
    implementation(deps.libs.androidx.lifecycle.viewModelCompose)
    implementation(deps.libs.composeHtmlText)

    implementation(deps.libs.composeSettings.uiTiles)
    implementation(deps.libs.composeSettings.uiTilesExtended)
    implementation(deps.libs.composeSettings.diskStorage)
    implementation(deps.libs.composeSettings.memoryStorage)

    implementation(deps.libs.libretrodroid)
    implementation("com.zonaro:alphaengine:1.0")

    kapt(deps.libs.dagger.android.processor)
    kapt(deps.libs.dagger.compiler)
}

fun usePlayDynamicFeatures(): Boolean {
    val task = gradle.startParameter.taskRequests.toString()
    return task.contains("Play") && task.contains("Dynamic")
}

// The adapted weighted grid uses Foundation internals. Friend access applies to the whole
// app compilation; test tasks retain their normal friend paths. No Foundation version is pinned.
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    if (!name.contains("Test")) {
        compilerOptions.freeCompilerArgs.addAll(
            libraries.elements.map { files ->
                val foundationJars =
                    files.map { it.asFile }.filter {
                        it.name.matches(Regex("(?:jetified-)?foundation(?:-android)?(?:-api)?\\.jar"))
                    }
                check(foundationJars.size == 1) {
                    "Expected one Foundation JAR for the adapted lazy grid; found: $foundationJars"
                }
                listOf("-Xfriend-paths=${foundationJars.single().absolutePath}")
            },
        )
    }
}

val generateCoreHashes by tasks.registering {
    description = "Generates SHA-256 hashes for cores downloaded by the freeDynamic variant."
    val cores =
        fileTree("$rootDir/lemuroid-cores") {
            include("lemuroid_core_*/src/main/jniLibs/*/*.so")
        }
    inputs.files(cores)
    outputs.dir(layout.buildDirectory.dir("generated/core-hashes"))
    doLast {
        val cores = inputs.files
        val output = outputs.files.singleFile.resolve("core-sha256.txt")
        output.parentFile.mkdirs()
        check(!cores.isEmpty) { "Core binaries are missing; initialize the lemuroid-cores submodule" }
        output.printWriter().use { writer ->
            cores.files.sortedBy { it.path }.forEach { file ->
                writer.println("${file.parentFile.name}/${file.name} ${file.calculateSha256()}")
            }
        }
    }
}

tasks.matching { it.name.matches(Regex("mergeFreeDynamic.*Assets")) }.configureEach {
    dependsOn(generateCoreHashes)
}
