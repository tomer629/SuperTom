package com.tomer629.supertom

import com.tomer629.supertom.sensor.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlin.test.*

class SensorTest {
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun cycleAndDisconnect() = runTest {
        val source = MockHrSource(this)
        source.connect()
        source.connect()
        assertEquals(118, source.heartRateBpm.value)
        advanceTimeBy(8001)
        assertEquals(145, source.heartRateBpm.value)
        advanceTimeBy(12000)
        assertEquals(118, source.heartRateBpm.value)
        source.disconnect()
        assertNull(source.heartRateBpm.value)
        assertEquals(HrConnectionState.DISCONNECTED, source.connectionState.value)
    }
}
