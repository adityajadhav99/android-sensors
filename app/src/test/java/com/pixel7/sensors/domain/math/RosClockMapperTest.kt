package com.pixel7.sensors.domain.math

import org.junit.Assert.assertEquals
import org.junit.Test

class RosClockMapperTest {

    @Test
    fun `anchored epoch mode preserves exact hardware monotonic dt without wall-clock jitter`() {
        val initialWallNs = 1_732_285_969_500_000_000L
        val initialBootNs = 12_345_000_000L
        val mapper = RosClockMapper(initialWallNs, initialBootNs)

        val t0 = mapper.mapHardwareTimestamp(initialBootNs, RosClockMode.EPOCH_ANCHORED)
        val t1 = mapper.mapHardwareTimestamp(initialBootNs + 20_000_000L, RosClockMode.EPOCH_ANCHORED) // +20 ms
        val t2 = mapper.mapHardwareTimestamp(initialBootNs + 600_000_000L, RosClockMode.EPOCH_ANCHORED) // +600 ms rollover

        assertEquals(1_732_285_969L, t0.sec)
        assertEquals(500_000_000L, t0.nanosec)

        assertEquals(1_732_285_969L, t1.sec)
        assertEquals(520_000_000L, t1.nanosec)

        assertEquals(1_732_285_970L, t2.sec)
        assertEquals(100_000_000L, t2.nanosec)
    }

    @Test
    fun `boot monotonic mode emits hardware boot clock directly`() {
        val mapper = RosClockMapper(1_732_285_969_000_000_000L, 1_000_000_000L)
        val stamp = mapper.mapHardwareTimestamp(42_123_456_789L, RosClockMode.BOOT_MONOTONIC)
        assertEquals(42L, stamp.sec)
        assertEquals(123_456_789L, stamp.nanosec)
    }

    @Test
    fun `negative nanosecond totals clamp cleanly to zero`() {
        val stamp = RosClockMapper.fromTotalNanos(-500L)
        assertEquals(0L, stamp.sec)
        assertEquals(0L, stamp.nanosec)
    }
}
