package com.airforce.boost.shell

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import com.airforce.boost.BuildConfig
import com.airforce.boost.IShellService
import com.airforce.boost.model.ExecutionBackend
import com.airforce.boost.model.ExecutionMode
import com.airforce.boost.model.LogEntry
import com.airforce.boost.model.LogLevel
import com.airforce.boost.model.PrivilegeState
import com.airforce.boost.model.ShellResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

class CommandExecutor(private val context: Context) {

    private val _privilegeState = MutableStateFlow(PrivilegeState())
    val privilegeState: StateFlow<PrivilegeState> = _privilegeState.asStateFlow()

    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    val logs: StateFlow<List<LogEntry>> = _logs.asStateFlow()

    private val logIdGen = AtomicLong(1L)
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    @Volatile
    private var shellService: IShellService? = null
    private var isBinding = false

    private val userServiceArgs: Shizuku.UserServiceArgs by lazy {
        Shizuku.UserServiceArgs(
            ComponentName(context.packageName, ShellUserService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("shell")
            .tag("AirForceShell")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    private val userServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            isBinding = false
            val bound = if (service != null && service.pingBinder()) {
                IShellService.Stub.asInterface(service)
            } else {
                null
            }
            shellService = bound
            val uid = runCatching { Shizuku.getUid() }.getOrDefault(-1)
            _privilegeState.update {
                it.copy(
                    shizukuServiceBound = bound != null,
                    shizukuUid = uid
                )
            }
            if (bound != null) {
                log("SHIZUKU", LogLevel.SUCCESS, "Privileged shell service bound (UID $uid)")
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            isBinding = false
            shellService = null
            _privilegeState.update { it.copy(shizukuServiceBound = false) }
            log("SHIZUKU", LogLevel.WARN, "Shizuku shell service disconnected")
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        refreshPrivilegeState()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        shellService = null
        isBinding = false
        _privilegeState.update {
            it.copy(
                shizukuRunning = false,
                shizukuServiceBound = false
            )
        }
        log("SHIZUKU", LogLevel.WARN, "Shizuku binder dead")
    }

    private val permissionResultListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == SHIZUKU_PERMISSION_REQUEST_CODE) {
            val granted = grantResult == PackageManager.PERMISSION_GRANTED
            _privilegeState.update { it.copy(shizukuPermissionGranted = granted) }
            if (granted) {
                log("SHIZUKU", LogLevel.SUCCESS, "Shizuku permission granted")
                bindUserServiceIfReady()
            } else {
                log("SHIZUKU", LogLevel.WARN, "Shizuku permission denied by user")
            }
        }
    }

    fun registerShizukuListeners() {
        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
        Shizuku.addBinderDeadListener(binderDeadListener)
        Shizuku.addRequestPermissionResultListener(permissionResultListener)
        refreshPrivilegeState()
    }

    fun unregisterShizukuListeners() {
        runCatching { Shizuku.removeBinderReceivedListener(binderReceivedListener) }
        runCatching { Shizuku.removeBinderDeadListener(binderDeadListener) }
        runCatching { Shizuku.removeRequestPermissionResultListener(permissionResultListener) }
        if (shellService != null) {
            runCatching { Shizuku.unbindUserService(userServiceArgs, userServiceConnection, true) }
            shellService = null
        }
    }

    fun setPreferredMode(mode: ExecutionMode) {
        _privilegeState.update { it.copy(preferredMode = mode) }
        log("ENGINE", LogLevel.INFO, "Execution mode set to ${mode.label}")
    }

    fun refreshPrivilegeState() {
        val shizukuInstalled = isPackageInstalled(SHIZUKU_PACKAGE)
        val running = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val granted = if (running) {
            runCatching {
                !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false)
        } else {
            false
        }
        val uid = if (running && granted) runCatching { Shizuku.getUid() }.getOrDefault(-1) else -1

        _privilegeState.update {
            it.copy(
                shizukuInstalled = shizukuInstalled,
                shizukuRunning = running,
                shizukuPermissionGranted = granted,
                shizukuServiceBound = shellService?.asBinder()?.pingBinder() == true,
                shizukuUid = uid
            )
        }

        if (running && granted) {
            bindUserServiceIfReady()
        }
    }

    suspend fun probeRoot() {
        val hasRoot = withContext(Dispatchers.IO) {
            val res = runProcess(listOf("su", "-c", "id -u"), timeoutSec = 5)
            res.isSuccess && res.stdout.trim() == "0"
        }
        _privilegeState.update { it.copy(rootAvailable = hasRoot) }
        if (hasRoot) {
            log("ROOT", LogLevel.SUCCESS, "Root shell (su) detected (UID 0)")
        }
    }

    fun requestShizukuPermission() {
        if (!runCatching { Shizuku.pingBinder() }.getOrDefault(false)) {
            log("SHIZUKU", LogLevel.WARN, "Shizuku service is not running. Start Shizuku via Wireless Debugging first.")
            return
        }
        if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
            _privilegeState.update { it.copy(shizukuPermissionGranted = true) }
            bindUserServiceIfReady()
            return
        }
        if (Shizuku.shouldShowRequestPermissionRationale()) {
            log("SHIZUKU", LogLevel.WARN, "Please allow Air-Force inside the Shizuku app")
        }
        Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
    }

    private fun bindUserServiceIfReady() {
        if (shellService?.asBinder()?.pingBinder() == true || isBinding) return
        val running = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val granted = runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

        if (running && granted) {
            isBinding = true
            runCatching {
                Shizuku.bindUserService(userServiceArgs, userServiceConnection)
            }.onFailure { err ->
                isBinding = false
                log("SHIZUKU", LogLevel.ERROR, "Failed to bind UserService: ${err.message}")
            }
        }
    }

    suspend fun exec(command: String, logTag: String? = null): ShellResult = withContext(Dispatchers.IO) {
        val backend = _privilegeState.value.activeBackend
        val result = when (backend) {
            ExecutionBackend.SHIZUKU -> execViaShizuku(command) ?: runProcess(listOf("sh", "-c", command))
            ExecutionBackend.ROOT -> runProcess(listOf("su", "-c", command))
            ExecutionBackend.LOCAL -> runProcess(listOf("sh", "-c", command))
        }
        if (logTag != null) {
            val level = if (result.isSuccess) LogLevel.INFO else LogLevel.WARN
            val snippet = result.combinedOutput.lines().firstOrNull().orEmpty().take(120)
            val suffix = if (snippet.isNotEmpty()) " -> $snippet" else ""
            log(logTag, level, "[${backend.name}] $command$suffix")
        }
        result
    }

    private fun execViaShizuku(command: String): ShellResult? {
        val svc = shellService ?: return null
        return runCatching {
            val bundle = svc.exec(command)
            ShellResult(
                exitCode = bundle.getInt(ShellUserService.KEY_EXIT_CODE, -1),
                stdout = bundle.getString(ShellUserService.KEY_STDOUT).orEmpty(),
                stderr = bundle.getString(ShellUserService.KEY_STDERR).orEmpty()
            )
        }.onFailure { err ->
            shellService = null
            _privilegeState.update { it.copy(shizukuServiceBound = false) }
            log("SHIZUKU", LogLevel.ERROR, "Binder exec failed: ${err.message}")
            bindUserServiceIfReady()
        }.getOrNull()
    }

    private fun runProcess(argv: List<String>, timeoutSec: Long = 12): ShellResult {
        return try {
            val process = ProcessBuilder(argv).start()
            val out = StringBuilder()
            val err = StringBuilder()
            val t1 = thread(start = true) {
                process.inputStream.bufferedReader().use { r ->
                    r.forEachLine { out.appendLine(it) }
                }
            }
            val t2 = thread(start = true) {
                process.errorStream.bufferedReader().use { r ->
                    r.forEachLine { err.appendLine(it) }
                }
            }
            val finished = process.waitFor(timeoutSec, TimeUnit.SECONDS)
            if (!finished) process.destroyForcibly()
            t1.join(1000)
            t2.join(1000)
            ShellResult(
                exitCode = if (finished) process.exitValue() else -1,
                stdout = out.toString().trimEnd(),
                stderr = if (finished) err.toString().trimEnd() else "Timed out"
            )
        } catch (t: Throwable) {
            ShellResult(exitCode = -1, stdout = "", stderr = t.message ?: "Process failed")
        }
    }

    fun log(tag: String, level: LogLevel, message: String) {
        val entry = LogEntry(
            id = logIdGen.getAndIncrement(),
            timestamp = timeFormat.format(Date()),
            tag = tag,
            level = level,
            message = message
        )
        _logs.update { current ->
            (listOf(entry) + current).take(MAX_LOG_ENTRIES)
        }
    }

    fun clearLogs() {
        _logs.value = emptyList()
    }

    private fun isPackageInstalled(packageName: String): Boolean {
        return runCatching {
            context.packageManager.getPackageInfo(packageName, 0)
            true
        }.getOrDefault(false)
    }

    companion object {
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        private const val SHIZUKU_PERMISSION_REQUEST_CODE = 4201
        private const val MAX_LOG_ENTRIES = 250
    }
}
