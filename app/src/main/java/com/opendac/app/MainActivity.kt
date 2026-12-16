package com.opendac.app
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlin.math.*
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : ComponentActivity() {
 private lateinit var controller: BluetoothController
 private var scanAfterPermission = false
 private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
  controller.permissionResult()
  if (scanAfterPermission) controller.scan()
  scanAfterPermission = false
 }
 private fun findDevice() {
  if (controller.scanning) { controller.stopScan(); controller.refreshPaired(); return }
  if (!controller.canScan()) { scanAfterPermission = true; permissions.launch(controller.permissions()) } else controller.scan()
 }
 override fun onCreate(savedInstanceState: Bundle?) {
  super.onCreate(savedInstanceState)
  enableEdgeToEdge()
  controller = BluetoothController(this)
  val prefs = getSharedPreferences("eq", MODE_PRIVATE)
  setContent {
   MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF75E3CB), background = Color(0xFF101719), surface = Color(0xFF192326), onSurface = Color(0xFFE0ECE9))) {
    OpenDac(controller, requestPermission = { permissions.launch(controller.permissions()) }, findDevice = { findDevice() }, share = {
     startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT,controller.report()) }, "Share Bluetooth report"))
    }, initialBands = remember { decode(prefs.getString("bands",null)) }, saveBands = { bands -> prefs.edit().putString("bands",encode(bands)).apply() })
   }
  }
  controller.refreshPaired()
 }
 override fun onDestroy() { controller.close(); super.onDestroy() }
}
private fun encode(bands: List<Band>): String = JSONArray().apply { bands.forEach { put(JSONObject().put("hz",it.hz).put("gain",it.gain).put("q",it.q)) } }.toString()
private fun decode(data: String?): List<Band> = try {
 val a = JSONArray(data ?: "[]"); require(a.length() == 10)
 List(a.length()) { val b = a.getJSONObject(it); Band(b.getDouble("hz"),b.getDouble("gain"),b.getDouble("q")) }
} catch (_: Exception) { EqPreview.flat }
@Composable
private fun OpenDac(c: BluetoothController,requestPermission: () -> Unit,findDevice: () -> Unit,share: () -> Unit,initialBands: List<Band>,saveBands: (List<Band>) -> Unit) {
 var tab by remember { mutableIntStateOf(0) }
 var bands by remember { mutableStateOf(initialBands) }
 var chosen by remember { mutableIntStateOf(0) }
 fun update(b: Band) { bands = bands.mapIndexed { index,old -> if(index == chosen) b else old }; saveBands(bands) }
 Scaffold(containerColor = MaterialTheme.colorScheme.background,bottomBar = {
  NavigationBar { listOf("Device","Equalizer","Diagnostics").forEachIndexed { i,name -> NavigationBarItem(selected = tab == i,onClick = { tab = i },icon = { Text(listOf("◉","≋","☷")[i],style = MaterialTheme.typography.titleLarge) },label = { Text(name) }) } }
 }) { padding ->
  LazyColumn(Modifier.fillMaxSize().padding(padding).padding(horizontal = 20.dp),verticalArrangement = Arrangement.spacedBy(12.dp),contentPadding = PaddingValues(vertical = 16.dp)) {
   item { Text("OpenDAC",style = MaterialTheme.typography.headlineLarge); Text("BTR13 / Bluetooth lab • v0.1.1",color = MaterialTheme.colorScheme.primary,style = MaterialTheme.typography.labelLarge) }
   when(tab) {
    0 -> {
     item { Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(18.dp),verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text("FiiO BTR13",style = MaterialTheme.typography.headlineSmall)
      Text(c.status,color = MaterialTheme.colorScheme.primary); HorizontalDivider()
      Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.SpaceBetween) {
       Column { Text("Battery"); Text(c.battery?.let { "$it%" } ?: "—",style = MaterialTheme.typography.titleLarge) }
       Column { Text("Firmware"); Text(c.firmware ?: "—",style = MaterialTheme.typography.titleMedium) }
       Column { Text("BLE services"); Text(if(c.connected) c.serviceCount.toString() else "—",style = MaterialTheme.typography.titleLarge) }
      }
      Text("Hardware controls are locked until the BTR13 protocol is verified.",style = MaterialTheme.typography.bodySmall)
     } } }
     item { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Button(onClick = requestPermission) { Text("Permissions") }
      Button(onClick = findDevice) { Text(if(c.scanning) "Stop scan" else "Find BTR13") }
     } }
     item { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { OutlinedButton(onClick = { c.refreshPaired() }) { Text("Paired devices") }; OutlinedButton(onClick = { c.disconnect() }) { Text("Disconnect") } } }
     item { Text("Paired devices and BTR13 matches",style = MaterialTheme.typography.titleMedium); Text("Choose your DAC even if its name is different. Paired audio does not require a new BLE advertisement.",style = MaterialTheme.typography.bodySmall) }
     val visible = c.devices.filter { it.bonded || Protocol.isBtr13(it.name) || c.showAllNearby }
     item { Row(horizontalArrangement = Arrangement.spacedBy(8.dp),verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { Checkbox(checked = c.showAllNearby,onCheckedChange = { c.showAllNearby = it }); Text("Show all nearby BLE devices (${c.devices.count { !it.bonded }})") } }
     if(visible.isEmpty()) item { Text("No matching devices. Tap Paired devices or allow Nearby devices, then Find BTR13. If still empty, share Diagnostics.") }
     items(visible,key = { it.address }) { d ->
      Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp),verticalArrangement = Arrangement.spacedBy(8.dp)) {
       Text(d.name + if (Protocol.isBtr13(d.name)) " • BTR13 match" else "",style = MaterialTheme.typography.titleMedium)
       Text((if(d.bonded) "Paired" else "Nearby") + (d.rssi?.let { " • $it dBm" } ?: ""),style = MaterialTheme.typography.bodySmall)
       Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button(onClick = { c.connect(d) }) { Text("Connect BLE") }; OutlinedButton(onClick = { c.inspectClassic(d) }) { Text("Inspect Classic") } }
      } }
     }
    }
    1 -> {
     item { Text("10-band EQ preview",style = MaterialTheme.typography.titleLarge); Text("Local settings only. Does not change sound or write to the DAC.",color = MaterialTheme.colorScheme.primary) }
     item { Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) { EqGraph(bands); Text("20 Hz                    1 kHz                    20 kHz",style = MaterialTheme.typography.labelSmall) } } }
     item { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      OutlinedButton(onClick = { bands = EqPreview.flat; saveBands(bands) }) { Text("Flat") }
      OutlinedButton(onClick = { bands = EqPreview.flat.mapIndexed { i,b -> b.copy(gain = listOf(5.0,4.0,2.0,0.0,0.0,0.0,0.0,0.0,0.0,0.0)[i]) }; saveBands(bands) }) { Text("Bass boost") }
     } }
     item { Text("Select band",style = MaterialTheme.typography.titleMedium) }
     item { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { (0..1).forEach { row -> Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { (0..4).forEach { col -> val i = row*5+col; FilterChip(selected = chosen == i,onClick = { chosen = i },label = { Text("${i+1}") },modifier = Modifier.weight(1f)) } } } } }
     item {
      val b = bands[chosen]
      Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp)) {
       Text("Band ${chosen+1} • Peaking",style = MaterialTheme.typography.titleMedium)
       Text("Frequency ${b.hz.roundToInt()} Hz")
       Slider(value = log10(b.hz).toFloat(),onValueChange = { update(b.copy(hz = 10.0.pow(it.toDouble()).coerceIn(20.0,20000.0))) },valueRange = log10(20.0).toFloat()..log10(20000.0).toFloat())
       Text("Gain %+.1f dB".format(b.gain)); Slider(value = b.gain.toFloat(),onValueChange = { update(b.copy(gain = it.toDouble())) },valueRange = -12f..12f)
       Text("Q %.2f".format(b.q)); Slider(value = b.q.toFloat().coerceIn(.1f,10f),onValueChange = { update(b.copy(q = it.toDouble().coerceIn(.1,10.0))) },valueRange = .1f..10f)
       Button(onClick = {},enabled = false) { Text("Apply to BTR13 — pending protocol") }
      } }
     }
    }
    else -> {
     item { Text("Bluetooth diagnostics",style = MaterialTheme.typography.titleLarge); Text("GATT services, characteristics, standard reads and Classic SDP results. No vendor commands are sent.") }
     item { Button(onClick = share,enabled = c.logs.isNotEmpty()) { Text("Share diagnostic report") } }
     items(c.logs.asReversed()) { entry -> Text(entry,style = MaterialTheme.typography.bodySmall) }
    }
   }
  }
 }
}
@Composable private fun EqGraph(bands: List<Band>) {
 val color = MaterialTheme.colorScheme.primary
 val grid = MaterialTheme.colorScheme.onSurface.copy(alpha = .12f)
 Canvas(Modifier.fillMaxWidth().height(160.dp)) {
  for(i in 0..4) { val y = size.height*i/4; drawLine(grid,Offset(0f,y),Offset(size.width,y)) }
  for(i in 0..3) { val x = size.width*i/3; drawLine(grid,Offset(x,0f),Offset(x,size.height)) }
  val path = Path()
  for(i in 0..200) {
   val frequency = 20.0*1000.0.pow(i/200.0)
   val db = EqPreview.curve(bands,frequency).coerceIn(-24.0,24.0)
   val x = size.width*i/200; val y = (size.height*(.5-db/48)).toFloat()
   if(i==0) path.moveTo(x,y) else path.lineTo(x,y)
  }
  drawPath(path,color,style = Stroke(width = 2.dp.toPx()))
 }
}
