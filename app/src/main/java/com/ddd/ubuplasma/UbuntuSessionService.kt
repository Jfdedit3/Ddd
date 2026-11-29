package com.ddd.ubuplasma

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import kotlinx.coroutines.*
import java.io.File
import java.util.UUID
import java.util.ArrayDeque

/** Owns the local Linux processes independently of either Android activity. */
class UbuntuSessionService : Service() {
    data class Connection(val framebuffer: String, val port: String, val token: String)
    companion object {
        const val ACTION_START = "com.ddd.ubuplasma.START_UBUNTU"
        const val ACTION_STOP = "com.ddd.ubuplasma.STOP_UBUNTU"
        const val IDLE = 0
        const val STARTING = 1
        const val READY = 2
        const val STOPPING = 3
        private const val CHANNEL = "ddd_ubuntu_session"
        private const val NOTIFICATION = 14182

        @Volatile var state = IDLE
            private set
        @Volatile var connection: Connection? = null
            private set
        private val logs = ArrayDeque<Pair<Long, String>>()
        private var sequence = 0L
        @Synchronized private fun addLog(line: String) {
            logs.addLast(++sequence to line.take(8192))
            while (logs.size > 400) logs.removeFirst()
        }
        @Synchronized fun logsAfter(last: Long): List<Pair<Long, String>> =
            logs.filter { it.first > last }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var session: ProotSession
    private lateinit var installer: RootfsInstaller
    private var startup: Job? = null
    private var networkJob: Job? = null
    @Volatile private var audioBridge: GuestAudioBridge? = null
    private var directory: File? = null
    private var wake: PowerManager.WakeLock? = null
    private var stopping = false

    override fun onCreate() {
        super.onCreate()
        DiagnosticLogs.start(applicationContext)
        session = ProotSession(applicationContext, ::record)
        installer = RootfsInstaller(applicationContext, ::record)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Session Ubuntu", NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun record(line: String) {
        DiagnosticLogs.record(applicationContext, line)
        addLog(line)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun notification(message: String): Notification {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }, flags)
        val stop = PendingIntent.getService(this, 2, Intent(this, UbuntuSessionService::class.java).setAction(ACTION_STOP), flags)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Ddd — Ubuntu Plasma")
            .setContentText(message)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, "Arrêter Ubuntu", stop).build())
            .build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                if (state != IDLE) stopDesktop("Arrêt demandé") else stopSelf()
            }
            ACTION_START -> if (state == IDLE) {
                state = STARTING
                stopping = false
                try {
                    startForeground(NOTIFICATION, notification("Démarrage d'Ubuntu…"))
                    val power = getSystemService(PowerManager::class.java)
                    wake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Ddd:UbuntuSession").apply {
                        setReferenceCounted(false)
                        acquire()
                    }
                    startDesktop()
                } catch (e: Exception) {
                    record("ERREUR service : ${e.message}")
                    stopDesktop("Échec du démarrage")
                }
            }
            else -> if (state == IDLE) stopSelf()
        }
        // Do not silently recreate a new desktop after Android kills the process.
        return START_NOT_STICKY
    }

    private fun startDesktop() {
        startup = scope.launch {
            try {
                check(installer.isInstalled) { "Ubuntu non installé" }
                val id = UUID.randomUUID().toString().replace("-", "").take(12)
                val dir = File(installer.rootfsDir, "tmp/ddd-sdl-$id")
                directory = dir
                val framebuffer = File(dir, "Xvfb_screen0")
                val readyFile = File(dir, "input.ready")
                withContext(Dispatchers.IO) {
                    installer.copyScripts()
                    val bridge = AndroidNetworkBridge(applicationContext, installer.rootfsDir)
                    runCatching { bridge.sync() }.onFailure { record("[Réseau] Synchronisation initiale : ${it.message}") }
                    networkJob = scope.launch(Dispatchers.IO) {
                        while (isActive) {
                            runCatching { if (bridge.sync()) record("[Réseau] État Android et DNS synchronisés") }.onFailure { record("[Réseau] ${it.message}") }
                            delay(3000)
                        }
                    }
                    check(dir.mkdirs() || dir.isDirectory)
                    ensureActive()
                    runCatching { GuestAudioBridge(dir, ::record).also { audioBridge = it; it.start() } }.onFailure { record("[Audio] ${it.message}") }
                    session.launch(session.startPlasmaArgs(1280, 720, id), File(dir, "stop.request")) { code ->
                        scope.launch {
                            if (directory == dir && !stopping) stopDesktop("Session terminée (code $code)")
                        }
                    }
                }
                var ready: Connection? = null
                for (attempt in 0 until 600) {
                    if (!session.isRunning) error("Le serveur X11 s'est arrêté.")
                    val fields = if (framebuffer.isFile && framebuffer.length() > 128 && readyFile.isFile)
                        runCatching { readyFile.readText().trim().split(" ") }.getOrNull() else null
                    if (fields?.size == 2 && (fields[0].toIntOrNull() ?: 0) in 1024..65535 && fields[1].length == 32) {
                        ready = Connection(framebuffer.absolutePath, fields[0], fields[1])
                        break
                    }
                    delay(1000)
                }
                connection = ready ?: error("Le framebuffer SDL n'est pas prêt.")
                state = READY
                UpdateMonitor.desktopReady(applicationContext, dir)
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification("Ubuntu fonctionne en arrière-plan"))
                record("Ubuntu prêt. Le service maintient la session en arrière-plan.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                record("ERREUR Ubuntu : ${e.message}")
                stopDesktop("Échec de la session")
            }
        }
    }

    private fun stopDesktop(reason: String) {
        if (stopping) return
        stopping = true
        state = STOPPING
        connection = null
        record(reason)
        networkJob?.cancel()
        networkJob = null
        val job = startup
        startup = null
        scope.launch {
            job?.cancelAndJoin()
            audioBridge?.close()
            audioBridge = null
            withContext(Dispatchers.IO) { session.stop() }
            UpdateMonitor.desktopStopped(directory)
            directory = null
            wake?.let { if (it.isHeld) it.release() }
            wake = null
            stopForeground(STOP_FOREGROUND_REMOVE)
            state = IDLE
            stopSelf()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        audioBridge?.close()
        audioBridge = null
        UpdateMonitor.desktopStopped(directory)
        connection = null
        wake?.let { if (it.isHeld) it.release() }
        wake = null
        if (session.isRunning) {
            state = STOPPING
            kotlin.concurrent.thread(name = "ddd-service-shutdown") {
                session.stop()
                state = IDLE
            }
        } else state = IDLE
        super.onDestroy()
    }
}
