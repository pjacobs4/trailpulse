package dev.trailpulse.phone

import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.os.*
import java.util.UUID
import dev.trailpulse.core.*
import kotlinx.coroutines.flow.MutableStateFlow

data class FoundBike(val address: String, val name: String, val rssi: Int)
object BikeStatus {
    val devices=MutableStateFlow<List<FoundBike>>(emptyList())
    val status=MutableStateFlow("Bike disconnected · Shimano decoder not yet verified")
    val inventory=MutableStateFlow("")
    val connected=MutableStateFlow(false)
    val connectedName=MutableStateFlow("")
    val connectedAddress=MutableStateFlow<String?>(null)
    val targetAddress=MutableStateFlow<String?>(null)
}

/** Read/notify only. No vendor control point writes, tuning or firmware operations. */
@SuppressLint("MissingPermission")
class BikeBle(val context: Context, val event: (RawEvent)->Unit, val metric: (String,Double,Long,String)->Unit,
    val connected: (String,String)->Unit, val disconnected: ()->Unit) {
    private val main=Handler(Looper.getMainLooper())
    private val adapter=(context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
    private var gatt: BluetoothGatt? = null
    private var device: BluetoothDevice? = null
    private var closed=false
    private var decoder=BleDecoder()
    private var shimano=false
    private var scanning=false
    private val finishScan=Runnable {
        stopScan()
        if(gatt==null) BikeStatus.status.value=if(BikeStatus.devices.value.isEmpty())
            "No Shimano bikes found · wake the bike and scan again" else "Select your Shimano bike"
    }
    private val pollBattery=object: Runnable { override fun run() {
        val g=gatt
        if(g!=null && shimano) g.getService(UUID.fromString(ShimanoDecoder.BATTERY_SERVICE))?.getCharacteristic(UUID.fromString(ShimanoDecoder.BATTERY))?.let { c ->
            if(operations.size<10) { operations.add { g.readCharacteristic(c) }; next() }
        }
        if(!closed) main.postDelayed(this,15000)
    } }
    private val operations=ArrayDeque<()->Boolean>()
    private var awaiting=false
    private val timeout=Runnable {
        // Android permits one GATT operation at a time. Reconnect on timeout;
        // advancing the queue could confuse a late callback with the next read.
        awaiting=false; operations.clear(); BikeStatus.status.value="BLE response timed out · reconnecting"
        gatt?.disconnect()
    }
    private val scan=object: ScanCallback() {
        override fun onScanResult(type: Int, r: ScanResult) {
            if(!scanning) return
            val record=r.scanRecord ?: return
            val services=record.serviceUuids.orEmpty().map { it.toString() }+
                record.serviceData.orEmpty().keys.map { it.toString() }
            if(!ShimanoDiscovery.matches(services)) return
            val name=record.deviceName?.takeIf { it.isNotBlank() } ?: r.device.name?.takeIf { it.isNotBlank() } ?: "Shimano bike"
            val d=FoundBike(r.device.address,name,r.rssi)
            BikeStatus.devices.value=(BikeStatus.devices.value.filterNot { it.address==d.address }+d).sortedByDescending { it.rssi }
        }
        override fun onScanFailed(code: Int) { scanning=false; main.removeCallbacks(finishScan); BikeStatus.status.value="Scan failed ($code)" }
    }
    private fun stopScan() {
        scanning=false; main.removeCallbacks(finishScan)
        adapter?.bluetoothLeScanner?.stopScan(scan)
    }
    fun scan() {
        if (adapter?.isEnabled != true) { BikeStatus.status.value="Turn on Bluetooth to scan"; return }
        stopScan()
        BikeStatus.devices.value=emptyList(); BikeStatus.status.value="Scanning for Shimano bikes for 12 seconds…"
        val filters=ShimanoDiscovery.serviceUuids.flatMap { uuid ->
            val id=ParcelUuid.fromString(uuid)
            listOf(ScanFilter.Builder().setServiceUuid(id).build(),
                ScanFilter.Builder().setServiceData(id,byteArrayOf()).build())
        }
        scanning=true
        adapter.bluetoothLeScanner.startScan(filters,ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),scan)
        main.postDelayed(finishScan,12000)
    }
    fun connect(address: String) {
        if(adapter?.isEnabled!=true) { BikeStatus.status.value="Turn on Bluetooth to connect"; return }
        if(!BluetoothAdapter.checkBluetoothAddress(address)) { BikeStatus.status.value="Invalid bike address"; return }
        stopScan(); gatt?.close(); operations.clear(); awaiting=false; main.removeCallbacks(timeout)
        device=adapter.getRemoteDevice(address); closed=false; decoder=BleDecoder(); shimano=false; main.removeCallbacks(pollBattery)
        BikeStatus.status.value="Connecting…"
        BikeStatus.connected.value=false
        BikeStatus.connectedAddress.value=null; BikeStatus.targetAddress.value=address
        BikeStatus.inventory.value=""
        gatt=device!!.connectGatt(context,false,callback,BluetoothDevice.TRANSPORT_LE)
    }
    private fun next() {
        if(awaiting || operations.isEmpty()) return
        awaiting=true
        if (operations.removeFirst().invoke()) main.postDelayed(timeout,4000) else { awaiting=false; next() }
    }
    private fun done() { main.removeCallbacks(timeout); awaiting=false; next() }
    private fun receive(c: BluetoothGattCharacteristic, data: ByteArray) {
        val now=System.currentTimeMillis(); val source="BLE ${c.service.uuid}/${c.uuid}"
        event(RawEvent(now,source,"notification/read",data.joinToString("") { "%02x".format(it.toInt() and 255) }))
        decoder.decode(c.uuid.toString(),data).filterKeys { !(shimano && it=="sensorBattery") }.forEach { (k,v)-> metric(k,v,now,source) }
        if(shimano) ShimanoDecoder.decode(c.service.uuid.toString(),c.uuid.toString(),data).forEach { (k,v)-> metric(k,v,now,"SC-E7000 community profile") }
    }
    private val callback=object: BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, state: Int) { main.post {
            if (g!==gatt) return@post
            if(state==BluetoothProfile.STATE_CONNECTED && status==BluetoothGatt.GATT_SUCCESS) {
                BikeStatus.status.value="Connected · checking Shimano telemetry service"
                if(g.discoverServices()) main.postDelayed(timeout,10000) else g.disconnect()
            }
            else if(state==BluetoothProfile.STATE_DISCONNECTED) {
                BikeStatus.connected.value=false; BikeStatus.connectedAddress.value=null; disconnected()
                g.close(); gatt=null; operations.clear(); awaiting=false; main.removeCallbacks(timeout)
                BikeStatus.status.value="Disconnected · retrying in 5 seconds"
                if(!closed) main.postDelayed({ if(!closed && gatt==null) device?.address?.let(::connect) },5000)
            }
        } }
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) { main.post {
            if(g!==gatt) return@post
            main.removeCallbacks(timeout)
            if(status!=BluetoothGatt.GATT_SUCCESS) { g.disconnect(); return@post }
            val inventory=g.services.joinToString("\n") { s -> s.uuid.toString()+"\n"+s.characteristics.joinToString("\n") { "  ${it.uuid} properties=${it.properties}" } }
            BikeStatus.inventory.value=inventory; event(RawEvent(System.currentTimeMillis(),"BLE","inventory",inventory))
            shimano=ShimanoDiscovery.hasTelemetry(g.services.associate { s -> s.uuid.toString() to s.characteristics.map { it.uuid.toString() } })
            if(!shimano) {
                // Do not save a successful connection or mislabel a generic battery
                // as the bike battery when this device lacks the supported profile.
                closed=true; gatt=null; g.disconnect(); g.close()
                BikeStatus.connected.value=false; BikeStatus.connectedAddress.value=null; BikeStatus.targetAddress.value=null
                BikeStatus.connectedName.value=""; disconnected()
                BikeStatus.status.value="This device does not expose the supported Shimano telemetry service"
                return@post
            }
            BikeStatus.connectedName.value=device?.name?.takeIf { it.isNotBlank() }
                ?: BikeStatus.devices.value.firstOrNull { it.address==g.device.address }?.name ?: "Shimano bike"
            BikeStatus.connected.value=true; BikeStatus.connectedAddress.value=g.device.address
            connected(g.device.address,BikeStatus.connectedName.value)
            BikeStatus.status.value="Connected · Shimano telemetry service verified"
            g.services.flatMap { it.characteristics }.forEach { c ->
                if(c.properties and BluetoothGattCharacteristic.PROPERTY_READ != 0) operations.add { g.readCharacteristic(c) }
                val notify=c.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0
                val indicate=c.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0
                if(notify || indicate) c.getDescriptor(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"))?.let { d ->
                    operations.add {
                        g.setCharacteristicNotification(c,true)
                        val value=if(notify) BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                        if(Build.VERSION.SDK_INT>=33) g.writeDescriptor(d,value)==BluetoothStatusCodes.SUCCESS
                        else { @Suppress("DEPRECATION") d.value=value; @Suppress("DEPRECATION") g.writeDescriptor(d) }
                    }
                }
            }; next(); if(shimano) main.postDelayed(pollBattery,15000)
        } }
        override fun onCharacteristicChanged(g: BluetoothGatt,c: BluetoothGattCharacteristic,value: ByteArray) { main.post { if(g===gatt) receive(c,value) } }
        @Deprecated("Legacy") override fun onCharacteristicChanged(g: BluetoothGatt,c: BluetoothGattCharacteristic) { if(Build.VERSION.SDK_INT<33) { val v=c.value.clone(); main.post { if(g===gatt) receive(c,v) } } }
        override fun onCharacteristicRead(g: BluetoothGatt,c: BluetoothGattCharacteristic,value: ByteArray,status: Int) { main.post { if(g===gatt) { if(status==0) receive(c,value); done() } } }
        @Deprecated("Legacy") override fun onCharacteristicRead(g: BluetoothGatt,c: BluetoothGattCharacteristic,status: Int) { if(Build.VERSION.SDK_INT<33) { val v=c.value?.clone()?:byteArrayOf(); main.post { if(g===gatt) { if(status==0) receive(c,v); done() } } } }
        override fun onDescriptorWrite(g: BluetoothGatt,d: BluetoothGattDescriptor,status: Int) { main.post { if(g===gatt) done() } }
    }
    fun close() {
        closed=true; BikeStatus.connected.value=false; BikeStatus.connectedAddress.value=null; BikeStatus.targetAddress.value=null
        BikeStatus.connectedName.value=""; BikeStatus.status.value="Bike disconnected"; disconnected()
        BikeStatus.inventory.value=""
        main.removeCallbacksAndMessages(null)
        val old=gatt; gatt=null; device=null; operations.clear(); awaiting=false
        runCatching { stopScan(); old?.disconnect(); old?.close() }
    }
}
