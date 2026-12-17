plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "dev.waylon.weft.tv"
    compileSdk = 37
    compileSdkMinor = 1

    defaultConfig {
        applicationId = "dev.waylon.weft.tv"
        minSdk = 26
        targetSdk = 37
        versionCode = 27
        versionName = "0.12.0"
    }

    // 签名口令可用 -PweftStorePassword=... 覆盖；keystore 不入库（会泄漏更新签名），
    // 仓库里没有 keystore 时退回 debug 签名，保证任何人 clone 都能构建。
    val releaseKeystore = rootProject.file("keystore/weft-release.jks")

    signingConfigs {
        create("release") {
            if (releaseKeystore.exists()) {
                storeFile = releaseKeystore
                storePassword = (findProperty("weftStorePassword") as String?) ?: "weftweft"
                keyAlias = (findProperty("weftKeyAlias") as String?) ?: "weft"
                keyPassword = (findProperty("weftKeyPassword") as String?) ?: "weftweft"
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (releaseKeystore.exists()) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/DEPENDENCIES")
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:provider-api"))
    implementation(project(":core:network"))
    implementation(project(":core:store"))
    implementation(project(":core:playback-api"))
    implementation(project(":provider:demo"))
    implementation(project(":provider:archive"))
    implementation(project(":provider:playlist"))
    implementation(project(":provider:bilibili"))
    implementation(project(":provider:peertube"))
    implementation(project(":ui:design-tokens"))
    // 二维码编码：纯 Java 无 Android 依赖，只为把登录 URL 画成码
    implementation("com.google.zxing:core:3.5.3")
    implementation(project(":ui:tv-components"))

    testImplementation(libs.kotlin.test)
    testImplementation(libs.junit)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.exoplayer.dash)
    implementation(libs.media3.ui)
    implementation(libs.media3.datasource.okhttp)

    implementation(libs.koin.android)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kermit)
}
