package dev.waylon.weft.tv

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 「公共流程禁止按具体视频源 id 写条件分支」的可执行门禁（对应 AGENTS.md §4.1）。
 *
 * [ArchitectureBoundaryTest] 已经保证 ui / core 不能 import 任何 provider 实现模块；
 * 本测试再堵住"不 import、直接写裸源 id 字符串做 if / when"的口子：公共层一旦出现
 * `if (providerId == "bili")`、`when (id) { "acfun" -> ... }` 这类源专属分支就失败。
 * 新源差异只能走「能力声明 + 可选 Provider 接口 + 标准分页游标」，而不是在公共流程里
 * 为某个源加 if/when。
 *
 * 允许集中出现源 id 分支的只有装配 / 品牌外观这类"按源配置"的唯一合法落点，见
 * [allowedPathFragments]。出厂默认集合（setOf）、文案 map（`"bili" to "..."`）、
 * 路由默认值（`MediaId("bili", ...)`）、函数参数等不是条件分支，不会被命中。
 */
class ProviderBranchGuardTest {

    private val root: File = generateSequence(File("").absoluteFile) { it.parentFile }
        .first { File(it, "settings.gradle.kts").isFile }

    private val knownIds = listOf(
        "bili", "acfun", "peertube", "archive", "playlist", "subscription", "demo",
    )

    /** 相对路径以这些片段结尾的文件允许源 id 分支（组合根装配 / 品牌外观表）。 */
    private val allowedPathFragments = listOf(
        "di/AppModule.kt",
        "ui/SourceBrand.kt",
    )

    // 比较：`== "x"`、`"x" ==`、`!= "x"`；when 分支：`"x" ->`。
    private val idAlternation = knownIds.joinToString("|")
    private val branchRegex = Regex(
        """(==|!=)\s*"($idAlternation)"|""".trimIndent() +
            """"($idAlternation)"\s*(==|!=)|"($idAlternation)"\s*->""",
    )

    /** 返回某文件中命中的源专属条件分支（含行号与原文）；白名单文件直接放行。 */
    internal fun violations(relativePath: String, code: String): List<String> {
        val normalized = relativePath.replace('\\', '/')
        if (allowedPathFragments.any { normalized.endsWith(it) }) return emptyList()
        return code.lineSequence().withIndex()
            .filter { branchRegex.containsMatchIn(it.value) }
            .map { "${relativePath}:${it.index + 1}: ${it.value.trim()}" }
            .toList()
    }

    @Test
    fun publicLayerHasNoProviderSpecificBranches() {
        val files = root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filterNot { f ->
                val p = f.invariantSeparatorsPath
                "/build/" in p || "/.gradle/" in p || "/.git/" in p ||
                    "/src/test/" in p || "/src/commonTest/" in p || "/src/androidTest/" in p
            }
            // 只守公共流程：ui、core 与 app 组合根主代码；provider / ai 自身不受限。
            .filter { f ->
                val p = f.invariantSeparatorsPath
                "/ui/" in p || "/core/" in p || "/app/android-tv/src/main/" in p
            }
            .toList()

        assertTrue("未扫描到公共层 Kotlin 源码，root=$root", files.size > 50)

        val problems = files.flatMap { f ->
            violations(f.relativeTo(root).invariantSeparatorsPath, f.readText())
        }
        assertTrue(
            "公共层出现按具体视频源 id 的条件分支（AGENTS §4.1）。\n" +
                "差异请走能力声明 + 可选 Provider 接口；装配 / 外观等集中配置请放入白名单：\n" +
                problems.joinToString("\n"),
            problems.isEmpty(),
        )
    }

    @Test
    fun detectorCatchesBranchesAndAllowsConfiguration() {
        // 典型违规必须抓到。
        assertTrue(violations("app/x/ViewModel.kt", """if (providerId == "bili") { }""").size == 1)
        assertTrue(violations("ui/x/Screen.kt", """when (id) { "acfun" -> 1 }""").size == 1)
        assertTrue(violations("ui/x/Screen.kt", """if ("peertube" != id) return""").size == 1)

        // 合法形态：变量比较、集合 / 映射 / 构造 / 函数参数 / 变量默认值，都不是按源分支。
        assertTrue(violations("ui/x/Screen.kt", """if (providerId == otherId) { }""").isEmpty())
        assertTrue(
            violations("core/store/Entities.kt", """val d = setOf("bili", "acfun")""").isEmpty(),
        )
        assertTrue(violations("app/x/SourcesScreen.kt", """"bili" to "分区、搜索"""").isEmpty())
        assertTrue(violations("app/x/Routes.kt", """MediaId("bili", value)""").isEmpty())
        assertTrue(
            violations("app/x/SourcesViewModel.kt", """setProviderEnabled("playlist", true)""").isEmpty(),
        )
        assertTrue(
            violations("app/x/HomeOrdering.kt", """providerOf(section) == demoProvider""").isEmpty(),
        )

        // 白名单（品牌外观 when）放行。
        assertTrue(
            violations(
                "app/android-tv/src/main/kotlin/dev/waylon/weft/tv/ui/SourceBrand.kt",
                """when (id) { "bili" -> Color.Red }""",
            ).isEmpty(),
        )
    }
}
