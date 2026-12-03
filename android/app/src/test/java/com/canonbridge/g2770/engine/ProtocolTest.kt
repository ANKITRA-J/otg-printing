package com.canonbridge.g2770.engine

import com.canonbridge.g2770.bridge.LanDiscovery
import com.canonbridge.g2770.model.ColorMode
import com.canonbridge.g2770.model.MediaType
import com.canonbridge.g2770.model.PaperSize
import com.canonbridge.g2770.model.PrintJobHistoryItem
import com.canonbridge.g2770.model.PrintOptions
import com.canonbridge.g2770.model.PrintStateStore
import com.canonbridge.g2770.model.PrinterSnapshot
import com.canonbridge.g2770.model.QualityMode
import com.canonbridge.g2770.model.TransportPreference
import com.canonbridge.g2770.render.DocumentPrintPipeline
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolTest {
    @Test
    fun `ipp request and response roundtrip extracts state and formats`() {
        val req = IppProtocol.encodeGetPrinterAttributesRequest()
        assertEquals(2, req[0].toInt())
        assertEquals(0, req[1].toInt())
        assertEquals(0x00, req[2].toInt())
        assertEquals(0x0B, req[3].toInt())

        val valReq = IppProtocol.encodeValidateJobRequest("Doc", PrintOptions())
        assertEquals(0x00, valReq[2].toInt())
        assertEquals(0x04, valReq[3].toInt())

        // Synthesize minimal IPP Get-Printer-Attributes OK response
        val resp = ByteArrayOutputStream()
        resp.write(byteArrayOf(2, 0, 0, 0, 0, 0, 0, 1))
        resp.write(0x04) // printer-attributes-tag
        fun writeStr(tag: Int, name: String, v: String) {
            val nb = name.toByteArray(StandardCharsets.UTF_8)
            val vb = v.toByteArray(StandardCharsets.UTF_8)
            resp.write(tag)
            resp.write(byteArrayOf(0, nb.size.toByte()))
            resp.write(nb)
            resp.write(byteArrayOf(0, vb.size.toByte()))
            resp.write(vb)
        }
        writeStr(0x41, "printer-make-and-model", "Canon G2070 series")
        writeStr(0x49, "document-format-supported", "image/pwg-raster")
        writeStr(0x49, "", "image/jpeg")
        resp.write(0x03) // end-of-attributes

        val parsed = IppProtocol.parseResponse(resp.toByteArray())
        assertTrue(parsed.isOk)
        assertEquals("Canon G2070 series", parsed.firstString("printer-make-and-model"))
        assertEquals(listOf("image/pwg-raster", "image/jpeg"), parsed.stringList("document-format-supported"))
    }

    @Test
    fun `canon ivec xml matches canon cnijfilter2 schema`() {
        val opts = PrintOptions(
            paperSize = PaperSize.PHOTO_4X6_BORDERLESS,
            mediaType = MediaType.GLOSSY_GOLD,
            colorMode = ColorMode.BW
        )
        val start = String(CanonIvecProtocol.startJob(jobName = "TestDoc"), StandardCharsets.UTF_8)
        assertTrue(start.contains("<ivec:jobID>00000002</ivec:jobID>"))
        assertTrue(start.contains("<![CDATA[TestDoc]]>"))

        val cfg = String(CanonIvecProtocol.setConfiguration(options = opts), StandardCharsets.UTF_8)
        assertTrue(cfg.contains("<ivec:papersize>na_index-4x6_4x6in</ivec:papersize>"))
        assertTrue(cfg.contains("<ivec:papertype>custom-media-type-canon-3</ivec:papertype>"))
        assertTrue(cfg.contains("<ivec:borderlessprint>ON</ivec:borderlessprint>"))
        assertTrue(cfg.contains("<ivec:printcolormode>monochrome</ivec:printcolormode>"))

        val xml = """<?xml version="1.0" encoding="utf-8"?><cmd xmlns:ivec="http://www.canon.com/ns/cmd/2008/07/common/"><ivec:contents><ivec:operation>Status</ivec:operation><ivec:param_set><ivec:operation_state>stopped</ivec:operation_state><ivec:detail>media_empty</ivec:detail><ivec:supportCode>1000</ivec:supportCode></ivec:param_set></ivec:contents></cmd>"""
        val st = CanonIvecProtocol.parseStatusXml(xml.toByteArray(StandardCharsets.UTF_8))
        assertEquals("stopped", st.operationState)
        assertEquals("media_empty", st.detail)
        assertEquals("1000", st.supportCode)

        val mStart = String(CanonIvecProtocol.startMaintenanceJob(), StandardCharsets.UTF_8)
        assertTrue(mStart.contains("""servicetype="maintenance""""))
        assertTrue(mStart.contains("<ivec:jobID>00000002</ivec:jobID>"))
        val mTest = String(CanonIvecProtocol.testPrintNozzleCheck(), StandardCharsets.UTF_8)
        assertTrue(mTest.contains("<ivec:operation>TestPrint</ivec:operation>"))
        assertTrue(mTest.contains("<ivec:type>nozzle_check</ivec:type>"))
        val mEnd = String(CanonIvecProtocol.endMaintenanceJob(), StandardCharsets.UTF_8)
        assertTrue(mEnd.contains("<ivec:operation>EndJob</ivec:operation>"))
    }

    @Test
    fun `resolveEncodeDpi forces 600 DPI for Canon IVEC or unverified IPP`() {
        assertEquals(QualityMode.HIGH_600, PrintOptions().quality)
        assertEquals(600, DocumentPrintPipeline.resolveEncodeDpi(PrinterSnapshot(), PrintOptions()))
        val fastOpts = PrintOptions(quality = QualityMode.FAST_300, transport = TransportPreference.AUTO)
        assertEquals(600, DocumentPrintPipeline.resolveEncodeDpi(PrinterSnapshot(), fastOpts))
        assertEquals(
            600,
            DocumentPrintPipeline.resolveEncodeDpi(
                PrinterSnapshot(ippVerified = true, supportedResolutions = listOf(600)),
                fastOpts
            )
        )
        assertEquals(
            300,
            DocumentPrintPipeline.resolveEncodeDpi(
                PrinterSnapshot(ippVerified = true, supportedResolutions = listOf(300, 600)),
                fastOpts
            )
        )
        assertEquals(
            600,
            DocumentPrintPipeline.resolveEncodeDpi(
                PrinterSnapshot(ippVerified = true, supportedResolutions = listOf(300, 600)),
                fastOpts.copy(transport = TransportPreference.CANON_IVEC)
            )
        )
        assertEquals(
            600,
            DocumentPrintPipeline.resolveEncodeDpi(
                PrinterSnapshot(ippVerified = true, supportedResolutions = listOf(300, 600)),
                fastOpts.copy(transport = TransportPreference.SHRIKE_WIFI)
            )
        )
    }

    @Test
    fun `lan discovery parses shrike healthz payload and ignores non-shrike servers`() {
        val shrikeJson = """
            {
              "ok": true,
              "service": "canon-g2770-shrike",
              "fw_version": "1.1.0-shrike-fi",
              "device_id": "device1",
              "ip": "192.168.1.12",
              "rssi": -41,
              "stream_port": 9102,
              "printer_connected": true,
              "usb_vid_pid": "04a9:18f5",
              "iface_proto": 2,
              "device_id_str": "MFG:Canon;MDL:G2070 series;",
              "paper_empty": false,
              "port_error": false
            }
        """.trimIndent()
        val parsed = LanDiscovery.parseShrikeHealthJson("192.168.1.12", 9101, shrikeJson)
        assertNotNull(parsed)
        assertEquals("192.168.1.12", parsed!!.host)
        assertEquals(9102, parsed.streamPort)
        assertTrue(parsed.printerConnected)
        assertEquals(2, parsed.ifaceProto)
        assertEquals("Canon G2070 series", parsed.printerName)
        assertFalse(parsed.paperEmpty)

        val relayJson = """{"ok": true, "service": "relay"}"""
        assertNull(LanDiscovery.parseShrikeHealthJson("192.168.1.6", 9101, relayJson))
    }

    @Test
    fun `pdf header magic byte detection handles extensionless streams`() {
        assertTrue(DocumentPrintPipeline.isPdfHeaderBytes("%PDF-1.7\n".toByteArray(StandardCharsets.US_ASCII)))
        assertFalse(DocumentPrintPipeline.isPdfHeaderBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00)))
        assertFalse(DocumentPrintPipeline.isPdfHeaderBytes("%PDF".toByteArray(StandardCharsets.US_ASCII)))
    }

    @Test
    fun `ivec status classifier flags blocking hardware errors without false positives`() {
        val okXml = """<cmd><ivec:contents><ivec:response>OK</ivec:response><ivec:operation_state>running</ivec:operation_state></ivec:contents></cmd>"""
        val (okLog, okErr) = CanonIvecProtocol.inspectStatusReply(okXml.toByteArray(StandardCharsets.UTF_8))
        assertNotNull(okLog)
        assertNull(okErr)

        val emptyXml = """<cmd><ivec:contents><ivec:operation_state>stopped</ivec:operation_state><ivec:detail>media_empty</ivec:detail><ivec:supportCode>1000</ivec:supportCode></ivec:contents></cmd>"""
        val (_, paperErr) = CanonIvecProtocol.inspectStatusReply(emptyXml.toByteArray(StandardCharsets.UTF_8))
        assertTrue(paperErr?.contains("out of paper", ignoreCase = true) == true)
        assertTrue(paperErr?.contains("1000") == true)

        val coverXml = """<cmd><ivec:contents><ivec:status>NG</ivec:status><ivec:detail>cover_open</ivec:detail><ivec:supportCode>1200</ivec:supportCode></ivec:contents></cmd>"""
        val (_, coverErr) = CanonIvecProtocol.inspectStatusReply(coverXml.toByteArray(StandardCharsets.UTF_8))
        assertTrue(coverErr?.contains("cover is open", ignoreCase = true) == true)

        val jamXml = """<cmd><ivec:contents><ivec:operation_state>stopped</ivec:operation_state><ivec:detail>paper_jam</ivec:detail><ivec:supportCode>1300</ivec:supportCode></ivec:contents></cmd>"""
        val (_, jamErr) = CanonIvecProtocol.inspectStatusReply(jamXml.toByteArray(StandardCharsets.UTF_8))
        assertTrue(jamErr?.contains("jam", ignoreCase = true) == true)

        val busyHealth = """{"ok":true,"service":"canon-g2770-shrike","fw_version":"1.1.4-shrike-fi","printer_connected":true,"paper_empty":true,"port_error":true,"job_active":true}"""
        val h = LanDiscovery.parseShrikeHealthJson("192.168.1.9", 9101, busyHealth)
        assertNotNull(h)
        assertTrue(h!!.paperEmpty)
        assertTrue(h.portError)
        assertTrue(h.jobActive)
    }

    @Test
    fun `job history json roundtrips safely across app restarts`() {
        val items = listOf(
            PrintJobHistoryItem(
                id = "job-1",
                title = "Ticket.pdf",
                transportUsed = "Shrike-Fi Wi-Fi",
                summary = "A4 · Color · All · ×1",
                bytesSent = 102400L,
                status = "done",
                detail = "Printed via Shrike-Fi",
                timestampMs = 1700000000000L
            )
        )
        val encoded = PrintStateStore.encodeHistoryJson(items)
        val decoded = PrintStateStore.decodeHistoryJson(encoded)
        assertEquals(items, decoded)
        assertTrue(PrintStateStore.decodeHistoryJson("not-json").isEmpty())
    }
}
