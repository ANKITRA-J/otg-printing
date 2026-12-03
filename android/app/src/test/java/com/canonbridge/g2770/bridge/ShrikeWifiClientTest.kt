package com.canonbridge.g2770.bridge

import com.canonbridge.g2770.model.PrintOptions
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShrikeWifiClientTest {
    companion object {
        private const val OP_DATA = 0x01
        private const val OP_END = 0x02
        private const val OP_DONE = 0x03
        private const val OP_USB_IN = 0x04
        private const val OP_SOFT_RESET = 0x06
        private const val OP_FLUSH_IN = 0x07
    }

    private fun statusFor(port: Int) = LanDiscovery.ShrikeBridgeStatus(
        host = "127.0.0.1",
        streamPort = port,
        printerConnected = true,
        ifaceProto = 2
    )

    private fun makeTempPageFile(prefix: String, sizeBytes: Int = 256): File {
        val f = File.createTempFile(prefix, ".pwg")
        f.writeBytes(ByteArray(sizeBytes) { (it % 127).toByte() })
        return f
    }

    private fun writeServerFrame(out: DataOutputStream, op: Int, payload: ByteArray = ByteArray(0)) {
        out.writeByte(op)
        out.writeInt(payload.size)
        if (payload.isNotEmpty()) out.write(payload)
        out.flush()
    }

    @Test
    fun `multi-page ivec stream records sequential page checkpoints and completes`() = runBlocking {
        val page1 = makeTempPageFile("p1_")
        val page2 = makeTempPageFile("p2_")
        val combined = makeTempPageFile("comb_", 512)
        val seenOps = Collections.synchronizedList(mutableListOf<Int>())

        val server = ServerSocket(0)
        val srvThread = Thread {
            server.accept().use { sock ->
                val inp = DataInputStream(sock.getInputStream())
                val out = DataOutputStream(sock.getOutputStream())
                while (true) {
                    val op = try {
                        inp.readUnsignedByte()
                    } catch (_: EOFException) {
                        break
                    }
                    val len = inp.readInt()
                    val buf = ByteArray(len)
                    if (len > 0) inp.readFully(buf)
                    seenOps.add(op)
                    when (op) {
                        OP_FLUSH_IN -> writeServerFrame(out, OP_DONE)
                        OP_END -> {
                            writeServerFrame(out, OP_DONE)
                            break
                        }
                    }
                }
            }
        }
        srvThread.start()

        try {
            val pagesSent = mutableListOf<Int>()
            val res = ShrikeWifiClient.printPwgJob(
                status = statusFor(server.localPort),
                jobTitle = "Test 2p",
                pwgFile = combined,
                pageFiles = listOf(page1, page2),
                options = PrintOptions(),
                cancelFlag = AtomicBoolean(false),
                onLog = {},
                onPageSent = { pagesSent.add(it) },
                onProgress = { _, _, _ -> }
            )
            srvThread.join(3000)
            assertTrue("Expected printPwgJob success, got: ${res.exceptionOrNull()}", res.isSuccess)
            assertEquals(listOf(0, 1), pagesSent)
            assertTrue(seenOps.contains(OP_FLUSH_IN))
            assertEquals(OP_END, seenOps.last())
        } finally {
            server.close()
            page1.delete()
            page2.delete()
            combined.delete()
        }
    }

    @Test
    fun `ivec paper out reply on page 2 aborts early and preserves page 0 checkpoint`() = runBlocking {
        val page1 = makeTempPageFile("p1_")
        val page2 = makeTempPageFile("p2_")
        val combined = makeTempPageFile("comb_", 512)
        val resetReceived = AtomicBoolean(false)

        val server = ServerSocket(0)
        val srvThread = Thread {
            server.accept().use { sock ->
                val inp = DataInputStream(sock.getInputStream())
                val out = DataOutputStream(sock.getOutputStream())
                var flushCount = 0
                while (true) {
                    val op = try {
                        inp.readUnsignedByte()
                    } catch (_: EOFException) {
                        break
                    }
                    val len = inp.readInt()
                    val buf = ByteArray(len)
                    if (len > 0) inp.readFully(buf)
                    when (op) {
                        OP_FLUSH_IN -> {
                            flushCount++
                            writeServerFrame(out, OP_DONE)
                        }
                        OP_END -> {
                            val errXml = """<cmd><ivec:contents><ivec:operation_state>stopped</ivec:operation_state><ivec:detail>media_empty</ivec:detail><ivec:supportCode>1000</ivec:supportCode></ivec:contents></cmd>"""
                                .toByteArray(StandardCharsets.UTF_8)
                            writeServerFrame(out, OP_USB_IN, errXml)
                            writeServerFrame(out, OP_DONE)
                        }
                        OP_SOFT_RESET -> {
                            resetReceived.set(true)
                            break
                        }
                    }
                }
            }
        }
        srvThread.start()

        try {
            val pagesSent = mutableListOf<Int>()
            val res = ShrikeWifiClient.printPwgJob(
                status = statusFor(server.localPort),
                jobTitle = "PaperOutJob",
                pwgFile = combined,
                pageFiles = listOf(page1, page2),
                options = PrintOptions(),
                cancelFlag = AtomicBoolean(false),
                onLog = {},
                onPageSent = { pagesSent.add(it) },
                onProgress = { _, _, _ -> }
            )
            srvThread.join(3000)
            assertTrue(res.isFailure)
            assertTrue(res.exceptionOrNull()?.message?.contains("out of paper", ignoreCase = true) == true)
            assertTrue("Expected OP_SOFT_RESET after abort", resetReceived.get())
            assertEquals(listOf(0), pagesSent)
        } finally {
            server.close()
            page1.delete()
            page2.delete()
            combined.delete()
        }
    }

    @Test
    fun `concurrent shrike wifi jobs serialize cleanly via streamMutex`() = runBlocking {
        val p1 = makeTempPageFile("c1_")
        val p2 = makeTempPageFile("c2_")
        val activeClients = AtomicInteger(0)
        val maxConcurrent = AtomicInteger(0)

        val server = ServerSocket(0)
        val srvThread = Thread {
            repeat(2) {
                server.accept().use { sock ->
                    val cur = activeClients.incrementAndGet()
                    maxConcurrent.updateAndGet { prev -> maxOf(prev, cur) }
                    Thread.sleep(60)
                    val inp = DataInputStream(sock.getInputStream())
                    val out = DataOutputStream(sock.getOutputStream())
                    while (true) {
                        val op = try {
                            inp.readUnsignedByte()
                        } catch (_: EOFException) {
                            break
                        }
                        val len = inp.readInt()
                        if (len > 0) inp.readFully(ByteArray(len))
                        if (op == OP_END) {
                            writeServerFrame(out, OP_DONE)
                            break
                        }
                    }
                    activeClients.decrementAndGet()
                }
            }
        }
        srvThread.start()

        try {
            val st = statusFor(server.localPort)
            val j1 = async {
                ShrikeWifiClient.printPwgJob(st, "Job1", p1, listOf(p1), PrintOptions(), AtomicBoolean(false), {}) { _, _, _ -> }
            }
            val j2 = async {
                ShrikeWifiClient.printPwgJob(st, "Job2", p2, listOf(p2), PrintOptions(), AtomicBoolean(false), {}) { _, _, _ -> }
            }
            assertTrue(j1.await().isSuccess)
            assertTrue(j2.await().isSuccess)
            srvThread.join(3000)
            assertEquals("Expected serialized jobs without overlap", 1, maxConcurrent.get())
        } finally {
            server.close()
            p1.delete()
            p2.delete()
        }
    }

    @Test
    fun `mid-stream cancellation sends OP_SOFT_RESET frame`() = runBlocking {
        val bigPage = makeTempPageFile("cancel_", 32768)
        val resetSeen = AtomicBoolean(false)
        val cancelFlag = AtomicBoolean(false)

        val server = ServerSocket(0)
        val srvThread = Thread {
            server.accept().use { sock ->
                val inp = DataInputStream(sock.getInputStream())
                while (true) {
                    val op = try {
                        inp.readUnsignedByte()
                    } catch (_: EOFException) {
                        break
                    }
                    val len = inp.readInt()
                    if (len > 0) inp.readFully(ByteArray(len))
                    if (op == OP_SOFT_RESET) {
                        resetSeen.set(true)
                        break
                    }
                }
            }
        }
        srvThread.start()

        try {
            val res = ShrikeWifiClient.printPwgJob(
                status = statusFor(server.localPort),
                jobTitle = "CancelJob",
                pwgFile = bigPage,
                pageFiles = listOf(bigPage),
                options = PrintOptions(),
                cancelFlag = cancelFlag,
                onLog = {},
                onProgress = { sent, _, _ ->
                    if (sent > 0L) cancelFlag.set(true)
                }
            )
            srvThread.join(3000)
            assertTrue(res.isFailure)
            assertTrue("Expected OP_SOFT_RESET on cancel", resetSeen.get())
        } finally {
            server.close()
            bigPage.delete()
        }
    }
}
