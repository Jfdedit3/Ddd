plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.ddd.ubuplasma"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.ddd.ubuplasma"
        minSdk = 26
        targetSdk = 34
        ndk { abiFilters += "arm64-v8a" }
        versionCode = 20
        versionName = "1.10.3"
    }

    ndkVersion = "26.3.11579264"
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    sourceSets.getByName("main").java.srcDir("src/main/vendor/SDL/android-project/app/src/main/java")

    val signingPath = System.getenv("ANDROID_KEYSTORE_PATH")
    val signingPassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
    val signingAlias = System.getenv("ANDROID_KEY_ALIAS")
    val signingKeyPassword = System.getenv("ANDROID_KEY_PASSWORD")
    val hasPersistentSigning = listOf(signingPath, signingPassword, signingAlias, signingKeyPassword).all { !it.isNullOrBlank() }

    if (System.getenv("CI") == "true" && !hasPersistentSigning) {
        throw GradleException("Persistent APK signing is required on CI.")
    }

    signingConfigs {
        if (hasPersistentSigning) {
            create("persistent") {
                storeFile = file(signingPath!!)
                storePassword = signingPassword
                keyAlias = signingAlias
                keyPassword = signingKeyPassword
                storeType = "PKCS12"
            }
        }
    }

    buildTypes {
        debug {
            if (hasPersistentSigning) signingConfig = signingConfigs.getByName("persistent")
        }
        release {
            isMinifyEnabled = false
            signingConfig = if (hasPersistentSigning) signingConfigs.getByName("persistent") else null
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        jniLibs {
            // Nécessaire pour que libproot.so soit extraite sur le disque
            // et puisse être exécutée.
            useLegacyPackaging = true
            keepDebugSymbols += setOf("**/libproot.so", "**/libproot-loader.so", "**/libtalloc.so", "**/libandroid-shmem.so")
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
    implementation("org.apache.commons:commons-compress:1.26.0")
    implementation("org.tukaani:xz:1.9")
}
