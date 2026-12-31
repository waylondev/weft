// 独立的本机使用记录 / 画像采集模块。
//
// 红线：不依赖任何业务模块（model/store/provider），也不含网络代码；
// 采集靠「生命周期 + 导航监听 + app 层只读订阅本地统一层」，业务代码零埋点。
// 纯 Android 框架实现（org.json / java.io / SharedPreferences），不引入 Compose 与三方库。
// 当前 AGP 9 工具链内置 Kotlin，只需 com.android.library 即可编译 .kt。
plugins {
    id("com.android.library")
}

android {
    namespace = "dev.waylon.weft.core.analytics"
    compileSdk = 37
    compileSdkMinor = 1
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}
