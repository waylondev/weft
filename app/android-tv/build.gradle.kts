import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// 发布签名：口令优先读 keystore/keystore.properties（.gitignore 已排除），其次读 -P 参数。
// 两者都没有就不签，退回 debug 签名让任何人 clone 都能构建，绝不把口令写进仓库。
val keystoreProps = Properties().apply {
    val file = rootProject.file("keystore/keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

fun secret(name: String): String =
    (findProperty(name) as String?) ?: keystoreProps.getProperty(name) ?: ""

val releaseKeystore = rootProject.file("keystore/weft-release.jks")

android {
    namespace = "dev.waylon.weft.tv"
    compileSdk = 37
    compileSdkMinor = 1

    // 单测里给 android.jar 一个最小可用形态：否则 media3 构造 PlaybackException 时
    // 碰到 SystemClock.elapsedRealtime 未 mock 直接抛 RuntimeException，
    // 让纯逻辑映射测试完全测不了
    testOptions {
        unitTests {
            // 纯逻辑单测不碰 Android 框架，缺实现时返回默认值而不是抛异常
            isReturnDefaultValues = true
            // 截图测试（Robolectric）要读 res/ 与 theme
            isIncludeAndroidResources = true
        }
    }

    defaultConfig {
        applicationId = "dev.waylon.weft.tv"
        minSdk = 26
        targetSdk = 37
        versionCode = 372
        versionName = "0.64.55"
    }

    // 签名口令可用 -PweftStorePassword=... 覆盖；keystore 不入库（会泄漏更新签名），
    // 仓库里没有 keystore 时退回 debug 签名，保证任何人 clone 都能构建。
    signingConfigs {
        create("release") {
            if (releaseKeystore.exists() && secret("weftStorePassword").isNotEmpty()) {
                storeFile = releaseKeystore
                storePassword = secret("weftStorePassword")
                keyAlias = secret("weftKeyAlias").ifEmpty { "weft" }
                keyPassword = secret("weftKeyPassword")
                // 产品级分发：v2 + v3 都开。只开 v2 时拿不到密钥轮换/签名证明，
                // 部分商店与 Play 上传校验也会挑刺；v4 是增量安装用的，分发非必需。
                enableV2Signing = true
                enableV3Signing = true
                enableV4Signing = false
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            // 本机云主机只有 4G 内存，R8 全量收缩要 6 分钟以上、会被工具的超时杀掉；
            // 真机验收用 -PweftFastRelease=true 跳过收缩，正式包仍由 CI 按下面的配置产出。
            val fastRelease = (findProperty("weftFastRelease") as String?)?.toBoolean() == true
            isMinifyEnabled = !fastRelease
            isShrinkResources = !fastRelease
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

// 基于 Robolectric 的 JVM 渲染测试（HomeScreenshotTest 截图、StateHostErrorTest 状态页断言）
// 首次运行要经 MavenArtifactFetcher 下载 android-all 运行时；CI runner 无该缓存、网络不稳时会在
// “类初始化”阶段失败——方法体内的 assumeTrue(WEFT_SCREENSHOT=1) 拦不住 Robolectric runner 的创建
// 与下载。它们本就只在本地显式开启时运行，因此未设 WEFT_SCREENSHOT=1 时在测试类加载前直接排除，
// 让 CI 门禁不依赖外网下载；本地
// `WEFT_SCREENSHOT=1 ./gradlew :app:android-tv:testDebugUnitTest --tests "*StateHostErrorTest*"` 照常。
val robolectricUiEnabled = System.getenv("WEFT_SCREENSHOT") == "1"
tasks.withType<Test>().configureEach {
    if (!robolectricUiEnabled) {
        exclude("**/HomeScreenshotTest.class")
        exclude("**/StateHostErrorTest.class")
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

// 单测统一使用 kotlinx-coroutines-test 的实验性测试调度 API（setMain/resetMain、
// advanceUntilIdle 等）；逐类 @OptIn 重复且容易漏，这里只对单元测试编译源集放开，
// main 源集仍要求实验 API 显式 opt-in。
tasks.withType(org.jetbrains.kotlin.gradle.tasks.KotlinCompile::class.java)
    .matching { it.name.contains("UnitTest", ignoreCase = true) }
    .configureEach {
        compilerOptions.optIn.add("kotlinx.coroutines.ExperimentalCoroutinesApi")
    }

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:provider-api"))
    implementation(project(":core:network"))
    implementation(project(":core:store"))
    implementation(project(":core:playback-api"))
    implementation(project(":core:ai-api"))
    // 独立的本机使用记录/画像模块：仅本地、无网络，业务代码不直接埋点。
    implementation(project(":core:analytics"))
    implementation(project(":ai:openai"))
    implementation(project(":provider:demo"))
    implementation(project(":provider:archive"))
    implementation(project(":provider:acfun"))
    implementation(project(":provider:playlist"))
    implementation(project(":provider:bilibili"))
    implementation(project(":provider:peertube"))
    implementation(project(":provider:subscription"))
    implementation(project(":ui:design-tokens"))
    // 二维码编码：纯 Java 无 Android 依赖，只为把登录 URL 画成码
    implementation(libs.zxing.core)
    implementation(project(":ui:tv-components"))

    testImplementation(libs.kotlin.test)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    // 界面截图测试：Robolectric 在 JVM 上把真实 Compose 控件画成 PNG（只在 WEFT_SCREENSHOT=1 时跑）
    testImplementation(libs.robolectric)
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.androidx.test.junit)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    // 截图测试要有个宿主 Activity：ui-test-manifest 提供它（仅 debug 变体）
    debugImplementation(libs.compose.ui.test.manifest)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)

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

// 发布签名防呆：本机存在正式 keystore 时，assembleRelease 成功后强制校验 APK 证书指纹，
// 防止 keystore/口令缺失时静默回退 debug 签名、却被当成发布包分发。
// CI 没有 keystore（release 回退 debug 仅用于上传测试产物），此时不挂载该检查、不阻断流水线；
// CI 侧的 apksigner 签名有效性校验见 .github/workflows/ci.yml。
val expectedReleaseCertSha256 =
    "6ad192df4ac074c93f52c0fbe22376eca2a85bc07e0a447d87633da062e63f48"

if (releaseKeystore.exists()) {
    // AGP 9 移除了 android.sdkDirectory，这里直接从环境变量 / local.properties 定位 SDK，
    // 避免依赖具体 AGP API；CI 走 ANDROID_HOME，本机走 local.properties 的 sdk.dir。
    fun resolveAndroidSdkDir(): File? {
        listOf("ANDROID_HOME", "ANDROID_SDK_ROOT").forEach { name ->
            System.getenv(name)?.takeIf { it.isNotBlank() }?.let { return File(it) }
        }
        val localProps = rootProject.file("local.properties")
        if (localProps.exists()) {
            val props = Properties()
            localProps.inputStream().use { props.load(it) }
            props.getProperty("sdk.dir")?.takeIf { it.isNotBlank() }?.let { return File(it) }
        }
        listOf(
            "/home/user/toolchain/android-sdk",
            "/home/user/Android/Sdk",
            "${System.getProperty("user.home")}/Android/Sdk",
        ).forEach { path ->
            File(path).takeIf { it.exists() }?.let { return it }
        }
        return null
    }

    fun resolveApksigner(sdkDir: File): File? {
        val exe = if (System.getProperty("os.name").lowercase().contains("win")) {
            "apksigner.bat"
        } else {
            "apksigner"
        }
        val buildTools = File(sdkDir, "build-tools")
        return buildTools.listFiles()
            ?.filter { it.isDirectory && File(it, exe).exists() }
            ?.maxByOrNull { it.name }
            ?.let { File(it, exe) }
    }

    fun verifyReleaseSignature() {
        val sdkDir = resolveAndroidSdkDir()
            ?: error("未找到 Android SDK（ANDROID_HOME / local.properties sdk.dir），无法校验 release 签名")
        val apksigner = resolveApksigner(sdkDir)
            ?: error("未找到 apksigner（$sdkDir/build-tools/*/），请安装 Android SDK build-tools")
        val apkDir = layout.buildDirectory.dir("outputs/apk/release").get().asFile
        val apks = apkDir.listFiles { f ->
            f.isFile && f.extension.equals("apk", ignoreCase = true) &&
                !f.name.contains("unsigned", ignoreCase = true)
        }?.sortedBy { it.name }.orEmpty()
        require(apks.isNotEmpty()) { "未在 ${apkDir.absolutePath} 找到 release APK" }

        apks.forEach { apk ->
            val process = ProcessBuilder(
                apksigner.absolutePath, "verify", "--print-certs", apk.absolutePath,
            ).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            if (exit != 0) {
                error("apksigner verify 失败（exit=$exit）：\n$output")
            }
            val digest = Regex("SHA-256 digest:\\s*([0-9a-fA-F:]+)")
                .find(output)?.groupValues?.get(1)?.replace(":", "")?.lowercase()
            require(digest == expectedReleaseCertSha256) {
                "release APK ${apk.name} 的签名证书不是正式指纹。\n" +
                    "  实际：$digest\n  期望：$expectedReleaseCertSha256\n" +
                    "若为 debug 回退包，说明 keystore/口令未生效，禁止作为发布包。\n$output"
            }
            logger.lifecycle("✅ verifyReleaseSignature: ${apk.name} 正式证书指纹匹配 $digest")
        }
    }

    tasks.matching { it.name == "assembleRelease" }.configureEach {
        doLast { verifyReleaseSignature() }
    }
}
