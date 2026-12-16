package com.opendac.app
import java.util.UUID
import kotlin.math.*
object Protocol {
 fun sig(id: String) = UUID.fromString("0000$id-0000-1000-8000-00805f9b34fb")
 val batteryService = sig("180f")
 val batteryLevel = sig("2a19")
 val infoService = sig("180a")
 val firmware = sig("2a26")
 val model = sig("2a24")
 val allowedReads = setOf(batteryService to batteryLevel, infoService to firmware, infoService to model)
 fun isBtr13(name: String?) = name?.replace(Regex("[^A-Za-z0-9]"), "")?.contains("BTR13", ignoreCase = true) == true
 fun battery(bytes: ByteArray): Int? = bytes.singleOrNull()?.let { (it.toInt() and 255).takeIf { n -> n in 0..100 } }
 fun hex(bytes: ByteArray) = bytes.joinToString(" ") { "%02X".format(it.toInt() and 255) }
}
data class Band(val hz: Double, val gain: Double = 0.0, val q: Double = 1.0) {
 init { require(hz in 20.0..20000.0 && gain in -12.0..12.0 && q in 0.1..10.0) }
}
object EqPreview {
 val flat = listOf(31.0,62.0,125.0,250.0,500.0,1000.0,2000.0,4000.0,8000.0,16000.0).map { Band(it) }
 fun response(band: Band, frequency: Double, sampleRate: Double = 48000.0): Double {
 val a = 10.0.pow(band.gain/40.0)
 val w0 = 2*PI*band.hz/sampleRate
 val alpha = sin(w0)/(2*band.q)
 val b0 = 1+alpha*a; val b1 = -2*cos(w0); val b2 = 1-alpha*a
 val a0 = 1+alpha/a; val a1 = -2*cos(w0); val a2 = 1-alpha/a
 val w = 2*PI*frequency/sampleRate
 fun mag(c0: Double,c1: Double,c2: Double)=hypot(c0+c1*cos(w)+c2*cos(2*w),c1*sin(w)+c2*sin(2*w))
 return 20*log10(mag(b0,b1,b2)/mag(a0,a1,a2))
 }
 fun curve(bands: List<Band>,frequency: Double)=bands.sumOf { response(it,frequency) }
}