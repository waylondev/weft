package dev.waylon.weft.core.analytics

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import java.io.File
import java.util.UUID

/**
 * 本机使用记录的唯一对外入口（门面）。
 *
 * 设计红线：
 * 1. **纯本地**：本模块没有任何网络代码或网络权限，事件只写应用私有目录；
 * 2. **业务零埋点**：业务 ViewModel / Repository / Composable 不调用本类。采集来自三处统一挂载：
 *    - [Application.ActivityLifecycleCallbacks]：前后台切换与会话时长；
 *    - 导航目的地监听：统一的屏幕浏览（app 层在 NavController 上挂一个监听转进来）；
 *    - app 层只读订阅本地统一层（WeftStore 的 history/favorites/settings）做 diff；
 * 3. **可关 / 可导出 / 可清空**：见 [setEnabled]、[exportJson]、[clear]，设置页有独立入口。
 *
 * 未来 AI 个性化直接读 events.jsonl 或 [recent] 即可，无需再改动采集端。
 */
object WeftAnalytics {

    const val TYPE_APP_OPEN = "app_open"
    const val TYPE_APP_BACKGROUND = "app_background"
    const val TYPE_SCREEN_VIEW = "screen_view"

    @Volatile
    private var store: AnalyticsStore? = null

    @Volatile
    private var session: String = UUID.randomUUID().toString().take(8)

    /** 最近一次屏幕路由，作为后续事件的默认上下文（由导航监听更新）。 */
    @Volatile
    var currentScreen: String = ""
        private set

    private var startedCount = 0
    private var foregroundSince = 0L
    private var installed = false

    /** 在 Application.onCreate 中调用一次；幂等。 */
    fun init(context: Context) {
        if (installed) return
        synchronized(this) {
            if (installed) return
            val app = context.applicationContext as? Application ?: return
            val created = AnalyticsStore(app)
            store = created
            app.registerActivityLifecycleCallbacks(lifecycleCallbacks)
            installed = true
        }
    }

    /** 统计快照类型，对外统一从门面引用。 */
    typealias Stats = AnalyticsStore.Stats

    val isEnabled: Boolean
        get() = store?.enabled ?: true

    fun setEnabled(value: Boolean) {
        store?.enabled = value
    }

    /**
     * 统一屏幕浏览。app 层把 Navigation 的当前路由模板与参数转成字符串后调用，
     * 不需要在每个页面的 Composable 里手动埋点。
     */
    fun onScreen(route: String, args: Map<String, String> = emptyMap()) {
        if (route.isBlank()) return
        currentScreen = route
        track(TYPE_SCREEN_VIEW, args + ("screen" to route), screen = route)
    }

    /**
     * 通用事件。仅由 app 层的只读桥接器（AnalyticsBridge）调用；
     * 业务代码不要直接调用，以免重新退化成散点埋点。
     */
    fun track(
        type: String,
        props: Map<String, String> = emptyMap(),
        screen: String = "",
    ) {
        val current = store ?: return
        if (!current.enabled) return
        current.append(
            AnalyticsEvent(
                ts = System.currentTimeMillis(),
                session = session,
                type = type,
                screen = screen.ifEmpty { currentScreen },
                props = props.filterValues { it.isNotEmpty() },
            ),
        )
    }

    fun stats(): AnalyticsStore.Stats =
        store?.stats() ?: AnalyticsStore.Stats(0, 0, 0L, 0L, 0L)

    fun recent(limit: Int = 30): List<AnalyticsEvent> = store?.recent(limit).orEmpty()

    fun exportJson(): File? = store?.exportJson()

    fun clear() {
        store?.clear()
    }

    private val lifecycleCallbacks = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: Activity) {
            startedCount++
            if (startedCount == 1) {
                foregroundSince = System.currentTimeMillis()
                track(TYPE_APP_OPEN)
            }
        }

        override fun onActivityStopped(activity: Activity) {
            startedCount = (startedCount - 1).coerceAtLeast(0)
            if (startedCount == 0) {
                val sessionMs =
                    if (foregroundSince > 0) System.currentTimeMillis() - foregroundSince else 0L
                track(TYPE_APP_BACKGROUND, mapOf("sessionMs" to sessionMs.toString()))
                foregroundSince = 0
                // 下一次前台是一个新会话，便于画像按使用时段聚合。
                session = UUID.randomUUID().toString().take(8)
            }
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }
}
