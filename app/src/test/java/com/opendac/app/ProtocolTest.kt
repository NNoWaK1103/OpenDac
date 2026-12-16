package com.opendac.app
import org.junit.Assert.*
import org.junit.Test
class ProtocolTest {
 @Test fun matching() { assertTrue(Protocol.isBtr13("FIIO BTR-13")); assertFalse(Protocol.isBtr13("BTR15")); assertFalse(Protocol.isBtr13(null)) }
 @Test fun battery() { assertEquals(100,Protocol.battery(byteArrayOf(100))); assertNull(Protocol.battery(byteArrayOf(-1))); assertNull(Protocol.battery(byteArrayOf())) }
 @Test fun flatResponse() { assertEquals(0.0,EqPreview.curve(EqPreview.flat,1000.0),1e-8) }
 @Test fun centerGain() { assertEquals(6.0,EqPreview.response(Band(1000.0,6.0),1000.0),1e-8) }
 @Test fun hex() { assertEquals("00 FF 80",Protocol.hex(byteArrayOf(0,-1,-128))) }
}