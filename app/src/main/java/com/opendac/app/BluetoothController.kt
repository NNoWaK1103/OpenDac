package com.opendac.app
import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.*
import android.content.pm.PackageManager
import android.os.*
import androidx.compose.runtime.*
import java.util.ArrayDeque

@SuppressLint("MissingPermission")
class BluetoothController(private val context: Context) {
 private val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
 private val handler = Handler(Looper.getMainLooper())
 private var gatt: BluetoothGatt? = null
 private var scanCallback: ScanCallback? = null
 private var closed = false
 private var timeout: Runnable? = null
 private val reads = ArrayDeque<BluetoothGattCharacteristic>()
 private var reading: BluetoothGattCharacteristic? = null
 var devices by mutableStateOf(listOf<Device>()); private set
 var status by mutableStateOf("Ready"); private set
 var scanning by mutableStateOf(false); private set
 var showAllNearby by mutableStateOf(false)
 private var scanCount = 0
 var connected by mutableStateOf(false); private set
 var battery by mutableStateOf<Int?>(null); private set
 var firmware by mutableStateOf<String?>(null); private set
 var serviceCount by mutableIntStateOf(0); private set
 var logs by mutableStateOf(listOf<String>()); private set
 data class Device(val name: String,val address: String,val bonded: Boolean,val rssi: Int?,val device: BluetoothDevice)
 private fun log(message: String) { logs = (logs + "${SystemClock.elapsedRealtime()}ms  $message").takeLast(1200) }
 private fun granted(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
 fun canConnect() = Build.VERSION.SDK_INT < 31 || granted(Manifest.permission.BLUETOOTH_CONNECT)
 fun canScan() = canConnect() && (if (Build.VERSION.SDK_INT >= 31) granted(Manifest.permission.BLUETOOTH_SCAN) else granted(Manifest.permission.ACCESS_FINE_LOCATION))
 fun permissionResult() { log("Permissions: connect=$" + "{canConnect()} scan=$" + "{canScan()}"); refreshPaired() }
 private fun ready(): Boolean {
  if (closed) return false
  if (!canConnect()) { status = "Allow Nearby devices in Android permissions"; log(status); return false }
  if (adapter?.isEnabled != true) { status = "Turn Bluetooth on in Android settings"; log(status); return false }
  return true
 }
 fun permissions(): Array<String> = if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
 private fun add(device: BluetoothDevice,advertised: String? = null,rssi: Int? = null) {
  val bonded = device.bondState == BluetoothDevice.BOND_BONDED
  val alias = if (Build.VERSION.SDK_INT >= 30) device.alias else null
  val nativeName = device.name
  val name = listOf(advertised,nativeName,alias).firstOrNull(Protocol::isBtr13) ?: alias ?: nativeName ?: advertised ?: "Unnamed Bluetooth device"
  val old = devices.firstOrNull { it.address == device.address }
  if (old == null && !bonded && !Protocol.isBtr13(name) && devices.count { !it.bonded } >= 100) return
  val item = Device(name,device.address,bonded,rssi ?: old?.rssi,device)
  val next = (devices.filterNot { it.address == item.address } + item).sortedWith(compareByDescending<Device> { Protocol.isBtr13(it.name) }.thenByDescending { it.bonded }.thenBy { it.name })
  if (next != devices) devices = next
 }
 fun refreshPaired() {
  if (!ready()) return
  try {
   val paired = adapter?.bondedDevices.orEmpty()
   val addresses = paired.map { it.address }.toSet()
   devices = devices.filter { !it.bonded || it.address in addresses }
   paired.forEach { add(it) }
   val matches = devices.count { it.bonded && Protocol.isBtr13(it.name) }
   status = "Paired: ${paired.size} • BTR13 matches: $matches"
   log(status)
  } catch (e: SecurityException) { status = "Bluetooth permission revoked"; log(status) }
 }
 fun scan() {
  if (!ready()) return
  stopScan(); stopSdp(); refreshPaired()
  if (!canScan()) { status = "Scan permission needed; paired devices still available"; log(status); return }
  scanCount = 0
  val scanner = adapter?.bluetoothLeScanner ?: run { status = "BLE scan unavailable; select a paired device"; log(status); return }
  val cb = object : ScanCallback() {
   override fun onScanResult(callbackType: Int,result: ScanResult) { handler.post { if (scanCallback === this && canScan()) { scanCount++; try { add(result.device,result.scanRecord?.deviceName,result.rssi) } catch (e: SecurityException) { log("Scan permission revoked"); stopScan() } } } }
   override fun onBatchScanResults(results: MutableList<ScanResult>) { results.forEach { onScanResult(0,it) } }
   override fun onScanFailed(errorCode: Int) { handler.post { if (scanCallback === this) { stopScan(); status = "Scan failed ($errorCode)"; log(status) } } }
  }
  scanCallback = cb
  try {
   scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb); scanning = true; status = "Scanning • paired devices available below"; log("BLE scan started")
   handler.postDelayed({ if (scanCallback === cb) { stopScan(); status = "Scan finished • $scanCount advertisements, ${devices.count { it.bonded }} paired, ${devices.count { Protocol.isBtr13(it.name) }} BTR13 matches"; log(status) } },12000)
  } catch (e: Exception) { stopScan(); status = "Scan unavailable: ${e.javaClass.simpleName}"; log(status) }
 }
 fun stopScan() { scanCallback?.let { try { adapter?.bluetoothLeScanner?.stopScan(it) } catch (_: Exception) {} }; scanCallback = null; scanning = false }
 fun connect(item: Device) {
  if (!ready()) return
  stopScan(); stopSdp(); disconnect()
  status = "Connecting to ${item.name}"; log("Opening BLE GATT (read-only)")
  try {
   gatt = item.device.connectGatt(context,false,callback,BluetoothDevice.TRANSPORT_LE)
   if (gatt == null) { status = "GATT unavailable"; return }
   armTimeout(15000,"GATT connection timed out")
  } catch (e: Exception) { status = "Connect failed: ${e.javaClass.simpleName}"; log(status) }
 }
 private fun armTimeout(ms: Long,message: String) {
  clearTimeout(); val task = Runnable { log(message); disconnect(); status = message }; timeout = task; handler.postDelayed(task,ms)
 }
 private fun clearTimeout() { timeout?.let { handler.removeCallbacks(it) }; timeout = null }
 fun disconnect() {
  clearTimeout(); reads.clear(); reading = null
  val previous = gatt; gatt = null
  try { previous?.disconnect() } catch (_: Exception) {}
  try { previous?.close() } catch (_: Exception) {}
  connected = false; battery = null; firmware = null; serviceCount = 0; status = "Disconnected"
  if (previous != null) log("GATT closed")
 }
 private val callback = object : BluetoothGattCallback() {
  override fun onConnectionStateChange(g: BluetoothGatt,code: Int,state: Int) { handler.post {
   if (gatt !== g || closed) return@post
   log("GATT state=$state status=$code")
   if (code != BluetoothGatt.GATT_SUCCESS || state == BluetoothProfile.STATE_DISCONNECTED) { disconnect(); status = "Disconnected (GATT $code)" }
   else if (state == BluetoothProfile.STATE_CONNECTED) {
    connected = true; status = "Discovering services"
    try { if (g.discoverServices()) armTimeout(12000,"Service discovery timed out") else { disconnect(); status = "Service discovery rejected" } }
    catch (_: Exception) { disconnect(); status = "Service discovery failed" }
   }
  } }
  override fun onServicesDiscovered(g: BluetoothGatt,code: Int) { handler.post {
   if (gatt !== g || closed) return@post
   clearTimeout(); log("Service discovery status=$code")
   if (code != BluetoothGatt.GATT_SUCCESS) { status = "Service discovery failed ($code)"; return@post }
   serviceCount = g.services.size; status = "BLE connected • $serviceCount services"; reads.clear()
   g.services.forEach { s ->
    log("SERVICE ${s.uuid}")
    s.characteristics.forEach { c ->
     log("  CHAR ${c.uuid} properties=0x${c.properties.toString(16)}")
     c.descriptors.forEach { log("    DESC ${it.uuid}") }
     if ((s.uuid to c.uuid) in Protocol.allowedReads && c.properties and BluetoothGattCharacteristic.PROPERTY_READ != 0) reads.add(c)
    }
   }
   nextRead(g)
  } }
  @Deprecated("Legacy Android callback")
  override fun onCharacteristicRead(g: BluetoothGatt,c: BluetoothGattCharacteristic,status: Int) { if (Build.VERSION.SDK_INT < 33) handleRead(g,c,c.value?.clone() ?: byteArrayOf(),status) }
  override fun onCharacteristicRead(g: BluetoothGatt,c: BluetoothGattCharacteristic,value: ByteArray,status: Int) { handleRead(g,c,value.clone(),status) }
 }
 private fun handleRead(g: BluetoothGatt,c: BluetoothGattCharacteristic,value: ByteArray,code: Int) { handler.post {
  if (gatt !== g || reading !== c || closed) return@post
  clearTimeout(); reading = null
  log("READ ${c.uuid} status=$code ${if (code == 0) Protocol.hex(value) else ""}")
  if (code == 0) when (c.uuid) {
   Protocol.batteryLevel -> battery = Protocol.battery(value)
   Protocol.firmware -> firmware = value.toString(Charsets.UTF_8).trim('\u0000').take(100)
  }
  nextRead(g)
 } }
 private fun nextRead(g: BluetoothGatt) {
  while (reads.isNotEmpty()) {
   val c = reads.removeFirst(); reading = c
   val accepted = try { g.readCharacteristic(c) } catch (_: Exception) { false }
   if (accepted) { armTimeout(8000,"Standard characteristic read timed out"); return }
   log("Read rejected ${c.uuid}"); reading = null
  }
 }
 private var sdpReceiver: BroadcastReceiver? = null
 private fun stopSdp() { sdpReceiver?.let { try { context.unregisterReceiver(it) } catch (_: Exception) {} }; sdpReceiver = null }
 fun inspectClassic(item: Device) {
  if (!ready()) return
  stopScan(); disconnect(); stopSdp()
  val receiver = object : BroadcastReceiver() {
   override fun onReceive(ctx: Context,intent: Intent) {
    if (intent.action != BluetoothDevice.ACTION_UUID) return
    @Suppress("DEPRECATION") val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
    if (device?.address != item.address || sdpReceiver !== this) return
    @Suppress("DEPRECATION") val uuids = intent.getParcelableArrayExtra(BluetoothDevice.EXTRA_UUID)
    log("Classic SDP result: ${uuids?.size ?: 0} UUIDs")
    uuids?.forEach { log("  SDP $it") }; status = "Classic inspection complete"; stopSdp()
   }
  }
  try {
   if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver,IntentFilter(BluetoothDevice.ACTION_UUID),Context.RECEIVER_EXPORTED)
   else context.registerReceiver(receiver,IntentFilter(BluetoothDevice.ACTION_UUID))
   sdpReceiver = receiver; log("Classic SDP requested; no socket or writes")
   item.device.uuids?.forEach { log("  Cached SDP $it") }
   if (item.device.fetchUuidsWithSdp()) {
    status = "Inspecting Classic Bluetooth services"
    handler.postDelayed({ if (sdpReceiver === receiver) { stopSdp(); status = "Classic inspection timed out"; log(status) } },15000)
   } else { stopSdp(); status = "Classic SDP request rejected"; log(status) }
  } catch (e: Exception) { stopSdp(); status = "SDP failed: ${e.javaClass.simpleName}"; log(status) }
 }
 fun report(): String = "OpenDAC 0.1.1 • Android ${Build.VERSION.SDK_INT}\nRead-only Bluetooth diagnostics; no device addresses included.\n" + logs.joinToString("\n")
 fun close() { closed = true; stopScan(); stopSdp(); disconnect(); handler.removeCallbacksAndMessages(null) }
}
