package com.saltbridge.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 启用时主动查询播放状态的语义：宿主不重放启用前的回调，
 * 所以要用查询补上未知值；但查询结果可能已经过期，绝不能覆盖回调给出的结论。
 */
class PlaybackSeedTest {

    private val clock = FakeClock()
    private val scheduler = FakeScheduler(clock)
    private val engine = StateEngine("inst-1", clock, scheduler)

    @Test
    fun `seed fills unknown isPlaying`() {
        assertNull(engine.snapshot().playback.isPlaying)

        engine.onIsPlayingSeeded(true)

        assertEquals(true, engine.snapshot().playback.isPlaying)
    }

    @Test
    fun `seed does not overwrite callback result`() {
        engine.onIsPlayingChanged(false)

        engine.onIsPlayingSeeded(true)

        assertEquals(false, engine.snapshot().playback.isPlaying)
    }
}
