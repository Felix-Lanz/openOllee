package dev.openollee.app.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.util.ArrayDeque

/**
 * Strictly serialized Android GATT command queue (one operation in-flight at a time).
 * Includes a timeout watchdog so a missed stack callback never deadlocks the queue.
 */
@SuppressLint("MissingPermission")
class BleGattQueue(
    private val operationTimeoutMs: Long = 3_500L,
) {
    private sealed interface Op {
        data class WriteChar(
            val char: BluetoothGattCharacteristic,
            val data: ByteArray,
            val writeType: Int,
        ) : Op

        data class WriteDesc(
            val desc: BluetoothGattDescriptor,
            val value: ByteArray,
        ) : Op

        data class Delay(val millis: Long) : Op
    }

    private val handler = Handler(Looper.getMainLooper())
    private val queue = ArrayDeque<Op>()
    private var activeGatt: BluetoothGatt? = null
    private var inFlight: Boolean = false
    private val timeoutRunnable = Runnable {
        synchronized(this) {
            if (inFlight) {
                inFlight = false
                pumpLocked()
            }
        }
    }

    @Synchronized
    fun attach(gatt: BluetoothGatt) {
        activeGatt = gatt
        queue.clear()
        inFlight = false
        handler.removeCallbacks(timeoutRunnable)
    }

    @Synchronized
    fun clear() {
        queue.clear()
        inFlight = false
        activeGatt = null
        handler.removeCallbacks(timeoutRunnable)
    }

    @Synchronized
    fun enqueueWrite(
        characteristic: BluetoothGattCharacteristic,
        data: ByteArray,
        writeType: Int = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT,
    ) {
        queue.addLast(Op.WriteChar(characteristic, data.copyOf(), writeType))
        pumpLocked()
    }

    @Synchronized
    fun enqueueDescriptorWrite(descriptor: BluetoothGattDescriptor, value: ByteArray) {
        queue.addLast(Op.WriteDesc(descriptor, value.copyOf()))
        pumpLocked()
    }

    @Synchronized
    fun enqueueDelay(millis: Long) {
        queue.addLast(Op.Delay(millis))
        pumpLocked()
    }

    @Synchronized
    fun onOperationCompleted() {
        handler.removeCallbacks(timeoutRunnable)
        inFlight = false
        pumpLocked()
    }

    private fun pumpLocked() {
        if (inFlight) return
        val gatt = activeGatt ?: return
        val next = queue.pollFirst() ?: return
        inFlight = true

        when (next) {
            is Op.Delay -> {
                handler.postDelayed({
                    synchronized(this) {
                        inFlight = false
                        pumpLocked()
                    }
                }, next.millis)
            }

            is Op.WriteDesc -> {
                handler.postDelayed(timeoutRunnable, operationTimeoutMs)
                val ok = writeDescriptorCompat(gatt, next.desc, next.value)
                if (!ok) {
                    handler.removeCallbacks(timeoutRunnable)
                    inFlight = false
                    pumpLocked()
                }
            }

            is Op.WriteChar -> {
                handler.postDelayed(timeoutRunnable, operationTimeoutMs)
                val ok = writeCharacteristicCompat(gatt, next.char, next.data, next.writeType)
                if (!ok) {
                    handler.removeCallbacks(timeoutRunnable)
                    inFlight = false
                    pumpLocked()
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun writeCharacteristicCompat(
        gatt: BluetoothGatt,
        char: BluetoothGattCharacteristic,
        data: ByteArray,
        writeType: Int,
    ): Boolean {
        val chosenType = if (
            (char.properties and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0
        ) {
            writeType
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        }

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeCharacteristic(char, data, chosenType) == android.bluetooth.BluetoothStatusCodes.SUCCESS
        } else {
            char.writeType = chosenType
            char.value = data
            gatt.writeCharacteristic(char)
        }
    }

    @Suppress("DEPRECATION")
    private fun writeDescriptorCompat(
        gatt: BluetoothGatt,
        descriptor: BluetoothGattDescriptor,
        value: ByteArray,
    ): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeDescriptor(descriptor, value) == android.bluetooth.BluetoothStatusCodes.SUCCESS
        } else {
            descriptor.value = value
            gatt.writeDescriptor(descriptor)
        }
    }
}
