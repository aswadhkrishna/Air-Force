package com.airforce.boost.shell

import com.airforce.boost.model.ShellResult
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

/**
 * Implements ADB Shell v2 framing ("shell,v2,raw:<cmd>") with fallback parsing for legacy "shell:" streams.
 *
 * Shell v2 wire packet format (AOSP packages/modules/adb/shell_protocol.h):
 *   [1 byte id] [4 bytes little-endian payload length] [payload bytes]
 *   id: 0=stdin, 1=stdout, 2=stderr, 3=exit (1-byte unsigned exit code), 4=close_stdin
 */
object AdbShellV2Protocol {
    const val ID_STDIN: Int = 0
    const val ID_STDOUT: Int = 1
    const val ID_STDERR: Int = 2
    const val ID_EXIT: Int = 3
    const val ID_CLOSE_STDIN: Int = 4
    const val ID_WINDOW_SIZE_CHANGE: Int = 5

    private const val HEADER_SIZE = 5
    private const val MAX_FRAME_BYTES = 16 * 1024 * 1024

    fun shellV2Destination(command: String): String = "shell,v2,raw:$command"

    fun legacyShellDestination(command: String, marker: String): String {
        val escaped = command.replace("'", "'\"'\"'")
        return "shell:sh -c '$escaped' 2>&1; printf '\\n$marker:%d\\n' \$?"
    }

    fun closeStdinPacket(): ByteArray = byteArrayOf(ID_CLOSE_STDIN.toByte(), 0, 0, 0, 0)

    fun encodePacket(id: Int, payload: ByteArray = ByteArray(0)): ByteArray {
        val buf = ByteBuffer.allocate(HEADER_SIZE + payload.size).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(id.toByte())
        buf.putInt(payload.size)
        if (payload.isNotEmpty()) {
            buf.put(payload)
        }
        return buf.array()
    }

    fun tryCloseStdin(outputStream: OutputStream) {
        try {
            outputStream.write(closeStdinPacket())
            outputStream.flush()
        } catch (_: IOException) {
            // Peer may have already closed the short-lived stream; reading stdout/exit still succeeds.
        }
    }

    @Throws(IOException::class)
    fun readShellV2Result(inputStream: InputStream): ShellResult {
        val stdoutOut = ByteArrayOutputStream()
        val stderrOut = ByteArrayOutputStream()
        var exitCode: Int? = null
        val header = ByteArray(HEADER_SIZE)

        while (true) {
            val firstByte = inputStream.read()
            if (firstByte == -1) {
                break
            }
            header[0] = firstByte.toByte()
            readFully(inputStream, header, 1, HEADER_SIZE - 1)

            val packetId = header[0].toInt() and 0xFF
            val payloadLength = ByteBuffer.wrap(header, 1, 4).order(ByteOrder.LITTLE_ENDIAN).int
            if (payloadLength < 0 || payloadLength > MAX_FRAME_BYTES) {
                throw IOException("Invalid Shell v2 packet length: $payloadLength")
            }

            val payload = if (payloadLength > 0) {
                ByteArray(payloadLength).also { buf ->
                    readFully(inputStream, buf, 0, payloadLength)
                }
            } else {
                ByteArray(0)
            }

            when (packetId) {
                ID_STDOUT -> if (payload.isNotEmpty()) stdoutOut.write(payload)
                ID_STDERR -> if (payload.isNotEmpty()) stderrOut.write(payload)
                ID_EXIT -> {
                    if (payload.isNotEmpty()) {
                        exitCode = payload[0].toInt() and 0xFF
                    }
                }
                else -> {
                    // Ignore unknown/control frame IDs cleanly
                }
            }
        }

        val stdoutText = stdoutOut.toString(StandardCharsets.UTF_8.name()).trimEnd()
        val stderrText = stderrOut.toString(StandardCharsets.UTF_8.name()).trimEnd()
        val resolvedExit = exitCode
        return if (resolvedExit != null) {
            ShellResult(exitCode = resolvedExit, stdout = stdoutText, stderr = stderrText)
        } else {
            val missingExitErr = listOf(stderrText, "ADB Shell v2 stream closed without exit status")
                .filter { it.isNotEmpty() }
                .joinToString("\n")
            ShellResult(exitCode = -1, stdout = stdoutText, stderr = missingExitErr)
        }
    }

    fun parseLegacyShellOutput(rawOutput: String, marker: String): ShellResult {
        val normalized = rawOutput.replace("\r\n", "\n")
        val lines = normalized.lines()
        val markerPrefix = "$marker:"
        val markerIdx = lines.indexOfLast { it.startsWith(markerPrefix) }
        if (markerIdx == -1) {
            return ShellResult(
                exitCode = -1,
                stdout = normalized.trimEnd(),
                stderr = "ADB stream closed without exit code marker"
            )
        }
        val exitCode = lines[markerIdx].removePrefix(markerPrefix).trim().toIntOrNull() ?: -1
        val payload = lines.take(markerIdx).joinToString("\n").trimEnd()
        return if (exitCode == 0) {
            ShellResult(exitCode = 0, stdout = payload, stderr = "")
        } else {
            ShellResult(
                exitCode = exitCode,
                stdout = "",
                stderr = payload.ifEmpty { "ADB shell command exited with code $exitCode" }
            )
        }
    }

    @Throws(IOException::class)
    private fun readFully(input: InputStream, dest: ByteArray, offset: Int, length: Int) {
        var readTotal = 0
        while (readTotal < length) {
            val n = input.read(dest, offset + readTotal, length - readTotal)
            if (n < 0) {
                throw EOFException("Unexpected EOF while reading Shell v2 frame ($readTotal/$length bytes)")
            }
            readTotal += n
        }
    }
}
