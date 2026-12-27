import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application") version "8.13.2"
    id("org.jetbrains.kotlin.android") version "2.2.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.21"
}

// 与旧 build.ps1 隔离，避免手动构建清空 Gradle 产物。
layout.buildDirectory.set(file("gradle-build"))

val originalManifest = file("AndroidManifest.xml")
val manifestText = originalManifest.readText()
val appVersionCode = Regex("""android:versionCode="(\d+)"""").find(manifestText)?.groupValues?.get(1)?.toInt() ?: 131
val appVersionName = Regex("""android:versionName="([^"]+)"""").find(manifestText)?.groupValues?.get(1) ?: "2.0.58"

// AGP 8 不允许在源 Manifest 中写 package/version*；旧手动构建仍继续使用原文件。
val filteredManifest = layout.buildDirectory.file("generated/filtered-manifest/AndroidManifest.xml").get().asFile
filteredManifest.parentFile.mkdirs()
filteredManifest.writeText(
    manifestText
        .replace(Regex("""\s*package="[^"]+""""), "")
        .replace(Regex("""\s*android:versionCode="[^"]+""""), "")
        .replace(Regex("""\s*android:versionName="[^"]+""""), "")
)

android {
    namespace = "com.hanxing.mifit"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.hanxing.mifit"
        minSdk = 26
        targetSdk = 34
        versionCode = appVersionCode
        versionName = appVersionName
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    sourceSets {
        getByName("main") {
            manifest.srcFile(filteredManifest)
            java.srcDirs("src")
            res.srcDirs("res")
            assets.srcDirs("assets")
            jniLibs.srcDirs("jniLibs")
        }
    }

    signingConfigs {
        create("mifit") {
            // 2.1.0 起切回 1.9.11 同款旧签名（工程内 debug.keystore，alias=mfit），
            // 让 GitHub 老用户可直接覆盖升级；正式库 mifit-release.jks 保留备用。
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "mfit"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("mifit")
            isMinifyEnabled = false
        }
        release {
            signingConfig = signingConfigs.getByName("mifit")
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    buildFeatures {
        compose = true
        buildConfig = false
    }

    packaging {
        resources {
            excludes += setOf(
                "/META-INF/AL2.0",
                "/META-INF/LGPL2.1",
                "/META-INF/DEPENDENCIES"
            )
        }
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
    }
}

dependencies {
    implementation("androidx.core:core:1.13.0")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.compose.ui:ui:1.9.4")
    implementation("androidx.compose.foundation:foundation:1.9.4")
    implementation("io.github.kyant0:backdrop:1.0.0")
}
