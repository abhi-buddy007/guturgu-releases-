import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "com.homehub.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.homehub.app"
        minSdk = 23
        targetSdk = 35
        versionCode = (project.findProperty("vcode") as? String)?.toIntOrNull() ?: 68
        versionName = (project.findProperty("vname") as? String)?.takeIf { it.isNotBlank() } ?: "1.0.68"
        val isBundleTask = gradle.startParameter.taskNames.any { it.contains("bundle", ignoreCase = true) }
        val abiProp = project.findProperty("abi") as? String
        if (isBundleTask || !abiProp.isNullOrBlank()) {
            val targetAbis = when {
                abiProp.equals("all", ignoreCase = true) || (abiProp == null && isBundleTask) ->
                    listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
                else ->
                    abiProp!!.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            }
            ndk {
                abiFilters += targetAbis
            }
        }
    }

    val isBundleBuild = gradle.startParameter.taskNames.any { it.contains("bundle", ignoreCase = true) }
    val hasAbiProp = !(project.findProperty("abi") as? String).isNullOrBlank()
    splits {
        abi {
            isEnable = !isBundleBuild && !hasAbiProp
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = false // DO NOT generate universal APK
        }
    }

    signingConfigs {
        create("release") {
            val sf = keystoreProps.getProperty("storeFile")
            if (!sf.isNullOrBlank()) {
                storeFile = file(sf)
                storePassword = keystoreProps.getProperty("storePassword", "")
                keyAlias = keystoreProps.getProperty("keyAlias", "")
                keyPassword = keystoreProps.getProperty("keyPassword", "")
            }
        }
    }

    flavorDimensions += "device"
    productFlavors {
        create("phone") {
            dimension = "device"
            targetSdk = 35
        }
        create("samsung") {
            dimension = "device"
            applicationId = "com.guturgu.app"
            targetSdk = 35
        }
        create("tv") {
            dimension = "device"
            targetSdk = 34
        }
    }

    buildTypes {
        release {
            isDebuggable = false
            isMinifyEnabled = false
            isShrinkResources = false
            vcsInfo {
                include = false
            }
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-test"
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    // Ensure proper 16 KB page alignment for JNI libraries (Android 15+ / Play Store requirement).
    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
    }

    applicationVariants.all {
        val variant = this
        outputs.all {
            val output = this as com.android.build.gradle.internal.api.BaseVariantOutputImpl
            val abi = output.getFilter(com.android.build.OutputFile.ABI)
            val abiPart = if (!abi.isNullOrBlank()) "-$abi" else ""
            output.outputFileName = "guturgu-v${variant.versionName}-${variant.name}${abiPart}.apk"
        }
    }
}

dependencies {
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation("androidx.viewpager2:viewpager2:1.1.0")
    implementation("androidx.cardview:cardview:1.0.0")
    implementation("androidx.media3:media3-exoplayer:1.9.3")
    implementation("androidx.media3:media3-ui:1.9.3")
    implementation("androidx.media3:media3-exoplayer-hls:1.9.3")
    implementation("androidx.media3:media3-exoplayer-dash:1.9.3")
    implementation("androidx.media3:media3-transformer:1.9.3")
    implementation("androidx.media3:media3-effect:1.9.3")
    implementation("io.github.anilbeesetti:nextlib-media3ext:1.9.3-0.12.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("com.google.zxing:core:3.5.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
    implementation("com.google.android.gms:play-services-mlkit-subject-segmentation:16.0.0-beta1")
    implementation("com.github.chrisbanes:PhotoView:2.3.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    testImplementation("junit:junit:4.13.2")
}
