// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.

package ro.aitdigital.medtrack.iot

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

/**
 * Asociere prin Bluetooth (BLE) cu cutia: găsește cutiile din apropiere,
 * citește ID-ul cutiei și îi trimite rețeaua Wi-Fi (nume + parolă).
 * UUID-urile sunt identice cu cele din sketch.ino (BLE_*_UUID).
 */
@SuppressLint("MissingPermission") // permisiunile sunt cerute în ecranul de asociere
object BoxBle {
    private val SVC = UUID.fromString("6e7d0001-8f2b-4c3a-9b1e-4d5f6a7b8c9d")
    private val ID = UUID.fromString("6e7d0002-8f2b-4c3a-9b1e-4d5f6a7b8c9d")
    private val WIFI = UUID.fromString("6e7d0003-8f2b-4c3a-9b1e-4d5f6a7b8c9d")
    private val STATUS = UUID.fromString("6e7d0004-8f2b-4c3a-9b1e-4d5f6a7b8c9d")
    private val CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    /** permisiunile necesare în funcție de versiunea Android */
    val permissions: Array<String> =
        if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    data class Found(val address: String, val name: String, val rssi: Int)

    sealed class State {
        data object Idle : State()
        data object Scanning : State()
        data class Working(val text: String) : State()
        data class Done(val boxId: String, val wifiOk: Boolean) : State()
        data class Error(val text: String) : State()
    }

    private val _found = MutableStateFlow<List<Found>>(emptyList())
    val found: StateFlow<List<Found>> = _found
    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state

    private val main = Handler(Looper.getMainLooper())
    private var scanCb: ScanCallback? = null
    private var gatt: BluetoothGatt? = null

    private fun adapter(ctx: Context): BluetoothAdapter? =
        ctx.getSystemService(BluetoothManager::class.java)?.adapter

    fun isEnabled(ctx: Context) = adapter(ctx)?.isEnabled == true

    /* ---------------- Căutare ---------------- */

    fun scan(ctx: Context) {
        val scanner = adapter(ctx)?.bluetoothLeScanner
        if (scanner == null) { _state.value = State.Error("Bluetooth este oprit. Pornește-l și încearcă din nou."); return }
        stopScan(ctx)
        _found.value = emptyList()
        _state.value = State.Scanning
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val f = Found(
                    result.device.address,
                    result.scanRecord?.deviceName ?: result.device.name ?: "Smart Pillbox",
                    result.rssi,
                )
                _found.value = (_found.value.filterNot { it.address == f.address } + f).sortedByDescending { it.rssi }
            }
            override fun onScanFailed(errorCode: Int) { _state.value = State.Error("Căutarea Bluetooth a eșuat ($errorCode).") }
        }
        scanCb = cb
        val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(SVC)).build()
        runCatching {
            scanner.startScan(listOf(filter), ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
        }.onFailure { _state.value = State.Error("Nu am putut porni căutarea Bluetooth.") }
        main.postDelayed({ stopScan(ctx); if (_state.value == State.Scanning) _state.value = State.Idle }, 10_000)
    }

    fun stopScan(ctx: Context) {
        scanCb?.let { cb -> runCatching { adapter(ctx)?.bluetoothLeScanner?.stopScan(cb) } }
        scanCb = null
    }

    /* ---------------- Conectare + trimitere Wi-Fi ---------------- */

    private var pendingWifi: ByteArray = ByteArray(0)
    private var readId: String? = null

    /** Se conectează la cutie, citește ID-ul și (opțional) îi trimite Wi-Fi-ul. */
    fun provision(ctx: Context, address: String, ssid: String, pass: String) {
        stopScan(ctx)
        val device = adapter(ctx)?.getRemoteDevice(address) ?: run { _state.value = State.Error("Bluetooth indisponibil."); return }
        pendingWifi = if (ssid.isBlank()) ByteArray(0) else
            com.google.gson.JsonObject().apply { addProperty("ssid", ssid); addProperty("pass", pass) }.toString().toByteArray()
        readId = null
        _state.value = State.Working("Mă conectez la cutie…")
        gatt?.close()
        gatt = device.connectGatt(ctx, false, callback, BluetoothDevice.TRANSPORT_LE)
        // dacă nu primim răspuns în 30 s, renunțăm
        main.postDelayed({ if (_state.value is State.Working) fail("Cutia nu răspunde. Apropie telefonul și încearcă din nou.") }, 30_000)
    }

    private fun fail(text: String) {
        _state.value = State.Error(text)
        gatt?.close(); gatt = null
    }

    private fun finish(wifiOk: Boolean) {
        val id = readId ?: return fail("Nu am putut citi ID-ul cutiei.")
        _state.value = State.Done(id, wifiOk)
        gatt?.disconnect(); gatt?.close(); gatt = null
    }

    fun reset() { _state.value = State.Idle }

    @Suppress("DEPRECATION")
    private fun write(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray) {
        if (Build.VERSION.SDK_INT >= 33) g.writeCharacteristic(ch, value, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
        else { ch.value = value; ch.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT; g.writeCharacteristic(ch) }
    }

    @Suppress("DEPRECATION")
    private fun enableNotify(g: BluetoothGatt, ch: BluetoothGattCharacteristic) {
        g.setCharacteristicNotification(ch, true)
        val d = ch.getDescriptor(CCCD) ?: return
        if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
        else { d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE; g.writeDescriptor(d) }
    }

    private fun onStatus(value: String) = main.post {
        when (value) {
            "connected" -> finish(true)
            "failed", "error" -> { _state.value = State.Working("Cutia nu s-a putut conecta la Wi-Fi."); finish(false) }
            "connecting" -> _state.value = State.Working("Cutia se conectează la Wi-Fi…")
        }
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                main.post { _state.value = State.Working("Conectat. Citesc datele cutiei…") }
                g.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED && _state.value is State.Working) {
                main.post { fail("Legătura Bluetooth s-a întrerupt.") }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val ch = g.getService(SVC)?.getCharacteristic(ID)
            if (ch == null) { main.post { fail("Dispozitivul nu e o cutie MedTrack.") }; return }
            g.readCharacteristic(ch)
        }

        // Android 13+
        override fun onCharacteristicRead(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray, status: Int) =
            handleRead(g, ch, value)

        @Deprecated("Android < 13")
        override fun onCharacteristicRead(g: BluetoothGatt, ch: BluetoothGattCharacteristic, status: Int) {
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT < 33) handleRead(g, ch, ch.value ?: ByteArray(0))
        }

        private fun handleRead(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray) {
            if (ch.uuid != ID) return
            readId = String(value).trim()
            val svc = g.getService(SVC)
            if (pendingWifi.isEmpty()) { main.post { finish(false) }; return }
            // întâi activăm notificările de stare, apoi trimitem Wi-Fi-ul (în onDescriptorWrite)
            val st = svc?.getCharacteristic(STATUS)
            if (st != null) enableNotify(g, st) else svc?.getCharacteristic(WIFI)?.let { write(g, it, pendingWifi) }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            main.post { _state.value = State.Working("Trimit rețeaua Wi-Fi către cutie…") }
            g.getService(SVC)?.getCharacteristic(WIFI)?.let { write(g, it, pendingWifi) }
        }

        // Android 13+
        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray) {
            if (ch.uuid == STATUS) onStatus(String(value))
        }

        @Deprecated("Android < 13")
        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT < 33 && ch.uuid == STATUS) onStatus(String(ch.value ?: ByteArray(0)))
        }
    }
}
