import br.com.redclaw.jolven.build.MoonlightDepsTask

plugins {
    id("com.android.library")
    id("kotlin-android")
}

val moonlightDepsUrl =
    "https://github.com/moonlight-stream/moonlight-mobile-deps/releases/download/v4/moonlight-android-deps.zip"
val moonlightDepsSha256 = "2452d0fdbd964dc13700583c7fca0252da77e5a835fd565701a6061b83579b4e"

val setupMoonlightDeps by tasks.registering(MoonlightDepsTask::class) {
    description = "Downloads and verifies Moonlight prebuilt static libraries (OpenSSL, Opus, libexpat)."
    downloadUrl.set(moonlightDepsUrl)
    expectedSha256.set(moonlightDepsSha256)
    outputDir.set(layout.projectDirectory.dir("libs"))
}

tasks.configureEach {
    if (
        name == "preBuild" ||
        name.startsWith("configureNdkBuild") ||
        name.startsWith("buildNdkBuild") ||
        name.startsWith("externalNativeBuild")
    ) {
        dependsOn(setupMoonlightDeps)
    }
}

android {
    namespace = "br.com.redclaw.jolven.remoteplay"
    compileSdk = deps.android.compileSdkVersion

    defaultConfig {
        minSdk = deps.android.minSdkVersion
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    externalNativeBuild {
        ndkBuild {
            path = file("src/main/jni/Android.mk")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(deps.libs.okHttp3)

    testImplementation("junit:junit:4.13.2")
    testImplementation("net.sf.kxml:kxml2:2.3.0")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
