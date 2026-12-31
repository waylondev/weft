pluginManagement {
    repositories {
        maven { url = uri("https://maven.aliyun.com/repository/gradle-plugin") }
        maven { url = uri("https://maven.aliyun.com/repository/public") }
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    // 环境里存在全局 init 脚本注入仓库，这里以 settings 为准，保证 CI 与本机一致。
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven { url = uri("https://maven.aliyun.com/repository/public") }
        maven { url = uri("https://maven.aliyun.com/repository/central") }
        google()
        mavenCentral()
    }
}

rootProject.name = "weft"

include(
    ":core:model",
    ":core:provider-api",
    ":core:network",
    ":core:store",
    ":core:playback-api",
    ":core:ai-api",
    ":core:analytics",
    ":provider:demo",
    ":provider:archive",
    ":provider:acfun",
    ":provider:playlist",
    ":provider:bilibili",
    ":provider:peertube",
    ":provider:subscription",
    ":ai:openai",
    ":ui:design-tokens",
    ":ui:tv-components",
    ":app:android-tv",
)
