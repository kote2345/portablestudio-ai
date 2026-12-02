plugins {
    id("com.android.application")
}

val levoNotices = tasks.register<Sync>("prepareLevoNotices") {
    from(rootProject.file("vendor/LeVo2.cpp")) {
        include("LICENSE", "THIRD_PARTY_NOTICES.md",
            "third_party/llama-unicode/LICENSE", "third_party/utf8proc/LICENSE.md")
        into("licenses/levo2")
    }
    into(layout.buildDirectory.dir("generated/levoAssets"))
}

android {
    sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("generated/levoAssets"))
    namespace = "com.acestep.mobile"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.acestep.mobile"
        // Vulkan 1.1 entry points used by GGML are exported by Android 9+.
        minSdk = 28
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_STL=c++_shared", "-DACESTEP_HEXAGON=ON", "-DHEXAGON_SDK_ROOT=D:/Hexagon_SDK/6.7.0.0", "-DGGML_HEXAGON_HTP_ARCHS=v81")
                cppFlags += "-std=c++17"
            }
        }
    }
    externalNativeBuild {
        cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.31.6" }
    }
    buildTypes {
        release {
            // Local testing build: matches the existing debug APK so that
            // updating preserves downloaded models. Not for distribution.
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
}

tasks.named("preBuild").configure { dependsOn(levoNotices) }
