package com.ddd.ubuplasma

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    private val handler = Handler(Looper.getMainLooper())
    private var openWhenReady = false
    private var pendingStart = false
    private var requestAt = 0L
    private var visible = false
    private var lastLogSequence = 0L
    private val refresh = object : Runnable {
        override fun run() {
            if (!visible) return
            val state = UbuntuSessionService.state
            val logs = UbuntuSessionService.logsAfter(lastLogSequence)
            logs.forEach { (seq, line) ->
                lastLogSequence = seq
                displayLog(line)
            }
            if (state != UbuntuSessionService.IDLE || android.os.SystemClock.elapsedRealtime() - requestAt > 5000) {
                pendingStart = false
            }
            updateButtons()
            if (openWhenReady && state == UbuntuSessionService.READY) {
                openWhenReady = false
                openDesktop()
            } else if (openWhenReady && !pendingStart && state == UbuntuSessionService.IDLE) {
                openWhenReady = false
            }
            handler.postDelayed(this, 500)
        }
    }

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
        appendLog("Ddd ${packageManager.getPackageInfo(packageName, 0).versionName} — Ubuntu Plasma, Ddd Store et clavier PC.")
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 140) UpdateMonitor.checkNow(this)
    }

    override fun onResume() {
        super.onResume()
        visible = true
        handler.removeCallbacks(refresh)
        handler.post(refresh)
    }

    override fun onPause() {
        visible = false
        handler.removeCallbacks(refresh)
        super.onPause()
    }

    private fun updateButtons() {
        val state = UbuntuSessionService.state
        btnInstall.isEnabled = !busy && !pendingStart && state == UbuntuSessionService.IDLE && !installer.isInstalled
        btnStart.isEnabled = !busy && !pendingStart && installer.isInstalled && (state == UbuntuSessionService.IDLE || state == UbuntuSessionService.READY)
        btnStart.text = if (state == UbuntuSessionService.READY) "Ouvrir Ubuntu" else if (state == UbuntuSessionService.STARTING || pendingStart) "Démarrage…" else getString(R.string.start_plasma)
        btnStop.isEnabled = !busy && !pendingStart && (state == UbuntuSessionService.STARTING || state == UbuntuSessionService.READY)
    }

    private fun installUbuntu() {
        if (busy || pendingStart || UbuntuSessionService.state != UbuntuSessionService.IDLE) return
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
        if (busy || pendingStart || !installer.isInstalled) return
        if (UbuntuSessionService.state == UbuntuSessionService.READY) {
            openDesktop()
            return
        }
        if (UbuntuSessionService.state != UbuntuSessionService.IDLE) return
        pendingStart = true
        requestAt = android.os.SystemClock.elapsedRealtime()
        openWhenReady = true
        try {
            ContextCompat.startForegroundService(this, Intent(this, UbuntuSessionService::class.java).setAction(UbuntuSessionService.ACTION_START))
        } catch (e: Exception) {
            pendingStart = false
            openWhenReady = false
            appendLog("ERREUR service Ubuntu : ${e.message}")
            toast("Démarrage impossible")
        }
        updateButtons()
    }

    private fun openDesktop() {
        val connection = UbuntuSessionService.connection ?: return
        if (UbuntuSessionService.state != UbuntuSessionService.READY) return
        startActivity(Intent(this, SdlDesktopActivity::class.java).apply {
            putExtra("framebuffer", connection.framebuffer)
            putExtra("port", connection.port)
            putExtra("token", connection.token)
        })
    }

    private fun stopSession() {
        if (busy) return
        openWhenReady = false
        startService(Intent(this, UbuntuSessionService::class.java).setAction(UbuntuSessionService.ACTION_STOP))
        updateButtons()
    }

    private fun appendLog(line: String) {
        DiagnosticLogs.record(applicationContext, line)
        displayLog(line)
    }

    private fun displayLog(line: String) {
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
        handler.removeCallbacks(refresh)
        // The foreground service owns the desktop, not this activity.
        if (session.isRunning) kotlin.concurrent.thread(name = "install-shutdown") { session.stop() }
        super.onDestroy()
    }
}
