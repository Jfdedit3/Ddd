package com.ddd.ubuplasma

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {
    private lateinit var installer: RootfsInstaller
    private lateinit var session: ProotSession
    private lateinit var logText: TextView
    private lateinit var logScroll: ScrollView
    private lateinit var btnInstall: Button
    private lateinit var btnStart: Button
    private lateinit var btnStop: Button
    private var busy = false
    private val logBuffer = StringBuilder()
    private var sessionId = ""
    private val frameDir get() = File(installer.rootfsDir, "tmp/ddd-sdl-$sessionId")
    private val framebuffer get() = File(frameDir, "Xvfb_screen0")
    private val readyFile get() = File(frameDir, "input.ready")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        DiagnosticLogs.start(applicationContext)
        logText = findViewById(R.id.log_text)
        logScroll = findViewById(R.id.log_scroll)
        btnInstall = findViewById(R.id.btn_install)
        btnStart = findViewById(R.id.btn_start)
        btnStop = findViewById(R.id.btn_stop)
        installer = RootfsInstaller(applicationContext, ::appendLog)
        session = ProotSession(applicationContext, ::appendLog)
        if (Build.SUPPORTED_ABIS.none { it == "arm64-v8a" }) toast(getString(R.string.not_arm64))
        btnInstall.setOnClickListener { installUbuntu() }
        btnStart.setOnClickListener { startPlasma() }
        btnStop.setOnClickListener { stopSession() }
        findViewById<Button>(R.id.btn_log).setOnClickListener { logScroll.fullScroll(android.view.View.FOCUS_DOWN) }
        findViewById<Button>(R.id.btn_export_logs).setOnClickListener { DiagnosticLogs.share(this) }
        UpdateMonitor.schedule(this)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED &&
            !getPreferences(MODE_PRIVATE).getBoolean("notification_permission_asked", false)) {
            getPreferences(MODE_PRIVATE).edit().putBoolean("notification_permission_asked", true).apply()
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 140)
        }
        UpdateMonitor.checkNow(this)
        updateButtons()
        appendLog("Ubuntu Plasma 1.12 — composants expérimentaux Vulkan Xclipse et FEX : ddd-runtime help dans Konsole.")
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 140) UpdateMonitor.checkNow(this)
    }

    private fun updateButtons() {
        btnInstall.isEnabled = !busy && !session.isRunning && !installer.isInstalled
        btnStart.isEnabled = !busy && installer.isInstalled
        btnStop.isEnabled = !busy && session.isRunning
    }

    private fun installUbuntu() {
        if (busy || session.isRunning) return
        busy = true
        updateButtons()
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { session.verifyRuntime() }
                installer.install()
                appendLog("Vérification du système préinstallé…")
                withContext(Dispatchers.IO) {
                    val process = session.launch(session.checkDesktopArgs()) { }
                    val code = process.waitFor()
                    check(code == 0) { "Installation échouée (code $code). Consulte le journal." }
                    installer.markPlasmaInstalled()
                }
                appendLog("Installation terminée.")
            } catch (e: Exception) {
                appendLog("ERREUR installation : ${e.message}")
                toast("Installation échouée")
            } finally {
                busy = false
                updateButtons()
            }
        }
    }

    private fun startPlasma() {
        if (busy || !installer.isInstalled) return
        busy = true
        updateButtons()
        lifecycleScope.launch {
            try {
                if (!session.isRunning) {
                    sessionId = UUID.randomUUID().toString().replace("-", "").take(12)
                    withContext(Dispatchers.IO) {
                        installer.copyScripts()
                        check(frameDir.mkdirs() || frameDir.isDirectory)
                        val startedDirectory = frameDir
                        session.launch(session.startPlasmaArgs(1280, 720, sessionId), File(startedDirectory, "stop.request")) {
                            UpdateMonitor.desktopStopped(startedDirectory)
                            runOnUiThread { if (!isDestroyed) updateButtons() }
                        }
                    }
                }
                val connection = withContext(Dispatchers.IO) {
                    var result: List<String>? = null
                    repeat(600) {
                        if (!session.isRunning) error("Le serveur X11 s'est arrêté.")
                        if (framebuffer.isFile && framebuffer.length() > 128 && readyFile.isFile) {
                            val fields = runCatching { readyFile.readText().trim().split(" ") }.getOrNull()
                            if (fields?.size == 2 && (fields[0].toIntOrNull() ?: 0) in 1024..65535 && fields[1].length == 32) {
                                result = fields
                                return@withContext result
                            }
                        }
                        delay(1000)
                    }
                    result
                } ?: error("Le framebuffer SDL n'est pas prêt. Consulte le journal.")
                UpdateMonitor.desktopReady(this@MainActivity, frameDir)
                startActivity(Intent(this@MainActivity, SdlDesktopActivity::class.java).apply {
                    putExtra("framebuffer", framebuffer.absolutePath)
                    putExtra("port", connection[0])
                    putExtra("token", connection[1])
                })
            } catch (e: Exception) {
                appendLog("ERREUR SDL : ${e.message}")
                withContext(Dispatchers.IO) { session.stop() }
                toast("Démarrage SDL échoué")
            } finally {
                busy = false
                updateButtons()
            }
        }
    }

    private fun stopSession() {
        if (busy) return
        busy = true
        updateButtons()
        lifecycleScope.launch {
            withContext(Dispatchers.IO) { session.stop() }
            busy = false
            appendLog("Session arrêtée.")
            updateButtons()
        }
    }

    private fun appendLog(line: String) {
        DiagnosticLogs.record(applicationContext, line)
        runOnUiThread {
            if (isDestroyed) return@runOnUiThread
            logBuffer.append(line).append('\n')
            if (logBuffer.length > 200_000) logBuffer.delete(0, logBuffer.length - 100_000)
            logText.text = logBuffer.toString()
            logScroll.post { logScroll.fullScroll(android.view.View.FOCUS_DOWN) }
        }
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    override fun onDestroy() {
        UpdateMonitor.desktopStopped(frameDir)
        thread(name = "plasma-shutdown") { session.stop() }
        super.onDestroy()
    }
}
