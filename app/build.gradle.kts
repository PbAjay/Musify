import java.util.zip.ZipFile

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.ajayrajesh.musify"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.ajayrajesh.musify"
        minSdk = 26
        targetSdk = 35
        versionCode = 60
        versionName = "1.6.2"

        vectorDrawables {
            useSupportLibrary = true
        }

        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    signingConfigs {
        create("release") {
            val ksFile = file("musify-release.jks")
            if (ksFile.exists()) {
                storeFile = ksFile
                storePassword = System.getenv("MUSIFY_KEYSTORE_PASSWORD")?.trim()
                keyAlias = System.getenv("MUSIFY_KEY_ALIAS")?.trim()?.takeIf { it.isNotBlank() } ?: "musify"
                keyPassword = System.getenv("MUSIFY_KEY_PASSWORD")
                    ?.trim()
                    ?.takeIf { it.isNotBlank() }
                    ?: System.getenv("MUSIFY_KEYSTORE_PASSWORD")?.trim()
            }
        }
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = false
        warningsAsErrors = false
        disable += setOf(
            "MissingTranslation",
            "ExtraTranslation",
            "UnusedResources",
            "IconLauncherShape",
            "IconDipSize",
            "VectorPath",
            "GradleDependency",
            "NewerVersionAvailable",
            "OldTargetApi"
        )
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            val ksFile = file("musify-release.jks")
            if (ksFile.exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/DEPENDENCIES"
        }
    }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")

    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-session:1.5.1")
    implementation("androidx.media3:media3-common:1.5.1")

    implementation("com.github.teamnewpipe:NewPipeExtractor:v0.27.1")

    // Genuine on-device LiteRT runtime (Option A: ready for verified .tflite audio restoration models)
    implementation("com.google.ai.edge.litert:litert:1.0.1")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.code.gson:gson:2.11.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    testImplementation("junit:junit:4.13.2")
}

// Clean-room APK Size & Dependency Audit task (zero third-party Gradle plugins required)
tasks.register("auditApkSize") {
    group = "verification"
    description = "Prints a category breakdown (DEX, native libs, resources, assets) for built APKs."
    doLast {
        val apkDir = layout.buildDirectory.dir("outputs/apk").get().asFile
        val apks = apkDir.walkTopDown().filter { it.isFile && it.extension.equals("apk", ignoreCase = true) }.toList()
        if (apks.isEmpty()) {
            println("[Musify APK Audit] No APK files found under ${apkDir.absolutePath}. Run assembleDebug or assembleRelease first.")
            return@doLast
        }
        for (apk in apks) {
            val buckets = linkedMapOf<String, Long>(
                "DEX (Code)" to 0L,
                "Native Libs (.so)" to 0L,
                "Resources (res/)" to 0L,
                "Assets (assets/)" to 0L,
                "Other / Meta" to 0L
            )
            val largest = mutableListOf<Pair<String, Long>>()
            ZipFile(apk).use { zf ->
                val entries = zf.entries()
                while (entries.hasMoreElements()) {
                    val e = entries.nextElement()
                    if (e.isDirectory) continue
                    val sz: Long = if (e.compressedSize >= 0L) e.compressedSize else e.size
                    largest.add(e.name to sz)
                    val key = when {
                        e.name.endsWith(".dex") -> "DEX (Code)"
                        e.name.startsWith("lib/") -> "Native Libs (.so)"
                        e.name.startsWith("res/") || e.name == "resources.arsc" -> "Resources (res/)"
                        e.name.startsWith("assets/") -> "Assets (assets/)"
                        else -> "Other / Meta"
                    }
                    buckets[key] = (buckets[key] ?: 0L) + sz
                }
            }
            val totalMb = apk.length().toDouble() / (1024.0 * 1024.0)
            println("=== Musify APK Size Audit: ${apk.name} (%.2f MB) ===".format(totalMb))
            for ((cat, bytes) in buckets) {
                println("  %-20s : %7.2f MB".format(cat, bytes.toDouble() / (1024.0 * 1024.0)))
            }
            println("  Top 8 largest compressed entries:")
            largest.sortedByDescending { it.second }.take(8).forEach { (name, bytes) ->
                println("    %7.1f KB  %s".format(bytes.toDouble() / 1024.0, name))
            }
        }
    }
}
