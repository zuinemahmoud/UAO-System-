plugins {
    id("com.android.library")
}

android {
    namespace = "com.arm.aichat"
    compileSdk = 37

    val sdkRoot = System.getenv("ANDROID_SDK_ROOT") ?: System.getenv("ANDROID_HOME")
    val detectedNdkVersion = sdkRoot?.let { root ->
        val ndkDir = file("$root/ndk")
        when {
            file("$root/ndk/29.0.13113456").isDirectory -> "29.0.13113456"
            ndkDir.isDirectory -> ndkDir.listFiles()
                ?.filter { it.isDirectory && file("${it.absolutePath}/toolchains").isDirectory }
                ?.map { it.name }
                ?.sortedDescending()
                ?.firstOrNull()
            else -> null
        }
    }
    val detectedCmakeVersion = sdkRoot?.let { root ->
        val cmakeDir = file("$root/cmake")
        when {
            file("$root/cmake/3.31.6").isDirectory -> "3.31.6"
            cmakeDir.isDirectory -> cmakeDir.listFiles()
                ?.filter { it.isDirectory && file("${it.absolutePath}/bin/cmake").exists() }
                ?.map { it.name }
                ?.sortedDescending()
                ?.firstOrNull()
            else -> null
        }
    }
    val hasNdkAndCmake = detectedNdkVersion != null && detectedCmakeVersion != null

    if (hasNdkAndCmake) {
        ndkVersion = detectedNdkVersion!!
    }

    defaultConfig {
        minSdk = 24

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")

        if (hasNdkAndCmake) {
            ndk {
                abiFilters += listOf("arm64-v8a")
            }
            externalNativeBuild {
                cmake {
                    arguments += "-DCMAKE_BUILD_TYPE=Release"
                    arguments += "-DCMAKE_MESSAGE_LOG_LEVEL=DEBUG"
                    arguments += "-DCMAKE_VERBOSE_MAKEFILE=ON"

                    arguments += "-DBUILD_SHARED_LIBS=ON"
                    arguments += "-DLLAMA_BUILD_APP=OFF"
                    arguments += "-DLLAMA_BUILD_COMMON=ON"
                    arguments += "-DLLAMA_OPENSSL=OFF"

                    arguments += "-DGGML_NATIVE=OFF"
                    arguments += "-DGGML_BACKEND_DL=ON"
                    arguments += "-DGGML_CPU_ALL_VARIANTS=ON"
                    arguments += "-DGGML_LLAMAFILE=OFF"
                }
            }
        }
    }
    if (hasNdkAndCmake) {
        externalNativeBuild {
            cmake {
                path("src/main/cpp/CMakeLists.txt")
                version = detectedCmakeVersion!!
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin {
        jvmToolchain(17)

        compileOptions {
            targetCompatibility = JavaVersion.VERSION_17
        }
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

}

dependencies {
    implementation("androidx.core:core-ktx:1.18.0")
    implementation("androidx.datastore:datastore-preferences:1.1.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
}
