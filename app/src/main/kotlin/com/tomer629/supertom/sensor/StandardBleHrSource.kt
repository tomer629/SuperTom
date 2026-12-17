package com.tomer629.supertom.sensor

import android.annotation.SuppressLint
import android.bluetooth.*
import android.content.Context
import android.os.Build
import android.os.SystemClock.elapsedRealtime
import com.tomer629.supertom.heartrate.*
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

val hrService: UUID = UUID.fromString("0000180d-0000-1000-8000-00805f9b34fb")
private val measurement = UUID.fromString("00002a37-0000-1000-8000-00805f9b34fb")
private val cccd = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
class StandardBleHrSource(
    private val context: Context, private val scope: CoroutineScope,
    private val address: String, private val sample: (Int) -> Unit
) : LiveHrRepository {
    override val heartRateBpm = MutableStateFlow<Int?>(null)
    override val connectionState = MutableStateFlow(HrConnectionState.DISCONNECTED)
    private var job: Job? = null
    private var current: BluetoothGatt? = null
    private var last = 0L
    private var retry = 1000L

    // Serialize binder callbacks with the watchdog and ignore retired connections.
    private fun dispatch(g: BluetoothGatt, work: () -> Unit) {
        scope.launch(Dispatchers.Main) {
            if (current === g) runCatching(work).onFailure { close() }
        }
    }

    private val callbacks = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, state: Int) {
            dispatch(g) {
                if (status != 0 || state == BluetoothProfile.STATE_DISCONNECTED) close()
                else if (state == BluetoothProfile.STATE_CONNECTED) {
                    last = elapsedRealtime()
                    check(g.discoverServices())
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            dispatch(g) {
                check(status == 0)
                val ch = requireNotNull(g.getService(hrService)?.getCharacteristic(measurement))
                check(g.setCharacteristicNotification(ch, true))
                val descriptor = requireNotNull(ch.getDescriptor(cccd))
                val value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                if (Build.VERSION.SDK_INT >= 33) check(g.writeDescriptor(descriptor, value) == BluetoothStatusCodes.SUCCESS)
                else {
                    descriptor.value = value
                    check(g.writeDescriptor(descriptor))
                }
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            if (status != 0) dispatch(g) { close() }
        }

        @Deprecated("API 32 and below")
        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic) {
            ch.value?.let { receive(g, ch, it.copyOf()) }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray) {
            receive(g, ch, value)
        }
    }

    private fun receive(g: BluetoothGatt, ch: BluetoothGattCharacteristic, bytes: ByteArray) {
        if (ch.uuid != measurement) return
        val bpm = parseHeartRate(bytes)?.takeIf { it in 40..220 } ?: return
        dispatch(g) {
            last = elapsedRealtime()
            retry = 1000
            connectionState.value = HrConnectionState.CONNECTED
            heartRateBpm.value = bpm
            sample(bpm)
        }
    }

    private fun close(state: HrConnectionState = HrConnectionState.DISCONNECTED) {
        val g = current
        current = null
        heartRateBpm.value = null
        connectionState.value = state
        runCatching { g?.disconnect() }.getOrNull()
        runCatching { g?.close() }.getOrNull()
    }

    override suspend fun connect() {
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.Main) {
            try {
                while (isActive) {
                    last = elapsedRealtime()
                    current = runCatching {
                        context.getSystemService(BluetoothManager::class.java)?.adapter
                            ?.getRemoteDevice(address)?.connectGatt(context, false, callbacks, BluetoothDevice.TRANSPORT_LE)
                    }.getOrNull()
                    while (current != null) {
                        delay(250)
                        if (current != null && stale(elapsedRealtime(), last)) close(HrConnectionState.STALE)
                    }
                    delay(retry)
                    retry = minOf(30_000, retry * 2)
                }
            } finally { close() }
        }
    }

    override suspend fun disconnect() { job?.cancelAndJoin() }
}
