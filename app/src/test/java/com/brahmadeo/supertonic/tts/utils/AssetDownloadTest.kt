package com.brahmadeo.supertonic.tts.utils

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.nio.file.Files
import kotlin.concurrent.thread

/** The download of a model file that has a second source. */
class AssetDownloadTest {
    private val dir: File = Files.createTempDirectory("assets").toFile()
    private val target = File(dir, "model.onnx").apply { writeText("old") }
    private val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    private val sha256OfGood = "770e607624d689265ca6c44884d0807d9b054d23c473c106c72be9de08b7376c"

    @Before fun start() {
        val files = mapOf("/good" to "good", "/damaged" to "evil")
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = try { server.accept() } catch (_: SocketException) { break }
                socket.use {
                    val request = it.getInputStream().bufferedReader().lineSequence().takeWhile { line -> line.isNotEmpty() }.toList()
                    val body = files[request.first().split(" ")[1]]
                    val status = if (body != null) "200 OK" else "404 Not Found"
                    it.getOutputStream().write("HTTP/1.1 $status\r\nContent-Length: ${body.orEmpty().length}\r\nConnection: close\r\n\r\n${body.orEmpty()}".toByteArray())
                }
            }
        }
    }

    @After fun stop() {
        server.close()
        dir.deleteRecursively()
    }

    private fun download(vararg paths: String) = runBlocking {
        AssetManager.downloadFile(paths.map { "http://127.0.0.1:${server.localPort}$it" }, target, sha256OfGood) {}
    }

    @Test fun missing_first_source_falls_back_to_the_second() {
        download("/missing", "/good")
        assertEquals("good", target.readText())
    }

    @Test fun damaged_file_is_not_used() {
        download("/damaged", "/good")
        assertEquals("good", target.readText())
    }

    @Test fun old_file_stays_when_every_source_fails() {
        assertThrows(IOException::class.java) { download("/missing", "/damaged") }
        assertEquals("old", target.readText())
        assertFalse(dir.listFiles()!!.any { it.name.endsWith(".part") })
    }
}
