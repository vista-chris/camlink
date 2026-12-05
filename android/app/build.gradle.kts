plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// NDI is compiled only when both switches are supplied. This keeps the default
// APK free of any dependency on the proprietary NDI SDK while allowing a
// licensed integrator to build the real JNI sender.
val ndiRequested: Boolean =
    (providers.gradleProperty("camlink.ndi.enabled").orNull ?: "false").toBoolean()
val ndiSdkDir: String? = providers.environmentVariable("NDI_SDK_DIR").orNull
val ndiBuildEnabled: Boolean = ndiRequested && !ndiSdkDir.isNullOrBlank()

android {
    namespace = "studio.camlink"
    compileSdk = 35

    defaultConfig {
        applicationId = "studio.camlink"
        minSdk = 26
        targetSdk = 35
        versionCode = 19
        versionName = "1.3.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true

        buildConfigField("boolean", "NDI_ENABLED", ndiBuildEnabled.toString())
        buildConfigField("int", "PROTOCOL_VERSION", "1")
        buildConfigField("String", "WEBRTC_SDK_VERSION", "\"125.6422.07\"")

        if (ndiBuildEnabled) {
            externalNativeBuild {
                cmake {
                    arguments += listOf("-DNDI_SDK_DIR=${ndiSdkDir.orEmpty()}")
                    abiFilters += listOf("arm64-v8a", "armeabi-v7a")
                    cppFlags += "-std=c++17"
                }
            }
            ndk {
                abiFilters += listOf("arm64-v8a", "armeabi-v7a")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += listOf("-Xjvm-default=all")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += listOf(
                "/META-INF/AL2.0",
                "/META-INF/LGPL2.1",
                "/META-INF/DEPENDENCIES",
                "/META-INF/LICENSE*",
                "/META-INF/NOTICE*",
            )
        }
        jniLibs {
            // NDI ships as a runtime .so that libcamlink_ndi.so links against.
            // Legacy packaging keeps the runtime resolvable on every supported API.
            useLegacyPackaging = true
        }
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    if (ndiBuildEnabled) {
        externalNativeBuild {
            cmake {
                path = file("../../native/ndi/android/CMakeLists.txt")
                version = "3.22.1"
            }
        }
        sourceSets.getByName("main").jniLibs.srcDir("${ndiSdkDir.orEmpty()}/lib")
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-service:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.8.5")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("androidx.camera:camera-core:1.4.1")
    implementation("androidx.camera:camera-camera2:1.4.1")
    implementation("androidx.camera:camera-lifecycle:1.4.1")
    implementation("androidx.camera:camera-view:1.4.1")
    implementation("androidx.camera:camera-video:1.4.1")

    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.zxing:core:3.5.3")
    testImplementation("junit:junit:4.13.2")

    // Custom WebRTC fork with libwebrtc m125. Provides org.webrtc.* APIs.
    implementation("io.github.webrtc-sdk:android:125.6422.07")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
