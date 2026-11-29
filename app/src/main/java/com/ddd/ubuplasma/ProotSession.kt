package com.ddd.ubuplasma

import android.content.Context
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Lance des commandes dans le rootfs Ubuntu via PRoot.
 *
 * Le binaire PRoot (compilé pour arm64) est packagé comme libproot.so afin
 * d'être automatiquement extrait par Android dans nativeLibraryDir.
 */
class ProotSession(context: Context, private val log: (String) -> Unit) {

    private val rootfs: File = File(context.filesDir, "ubuntu")
    private val nativeDir = File(context.applicationInfo.nativeLibraryDir)
    private val prootBin = File(nativeDir, "libproot.so")
    private val prootLoader = File(nativeDir, "libproot-loader.so")
    private val prootTmp = File(context.cacheDir, "proot-tmp")
    private val guestShm = File(context.filesDir, "guest-shm")

    private fun builder(args: List<String>): ProcessBuilder = ProcessBuilder(args).apply {
        redirectErrorStream(true)
        prootTmp.mkdirs()
        environment()["LD_LIBRARY_PATH"] = nativeDir.absolutePath
        environment()["PROOT_LOADER"] = prootLoader.absolutePath
        environment()["PROOT_TMP_DIR"] = prootTmp.absolutePath
    }

    fun verifyRuntime() {
        for (name in listOf("libproot.so", "libproot-loader.so", "libtalloc.so", "libandroid-shmem.so")) {
            val file = File(nativeDir, name)
            check(file.isFile && file.length() > 0) { "Bibliothèque native absente : ${file.absolutePath}" }
        }
        val process = builder(listOf(prootBin.absolutePath, "--version")).start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        check(process.waitFor() == 0) { "PRoot ne démarre pas : $output" }
        val help = builder(listOf(prootBin.absolutePath, "--help")).start()
        val helpText = help.inputStream.bufferedReader().use { it.readText() }
        help.waitFor()
        check(helpText.contains("--sysvipc")) { "PRoot ne prend pas en charge System V IPC." }
        log("PRoot : émulation System V IPC disponible.")
        log("PRoot ARM64 disponible : ${output.lineSequence().firstOrNull().orEmpty()}")
    }

    @Volatile
    var currentProcess: Process? = null
        private set

    @Volatile private var stopRequest: File? = null

    val isRunning: Boolean
        get() = currentProcess?.isAlive == true

    fun checkDesktopArgs(): List<String> = args("command -v startplasma-x11 && command -v Xvfb && command -v python3 && command -v dbus-run-session && python3 -c 'import ctypes; ctypes.CDLL(\"libXtst.so.6\")'")

    fun startPlasmaArgs(width: Int, height: Int, sessionId: String): List<String> =
        args("bash /root/start-plasma.sh $width $height $sessionId 2>&1")

    private fun args(command: String): List<String> {
        if (!prootBin.exists()) {
            throw IllegalStateException(
                "Binaire PRoot introuvable (${prootBin.absolutePath}) : " +
                    "le workflow CI doit avoir copié libproot.so dans jniLibs."
            )
        }

        check(guestShm.mkdirs() || guestShm.isDirectory) { "Impossible de créer /dev/shm" }
        return listOf(
            prootBin.absolutePath,
            "--kill-on-exit",
            "--link2symlink",
            "--sysvipc",
            "-0",
            "-r", rootfs.absolutePath,
            "-w", "/root",
            "-b", "/dev",
            "-b", "${guestShm.absolutePath}:/dev/shm!",
            "-b", "/proc",
            "-b", "/sys",
            "-b", "/system",
            "-b", "/vendor",
            "-b", "/system_ext",
            "-b", "/apex",
            "/usr/bin/env", "-i",
            "HOME=/root",
            "USER=root",
            "LOGNAME=root",
            "SHELL=/bin/bash",
            "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
            "TERM=xterm-256color",
            "LANG=C.UTF-8",
            "DDD_ANDROID_SDK=${android.os.Build.VERSION.SDK_INT}",
            "DEBIAN_FRONTEND=noninteractive",
            "/bin/bash", "-c", command
        )
    }

    /** Démarre la commande donnée et redirige sa sortie vers le journal. */
    fun launch(args: List<String>, request: File? = null, onExit: (Int) -> Unit): Process {
        stop()
        log("\$ ${args.joinToString(" ")}")
        val process = builder(args).start()
        stopRequest = request
        currentProcess = process

        thread(name = "proot-output") {
            try {
                process.inputStream.bufferedReader().forEachLine { line -> log(line) }
            } catch (_: Exception) {
            }
            val code = runCatching { process.waitFor() }.getOrDefault(-1)
            log("[Session PRoot terminée, code de sortie $code]")
            onExit(code)
        }
        return process
    }

    @Synchronized
    fun stop() {
        val process = currentProcess ?: return
        val request = stopRequest
        if (process.isAlive && request != null) {
            runCatching { request.parentFile?.mkdirs(); request.writeText("stop") }
            runCatching { process.waitFor(6, TimeUnit.SECONDS) }
        }
        if (process.isAlive) {
            runCatching { process.destroy() }
            runCatching { process.waitFor(2, TimeUnit.SECONDS) }
        }
        if (process.isAlive) {
            runCatching { process.destroyForcibly() }
            runCatching { process.waitFor(2, TimeUnit.SECONDS) }
        }
        currentProcess = null
        stopRequest = null
    }
}
