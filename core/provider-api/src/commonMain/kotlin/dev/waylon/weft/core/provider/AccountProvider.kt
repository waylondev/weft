package dev.waylon.weft.core.provider

/**
 * 登录能力：宿主只认这个接口，不认任何具体源。
 *
 * 为什么要在 core 里定义：登录态（扫码、凭证落盘、昵称头像）本来散在宿主里，
 * 加一个有账号的源就要改宿主三四个文件——"薄宿主、加源不改宿主"就落不了地。
 * 这里只描述**动作**与**中立的数据**，具体怎么跟上游说话是源自己的事。
 *
 * 凭证由宿主保管（[WeftStore]），源只在自己内部用它；这是刻意的：
 * 源不应该有自己的磁盘，否则删掉源就会留下一份没人管的 cookie。
 */
interface AccountProvider {

    /** 源 id，与 [VideoProvider.id] 同值：宿主用它决定凭证存在哪一格。 */
    val id: String

    /**
     * 登录页底部的能力 / 限制说明（能同步哪些云端内容、画质与会员边界等）。
     * 只有源自己最清楚能力边界；不提供时宿主用中立通用文案，不替它承诺功能。
     */
    val loginHint: String? get() = null

    data class User(val id: String, val name: String, val avatarUrl: String?)

    /** 一张待扫的二维码：内容直接交给界面渲染，key 只回传给 [qrPoll]。 */
    data class QrTicket(val content: String, val key: String)

    /** 扫码进度。各源的错误码不同，这里只保留"界面需要区分的四种结局 + 原样带出的未知码"。 */
    sealed interface QrState {
        data object Waiting : QrState
        data object Scanned : QrState
        data object Expired : QrState

        /** 成功。[session] 是交给宿主落盘的凭证。 */
        data class Confirmed(val session: String) : QrState

        /**
         * 上游确认了，但凭证没带回来。
         *
         * 这不是"过期"：手机上确实点了确认，只是凭证没到手。单独一态，
         * 界面才能说"再扫一次"，而不是骗用户说二维码过期了。
         */
        data object ConfirmedWithoutSession : QrState

        data class Unknown(val code: Int) : QrState
    }

    /** 用一个已保存的凭证恢复登录态。 */
    fun restoreSession(session: String)

    fun clearSession()

    /** 当前登录的人；没登录或接口失败都返回 null（少个头像不该算错误）。 */
    suspend fun me(): User?

    suspend fun qrTicket(): QrTicket

    suspend fun qrPoll(key: String): QrState

    /**
     * 源内部换掉了凭证（例如 csrf 被补全）：宿主负责落盘，否则下次冷启动又用回旧的。
     */
    fun onSessionRefreshed(block: (String) -> Unit)
}
