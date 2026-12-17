package com.tomer629.supertom.sensor

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

enum class HrConnectionState { DISCONNECTED, CONNECTED, STALE }

interface LiveHrRepository {
    val heartRateBpm: StateFlow<Int?>
    val connectionState: StateFlow<HrConnectionState>
    suspend fun connect()
    suspend fun disconnect()
}

class MockHrSource(private val scope: CoroutineScope) : LiveHrRepository {
    private val bpm = MutableStateFlow<Int?>(null)
    private val state = MutableStateFlow(HrConnectionState.DISCONNECTED)
    override val heartRateBpm = bpm.asStateFlow()
    override val connectionState = state.asStateFlow()
    private var job: Job? = null

    override suspend fun connect() {
        if (job?.isActive == true) return
        job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            state.value = HrConnectionState.CONNECTED
            try {
                while (isActive) {
                    for (sample in listOf(118, 124, 133, 141, 145, 143, 138, 132, 126, 121)) {
                        bpm.value = sample
                        delay(2000)
                    }
                }
            } finally {
                bpm.value = null
                state.value = HrConnectionState.DISCONNECTED
            }
        }
    }
    override suspend fun disconnect() { job?.cancelAndJoin() }
}
