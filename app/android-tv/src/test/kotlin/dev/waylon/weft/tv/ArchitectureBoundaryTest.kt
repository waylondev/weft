package dev.waylon.weft.tv

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 架构边界的可执行门禁（对应 AGENTS.md §4.1、docs/product-principles.md 第 5 节）。
 *
 * 零三方依赖：从仓库根扫描 `src` 下的 `.kt` import，把依赖方向变成测试。
 * - `core/…`（登记例外 `core:analytics`）必须纯 Kotlin：不碰 android/androidx，也不依赖上层 tv/ui/provider/ai。
 * - `provider/…`、`ai/…` 不得依赖 android/androidx、app(tv)、ui，也不得直接依赖 `core:analytics`
 *   （本机使用记录只能由根导航旁路订阅，业务代码零埋点）。
 * - `ui/…` 不得反向依赖 app(tv)、provider、ai。
 * - `app/android-tv` 是组合根，不设限制。
 *
 * 新增平台能力（如 Keystore）应走独立 `platform/…` 模块，而不是再给 `core` 开口子。
 */
class ArchitectureBoundaryTest {

    private val root: File = generateSequence(File("").absoluteFile) { it.parentFile }
        .first { File(it, "settings.gradle.kts").isFile }

    private val sourceFiles: List<File> = root.walkTopDown()
        .filter { it.isFile && it.extension == "kt" }
        .filterNot { f ->
            val p = f.invariantSeparatorsPath
            "/build/" in p || "/.gradle/" in p || "/.git/" in p
        }
        .toList()

    private val moduleRegex = Regex("""/(core|provider|ai|ui|app)/([^/]+)/src/""")
    private val importRegex = Regex("""^\s*import\s+([\w.*]+)""", RegexOption.MULTILINE)

    /** 返回某个模块中违规的 import 列表；规则集中在此，便于单测自检。 */
    internal fun violations(group: String, module: String, imports: List<String>): List<String> {
        val result = mutableListOf<String>()
        for (imp in imports) {
            val android = imp.startsWith("android.") || imp.startsWith("androidx.")
            val upperTv = imp.startsWith("dev.waylon.weft.tv.")
            val upperUi = imp.startsWith("dev.waylon.weft.ui.")
            val upperProvider = imp.startsWith("dev.waylon.weft.provider.")
            val upperAi = imp.startsWith("dev.waylon.weft.ai.")
            val analytics = imp.startsWith("dev.waylon.weft.core.analytics.")
            when (group) {
                "core" -> if (module != "analytics" &&
                    (android || upperTv || upperUi || upperProvider || upperAi)
                ) {
                    result += imp
                }
                "provider", "ai" -> if (android || upperTv || upperUi || analytics) {
                    result += imp
                }
                "ui" -> if (upperTv || upperProvider || upperAi) {
                    result += imp
                }
            }
        }
        return result
    }

    @Test
    fun repositoryHasSourceToScan() {
        // 防止工作目录/根目录解析失败导致“零违规”假通过。
        assertTrue("未扫描到 Kotlin 源码，root=$root", sourceFiles.size > 100)
    }

    @Test
    fun dependencyDirectionIsClean() {
        val problems = mutableListOf<String>()
        sourceFiles.forEach { file ->
            val match = moduleRegex.find(file.invariantSeparatorsPath) ?: return@forEach
            val (group, module) = match.destructured
            val imports = importRegex.findAll(file.readText()).map { it.groupValues[1] }.toList()
            violations(group, module, imports).forEach { imp ->
                problems += "${file.relativeTo(root).invariantSeparatorsPath}: $imp"
            }
        }
        assertTrue(
            "发现架构边界违规（请按 AGENTS.md §4.1 调整依赖，或在该节登记例外）：\n" +
                problems.joinToString("\n"),
            problems.isEmpty(),
        )
    }

    @Test
    fun rulesCatchTypicalViolationsAndAllowLegalDependencies() {
        // 典型违规必须被抓到。
        assertTrue(
            violations("core", "store", listOf(
                "androidx.compose.ui.Modifier",
                "dev.waylon.weft.tv.MainActivity",
                "dev.waylon.weft.ui.tokens.WeftColors",
            )).size == 3,
        )
        assertTrue(
            violations("provider", "bilibili", listOf(
                "android.content.Context",
                "dev.waylon.weft.ui.tv.Cards",
                "dev.waylon.weft.core.analytics.AnalyticsStore",
            )).size == 3,
        )
        assertTrue(
            violations("ui", "tv-components", listOf(
                "dev.waylon.weft.tv.MainActivity",
                "dev.waylon.weft.provider.bilibili.BiliProvider",
            )).size == 2,
        )

        // 合规依赖不应误报。
        assertTrue(violations("core", "store", listOf(
            "dev.waylon.weft.core.model.MediaId",
            "okio.Path",
        )).isEmpty())
        assertTrue(violations("provider", "bilibili", listOf(
            "dev.waylon.weft.core.provider-api.VideoProvider",
            "kotlinx.serialization.json.Json",
        )).isEmpty())
        assertTrue(violations("ui", "tv-components", listOf(
            "androidx.compose.foundation.layout.Row",
            "dev.waylon.weft.core.model.FeedSection",
        )).isEmpty())

        // core:analytics 是登记在案的唯一 android 例外。
        assertTrue(violations("core", "analytics", listOf("android.content.Context")).isEmpty())
    }
}
