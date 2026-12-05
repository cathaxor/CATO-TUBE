plugins {
    id("com.android.application") version "9.3.1"
}

android {
    namespace = "com.cathaxor.catotube"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.cathaxor.catotube"
        minSdk = 29
        targetSdk = 35
        versionCode = 8
        versionName = "1.3.0"
    }
    flavorDimensions += "extractor"
    productFlavors {
        create("lite") {
            dimension = "extractor"
            applicationIdSuffix = ".lite"
        }
        create("full") { dimension = "extractor" }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        jniLibs.useLegacyPackaging = true
        jniLibs.keepDebugSymbols += "**/libpython.zip.so"
    }
}

dependencies {
    val media3Version = "1.11.1"
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    "fullImplementation"("androidx.media3:media3-exoplayer:$media3Version")
    "fullImplementation"("androidx.media3:media3-ui:$media3Version")
    "fullImplementation"("androidx.media3:media3-session:$media3Version")
    "fullImplementation"("androidx.media3:media3-muxer:$media3Version")
    "fullImplementation"("com.github.TeamNewPipe:NewPipeExtractor:v0.27.1")
    "fullImplementation"("org.libtorrent4j:libtorrent4j:2.1.0-38")
    "fullRuntimeOnly"("org.libtorrent4j:libtorrent4j-android-arm:2.1.0-38")
    "fullRuntimeOnly"("org.libtorrent4j:libtorrent4j-android-arm64:2.1.0-38")
    "fullImplementation"("io.github.junkfood02.youtubedl-android:library:0.18.1")
    "fullRuntimeOnly"("androidx.media3:media3-exoplayer-hls:$media3Version")
    "fullRuntimeOnly"("androidx.media3:media3-exoplayer-dash:$media3Version")
}
