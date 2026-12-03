package com.canonbridge.g2770.engine

import com.canonbridge.g2770.model.PrintOptions
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Canon IVEC XML framing verified against Canon cnijfilter2-source-6.81-1 (rastertocanonij/tocanonij)
 * for direct USB Class 7/1/2 bidirectional communication.
 */
object CanonIvecProtocol {
    const val DEFAULT_JOB_ID = "00000002"

    data class IvecStatus(
        val operationState: String = "unknown",
        val status: String = "unknown",
        val detail: String = "",
        val supportCode: String = ""
    )

    fun startJob(jobId: String = DEFAULT_JOB_ID, jobName: String = "AndroidPrint"): ByteArray {
        val safeName = xmlEscape(jobName.take(40)).replace("]]>", "]] ")
        val xml = """<?xml version="1.0" encoding="utf-8" ?><cmd xmlns:ivec="http://www.canon.com/ns/cmd/2008/07/common/" xmlns:vcn="http://www.canon.com/ns/cmd/2008/07/canon/"><ivec:contents><ivec:operation>StartJob</ivec:operation><ivec:param_set servicetype="print"><ivec:jobID>$jobId</ivec:jobID><ivec:bidi>0</ivec:bidi><vcn:forcepmdetection>OFF</vcn:forcepmdetection><ivec:jobname/><ivec:username/><ivec:computername/><ivec:job_description><![CDATA[$safeName]]></ivec:job_description><vcn:host_environment>linux</vcn:host_environment></ivec:param_set></ivec:contents></cmd>"""
        return xml.toByteArray(StandardCharsets.UTF_8)
    }

    fun setJobConfiguration(jobId: String = DEFAULT_JOB_ID, now: Date = Date()): ByteArray {
        val fmt = SimpleDateFormat("yyyyMMddHHmmss", Locale.US).format(now)
        val xml = """<?xml version="1.0" encoding="utf-8"?><cmd xmlns:ivec="http://www.canon.com/ns/cmd/2008/07/common/"><ivec:contents><ivec:operation>SetJobConfiguration</ivec:operation><ivec:param_set servicetype="print"><ivec:jobID>$jobId</ivec:jobID><ivec:mismatch_mode>none</ivec:mismatch_mode><ivec:datetime>$fmt</ivec:datetime></ivec:param_set></ivec:contents></cmd>"""
        return xml.toByteArray(StandardCharsets.UTF_8)
    }

    fun setConfiguration(jobId: String = DEFAULT_JOB_ID, options: PrintOptions): ByteArray {
        val borderless = if (options.paperSize.borderless) "ON" else "OFF"
        val xml = """<?xml version="1.0" encoding="utf-8" ?><cmd xmlns:ivec="http://www.canon.com/ns/cmd/2008/07/common/"><ivec:contents><ivec:operation>SetConfiguration</ivec:operation><ivec:param_set servicetype="print"><ivec:jobID>$jobId</ivec:jobID><ivec:papersize>${options.paperSize.pwgMedia}</ivec:papersize><ivec:papertype>${options.mediaType.canonIvecType}</ivec:papertype><ivec:borderlessprint>$borderless</ivec:borderlessprint><ivec:printcolormode>${options.colorMode.ivecColorMode}</ivec:printcolormode><ivec:duplexprint>OFF</ivec:duplexprint></ivec:param_set></ivec:contents></cmd>"""
        return xml.toByteArray(StandardCharsets.UTF_8)
    }

    fun setPageConfiguration(jobId: String = DEFAULT_JOB_ID, hasNextPage: Boolean): ByteArray {
        val next = if (hasNextPage) "ON" else "OFF"
        val xml = """<?xml version="1.0" encoding="utf-8" ?><cmd xmlns:ivec="http://www.canon.com/ns/cmd/2008/07/common/" xmlns:vcn="http://www.canon.com/ns/cmd/2008/07/canon/"><ivec:contents><ivec:operation>VendorCmd</ivec:operation><ivec:param_set servicetype="print"><ivec:jobID>$jobId</ivec:jobID><vcn:ijoperation>SetPageConfiguration</vcn:ijoperation><vcn:nextpage>$next</vcn:nextpage></ivec:param_set></ivec:contents></cmd>"""
        return xml.toByteArray(StandardCharsets.UTF_8)
    }

    fun sendDataHeader(jobId: String = DEFAULT_JOB_ID, dataSize: Long): ByteArray {
        val xml = """<?xml version="1.0" encoding="utf-8" ?><cmd xmlns:ivec="http://www.canon.com/ns/cmd/2008/07/common/"><ivec:contents><ivec:operation>SendData</ivec:operation><ivec:param_set servicetype="print"><ivec:jobID>$jobId</ivec:jobID><ivec:format>PWGRaster</ivec:format><ivec:datasize>$dataSize</ivec:datasize></ivec:param_set></ivec:contents></cmd>"""
        return xml.toByteArray(StandardCharsets.UTF_8)
    }

    fun endJob(jobId: String = DEFAULT_JOB_ID): ByteArray {
        val xml = """<?xml version="1.0" encoding="utf-8" ?><cmd xmlns:ivec="http://www.canon.com/ns/cmd/2008/07/common/"><ivec:contents><ivec:operation>EndJob</ivec:operation><ivec:param_set servicetype="print"><ivec:jobID>$jobId</ivec:jobID></ivec:param_set></ivec:contents></cmd>"""
        return xml.toByteArray(StandardCharsets.UTF_8)
    }

    /**
     * Official Canon IVEC maintenance job sequence verified against cnijfilter2 cmdtocanonij3
     * and canong2070.ppd (#CNIJ-IVEC-CAPABILITY-MAINTENANCE).
     */
    fun startMaintenanceJob(jobId: String = DEFAULT_JOB_ID): ByteArray {
        val xml = """<?xml version="1.0" encoding="utf-8" ?><cmd xmlns:ivec="http://www.canon.com/ns/cmd/2008/07/common/" xmlns:vcn="http://www.canon.com/ns/cmd/2008/07/canon/"><ivec:contents><ivec:operation>StartJob</ivec:operation><ivec:param_set servicetype="maintenance"><ivec:jobID>$jobId</ivec:jobID><ivec:bidi>0</ivec:bidi><vcn:host_environment>linux</vcn:host_environment></ivec:param_set></ivec:contents></cmd>"""
        return xml.toByteArray(StandardCharsets.UTF_8)
    }

    fun setMaintenanceJobConfiguration(jobId: String = DEFAULT_JOB_ID, now: Date = Date()): ByteArray {
        val fmt = SimpleDateFormat("yyyyMMddHHmmss", Locale.US).format(now)
        val xml = """<?xml version="1.0" encoding="utf-8" ?><cmd xmlns:ivec="http://www.canon.com/ns/cmd/2008/07/common/" xmlns:vcn="http://www.canon.com/ns/cmd/2008/07/canon/"><ivec:contents><ivec:operation>SetJobConfiguration</ivec:operation><ivec:param_set servicetype="maintenance"><ivec:jobID>$jobId</ivec:jobID><ivec:datetime>$fmt</ivec:datetime></ivec:param_set></ivec:contents></cmd>"""
        return xml.toByteArray(StandardCharsets.UTF_8)
    }

    fun testPrintNozzleCheck(jobId: String = DEFAULT_JOB_ID): ByteArray {
        val xml = """<?xml version="1.0" encoding="utf-8"?><cmd xmlns:ivec="http://www.canon.com/ns/cmd/2008/07/common/"><ivec:contents><ivec:operation>TestPrint</ivec:operation><ivec:param_set servicetype="maintenance"><ivec:type>nozzle_check</ivec:type><ivec:jobID>$jobId</ivec:jobID></ivec:param_set></ivec:contents></cmd>"""
        return xml.toByteArray(StandardCharsets.UTF_8)
    }

    fun endMaintenanceJob(jobId: String = DEFAULT_JOB_ID): ByteArray {
        val xml = """<?xml version="1.0" encoding="utf-8" ?><cmd xmlns:ivec="http://www.canon.com/ns/cmd/2008/07/common/"><ivec:contents><ivec:operation>EndJob</ivec:operation><ivec:param_set servicetype="maintenance"><ivec:jobID>$jobId</ivec:jobID></ivec:param_set></ivec:contents></cmd>"""
        return xml.toByteArray(StandardCharsets.UTF_8)
    }

    fun parseStatusXml(raw: ByteArray): IvecStatus {
        val text = String(raw, StandardCharsets.UTF_8)
        val opState = extractTag(text, "operation_state")
            ?: extractTag(text, "response")
            ?: "unknown"
        val status = extractTag(text, "status") ?: extractTag(text, "operation") ?: opState
        val detail = extractTag(text, "statusDetail")
            ?: extractTag(text, "response_detail")
            ?: extractTag(text, "detail")
            ?: ""
        val code = extractTag(text, "supportCode") ?: extractTag(text, "errorCode") ?: ""
        return IvecStatus(
            operationState = opState.lowercase(Locale.US),
            status = status.lowercase(Locale.US),
            detail = detail.lowercase(Locale.US),
            supportCode = code
        )
    }

    fun fatalErrorReason(st: IvecStatus): String? {
        val detailLow = st.detail.lowercase(Locale.US)
        val opLow = st.operationState.lowercase(Locale.US)
        val stLow = st.status.lowercase(Locale.US)
        val code = st.supportCode.trim()

        val explicitError = opLow in setOf("ng", "stopped", "error", "aborted", "canceled") ||
            stLow == "ng" ||
            "media_empty" in detailLow ||
            "paper_out" in detailLow ||
            "paper_jam" in detailLow ||
            "media_jam" in detailLow ||
            "cover_open" in detailLow ||
            "door_open" in detailLow ||
            "hardware_error" in detailLow ||
            "service_call" in detailLow ||
            "not_support" in detailLow ||
            code in setOf("1000", "1200", "1300", "1303", "1304")
        if (!explicitError) return null

        return when {
            code == "1000" || "media_empty" in detailLow || "paper_out" in detailLow ->
                "Printer out of paper (Support Code ${code.ifBlank { "1000" }})"
            code == "1200" || "cover_open" in detailLow || "door_open" in detailLow ->
                "Printer cover is open (Support Code ${code.ifBlank { "1200" }})"
            code.startsWith("13") || "paper_jam" in detailLow || "media_jam" in detailLow ->
                "Paper jam detected (Support Code ${code.ifBlank { "1300" }})"
            else -> {
                val parts = buildList {
                    if (detailLow.isNotBlank() && detailLow != "unknown") add(detailLow)
                    if (code.isNotBlank()) add("code $code")
                    if (isEmpty() && opLow != "unknown") add(opLow)
                }
                "Printer reported error: ${parts.joinToString(" · ").ifBlank { "stopped" }}"
            }
        }
    }

    fun inspectStatusReply(raw: ByteArray): Pair<String?, String?> {
        val st = parseStatusXml(raw)
        val logMsg = if (st.supportCode.isNotBlank() || st.detail.isNotBlank() || st.operationState != "unknown") {
            "Printer IVEC: ${st.status} (${st.operationState}) ${st.detail} ${st.supportCode}".trim()
        } else {
            null
        }
        return logMsg to fatalErrorReason(st)
    }

    private fun extractTag(text: String, tag: String): String? {
        val m = Regex("""<(?:\w+:)?$tag[^>]*>(.*?)</(?:\w+:)?$tag>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(text)
        return m?.groupValues?.getOrNull(1)?.trim()
    }

    private fun xmlEscape(s: String): String =
        s.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
}
