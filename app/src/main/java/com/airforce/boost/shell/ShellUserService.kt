package com.airforce.boost.shell

import android.content.Context
import android.os.Bundle
import com.airforce.boost.IShellService
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.system.exitProcess

class ShellUserService() : IShellService.Stub() {

    @Suppress("UNUSED_PARAMETER")
    constructor(context: Context) : this()

    override fun destroy() {
        exitProcess(0)
    }

    override fun exec(command: String): Bundle {
        val bundle = Bundle()
        return try {
            val process = ProcessBuilder("sh", "-c", command).start()
            val stdoutBuilder = StringBuilder()
            val stderrBuilder = StringBuilder()

            val outThread = thread(start = true) {
                process.inputStream.bufferedReader().use { reader ->
                    reader.forEachLine { line -> stdoutBuilder.appendLine(line) }
                }
            }
            val errThread = thread(start = true) {
                process.errorStream.bufferedReader().use { reader ->
                    reader.forEachLine { line -> stderrBuilder.appendLine(line) }
                }
            }

            val finished = process.waitFor(15, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
            }
            outThread.join(1000)
            errThread.join(1000)

            bundle.putInt(KEY_EXIT_CODE, if (finished) process.exitValue() else -1)
            bundle.putString(KEY_STDOUT, stdoutBuilder.toString().trimEnd())
            bundle.putString(
                KEY_STDERR,
                if (finished) stderrBuilder.toString().trimEnd() else "Command timed out after 15s"
            )
            bundle
        } catch (t: Throwable) {
            bundle.putInt(KEY_EXIT_CODE, -1)
            bundle.putString(KEY_STDOUT, "")
            bundle.putString(KEY_STDERR, t.message ?: t.javaClass.simpleName)
            bundle
        }
    }

    companion object {
        const val KEY_EXIT_CODE = "exitCode"
        const val KEY_STDOUT = "stdout"
        const val KEY_STDERR = "stderr"
    }
}
