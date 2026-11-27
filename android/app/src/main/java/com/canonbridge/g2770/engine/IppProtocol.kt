package com.canonbridge.g2770.engine

import com.canonbridge.g2770.model.PrintOptions
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

/**
 * Pure-Kotlin binary IPP/2.0 encoder & parser for driverless IPP-over-USB (USB Class 7/1/4).
 */
object IppProtocol {
    private const val VERSION_MAJOR: Byte = 2
    private const val VERSION_MINOR: Byte = 0

    const val OP_PRINT_JOB: Short = 0x0002
    const val OP_VALIDATE_JOB: Short = 0x0004
    const val OP_CANCEL_JOB: Short = 0x0008
    const val OP_GET_PRINTER_ATTRIBUTES: Short = 0x000B

    private const val TAG_OPERATION_ATTRS: Byte = 0x01
    private const val TAG_JOB_ATTRS: Byte = 0x02
    private const val TAG_END_OF_ATTRS: Byte = 0x03
    private const val TAG_PRINTER_ATTRS: Byte = 0x04

    private const val TAG_INTEGER: Byte = 0x21
    private const val TAG_BOOLEAN: Byte = 0x22
    private const val TAG_ENUM: Byte = 0x23
    private const val TAG_RESOLUTION: Byte = 0x32
    private const val TAG_CHARSET: Byte = 0x47
    private const val TAG_NATURAL_LANG: Byte = 0x48
    private const val TAG_MIME_MEDIA_TYPE: Byte = 0x49
    private const val TAG_TEXT_WITHOUT_LANG: Byte = 0x41
    private const val TAG_NAME_WITHOUT_LANG: Byte = 0x42
    private const val TAG_KEYWORD: Byte = 0x44
    private const val TAG_URI: Byte = 0x45

    data class IppResponse(
        val versionMajor: Int,
        val versionMinor: Int,
        val statusCode: Int,
        val requestId: Int,
        val attributes: Map<String, List<Any>>
    ) {
        val isOk: Boolean get() = statusCode in 0x0000..0x00FF

        fun firstString(key: String): String =
            attributes[key]?.firstOrNull()?.toString() ?: ""

        fun stringList(key: String): List<String> =
            attributes[key]?.map { it.toString() } ?: emptyList()

        fun intList(key: String): List<Int> =
            attributes[key]?.mapNotNull { (it as? Number)?.toInt() } ?: emptyList()
    }

    fun encodeGetPrinterAttributesRequest(
        printerUri: String = "ipp://localhost/ipp/print",
        requestId: Int = 1
    ): ByteArray {
        val out = ByteArrayOutputStream(512)
        writeHeader(out, OP_GET_PRINTER_ATTRIBUTES, requestId)
        out.write(TAG_OPERATION_ATTRS.toInt())
        writeAttr(out, TAG_CHARSET, "attributes-charset", "utf-8")
        writeAttr(out, TAG_NATURAL_LANG, "attributes-natural-language", "en")
        writeAttr(out, TAG_URI, "printer-uri", printerUri)

        val requested = listOf(
            "printer-state",
            "printer-state-reasons",
            "printer-make-and-model",
            "document-format-supported",
            "pwg-raster-document-resolution-supported",
            "pwg-raster-document-type-supported",
            "media-supported",
            "media-default",
            "color-supported",
            "marker-names",
            "marker-levels"
        )
        requested.forEachIndexed { idx, name ->
            writeAttr(out, TAG_KEYWORD, if (idx == 0) "requested-attributes" else "", name)
        }
        out.write(TAG_END_OF_ATTRS.toInt())
        return out.toByteArray()
    }

    fun encodeValidateJobRequest(
        jobName: String,
        options: PrintOptions,
        documentFormat: String = "image/pwg-raster",
        printerUri: String = "ipp://localhost/ipp/print",
        requestId: Int = 2
    ): ByteArray = encodeJobOperation(OP_VALIDATE_JOB, jobName, options, documentFormat, printerUri, requestId)

    fun encodePrintJobHeader(
        jobName: String,
        options: PrintOptions,
        documentFormat: String = "image/pwg-raster",
        printerUri: String = "ipp://localhost/ipp/print",
        requestId: Int = 3
    ): ByteArray = encodeJobOperation(OP_PRINT_JOB, jobName, options, documentFormat, printerUri, requestId)

    private fun encodeJobOperation(
        opCode: Short,
        jobName: String,
        options: PrintOptions,
        documentFormat: String,
        printerUri: String,
        requestId: Int
    ): ByteArray {
        val out = ByteArrayOutputStream(512)
        writeHeader(out, opCode, requestId)
        out.write(TAG_OPERATION_ATTRS.toInt())
        writeAttr(out, TAG_CHARSET, "attributes-charset", "utf-8")
        writeAttr(out, TAG_NATURAL_LANG, "attributes-natural-language", "en")
        writeAttr(out, TAG_URI, "printer-uri", printerUri)
        writeAttr(out, TAG_NAME_WITHOUT_LANG, "requesting-user-name", "android")
        writeAttr(out, TAG_NAME_WITHOUT_LANG, "job-name", jobName.take(64).ifBlank { "PrintJob" })
        writeAttr(out, TAG_MIME_MEDIA_TYPE, "document-format", documentFormat)

        out.write(TAG_JOB_ATTRS.toInt())
        writeIntAttr(out, TAG_INTEGER, "copies", options.copies.coerceIn(1, 20))
        writeAttr(out, TAG_KEYWORD, "media", options.paperSize.pwgMedia)
        writeAttr(out, TAG_KEYWORD, "print-color-mode", options.colorMode.ippColorMode)
        writeIntAttr(out, TAG_ENUM, "print-quality", options.quality.ippQuality)
        writeAttr(out, TAG_KEYWORD, "sides", "one-sided")

        out.write(TAG_END_OF_ATTRS.toInt())
        return out.toByteArray()
    }

    fun encodeCancelJobRequest(
        jobId: Int,
        printerUri: String = "ipp://localhost/ipp/print",
        requestId: Int = 3
    ): ByteArray {
        val out = ByteArrayOutputStream(256)
        writeHeader(out, OP_CANCEL_JOB, requestId)
        out.write(TAG_OPERATION_ATTRS.toInt())
        writeAttr(out, TAG_CHARSET, "attributes-charset", "utf-8")
        writeAttr(out, TAG_NATURAL_LANG, "attributes-natural-language", "en")
        writeAttr(out, TAG_URI, "printer-uri", printerUri)
        writeIntAttr(out, TAG_INTEGER, "job-id", jobId)
        out.write(TAG_END_OF_ATTRS.toInt())
        return out.toByteArray()
    }

    fun parseResponse(data: ByteArray): IppResponse {
        require(data.size >= 8) { "Truncated IPP response (${data.size} bytes)" }
        val bb = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN)
        val verMajor = bb.get().toInt() and 0xFF
        val verMinor = bb.get().toInt() and 0xFF
        val statusCode = bb.getShort().toInt() and 0xFFFF
        val requestId = bb.getInt()

        val attrs = LinkedHashMap<String, MutableList<Any>>()
        var currentName = ""

        while (bb.hasRemaining()) {
            val tag = bb.get()
            if (tag == TAG_END_OF_ATTRS) break
            if (tag in 0x00..0x0F) {
                // Delimiter tag
                currentName = ""
                continue
            }
            if (bb.remaining() < 4) break
            val nameLen = bb.getShort().toInt() and 0xFFFF
            if (bb.remaining() < nameLen + 2) break
            val nameBytes = ByteArray(nameLen)
            bb.get(nameBytes)
            val name = String(nameBytes, StandardCharsets.UTF_8)
            if (name.isNotEmpty()) currentName = name

            val valLen = bb.getShort().toInt() and 0xFFFF
            if (bb.remaining() < valLen) break
            val valBytes = ByteArray(valLen)
            bb.get(valBytes)

            val parsed: Any = when (tag) {
                TAG_INTEGER, TAG_ENUM -> {
                    if (valBytes.size == 4) ByteBuffer.wrap(valBytes).order(ByteOrder.BIG_ENDIAN).int else 0
                }
                TAG_BOOLEAN -> valBytes.isNotEmpty() && valBytes[0].toInt() != 0
                TAG_RESOLUTION -> {
                    if (valBytes.size == 9) {
                        val rbb = ByteBuffer.wrap(valBytes).order(ByteOrder.BIG_ENDIAN)
                        val x = rbb.int
                        rbb.int
                        x
                    } else 300
                }
                else -> String(valBytes, StandardCharsets.UTF_8)
            }
            if (currentName.isNotEmpty()) {
                attrs.getOrPut(currentName) { mutableListOf() }.add(parsed)
            }
        }
        return IppResponse(verMajor, verMinor, statusCode, requestId, attrs)
    }

    private fun writeHeader(out: ByteArrayOutputStream, opCode: Short, requestId: Int) {
        out.write(VERSION_MAJOR.toInt())
        out.write(VERSION_MINOR.toInt())
        out.write((opCode.toInt() ushr 8) and 0xFF)
        out.write(opCode.toInt() and 0xFF)
        writeInt(out, requestId)
    }

    private fun writeAttr(out: ByteArrayOutputStream, tag: Byte, name: String, value: String) {
        val nameBytes = name.toByteArray(StandardCharsets.UTF_8)
        val valBytes = value.toByteArray(StandardCharsets.UTF_8)
        out.write(tag.toInt())
        writeShort(out, nameBytes.size)
        out.write(nameBytes)
        writeShort(out, valBytes.size)
        out.write(valBytes)
    }

    private fun writeIntAttr(out: ByteArrayOutputStream, tag: Byte, name: String, value: Int) {
        val nameBytes = name.toByteArray(StandardCharsets.UTF_8)
        out.write(tag.toInt())
        writeShort(out, nameBytes.size)
        out.write(nameBytes)
        writeShort(out, 4)
        writeInt(out, value)
    }

    private fun writeShort(out: ByteArrayOutputStream, v: Int) {
        out.write((v ushr 8) and 0xFF)
        out.write(v and 0xFF)
    }

    private fun writeInt(out: ByteArrayOutputStream, v: Int) {
        out.write((v ushr 24) and 0xFF)
        out.write((v ushr 16) and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write(v and 0xFF)
    }
}
