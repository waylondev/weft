package dev.waylon.weft.tv.player

import androidx.media3.common.PlaybackException
import dev.waylon.weft.core.playback.PlaybackFailure
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 解码器/网络抛出的错误码到产品语义的映射。
 *
 * 这层映射决定给用户看什么提示、能不能换源重试，写错了用户只会看到「播放失败」四个字、
 * 或者更糟：把编码不支持的片源当成网络问题反复重试。所以每种错误码都钉死一个断言。
 */
class PlaybackFailureMappingTest {

    private fun failureOf(errorCode: Int): PlaybackFailure =
        PlaybackException("boom", null, errorCode).toPlaybackFailure()

    @Test
    fun `decoder errors map to codec unsupported`() {
        assertEquals(PlaybackFailure.CODEC_UNSUPPORTED, failureOf(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED))
        assertEquals(PlaybackFailure.CODEC_UNSUPPORTED, failureOf(PlaybackException.ERROR_CODE_DECODING_FAILED))
        assertEquals(
            PlaybackFailure.CODEC_UNSUPPORTED,
            failureOf(PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED),
        )
    }

    @Test
    fun `network errors map to network`() {
        assertEquals(
            PlaybackFailure.NETWORK,
            failureOf(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED),
        )
        assertEquals(
            PlaybackFailure.NETWORK,
            failureOf(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT),
        )
        assertEquals(PlaybackFailure.NETWORK, failureOf(PlaybackException.ERROR_CODE_TIMEOUT))
    }

    @Test
    fun `http errors map to client error`() {
        assertEquals(
            PlaybackFailure.HTTP_CLIENT_ERROR,
            failureOf(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS),
        )
        assertEquals(
            PlaybackFailure.HTTP_CLIENT_ERROR,
            failureOf(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND),
        )
    }

    @Test
    fun `container errors map to source unsupported`() {
        assertEquals(
            PlaybackFailure.SOURCE_UNSUPPORTED,
            failureOf(PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED),
        )
        assertEquals(
            PlaybackFailure.SOURCE_UNSUPPORTED,
            failureOf(PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED),
        )
    }

    @Test
    fun `unknown code stays unknown`() {
        assertEquals(PlaybackFailure.UNKNOWN, failureOf(PlaybackException.ERROR_CODE_UNSPECIFIED))
    }
}
