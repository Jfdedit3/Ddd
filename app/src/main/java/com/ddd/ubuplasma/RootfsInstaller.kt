package com.ddd.ubuplasma

import android.content.Context
import android.system.Os
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.util.zip.GZIPInputStream
import java.io.SequenceInputStream
import java.util.Collections
import java.security.MessageDigest
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.LinkOption
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.ExecutionException
import java.util.concurrent.Callable
import java.util.Locale

/**
 * Télécharge et extrait un rootfs Ubuntu ARM64 dans les fichiers privés de
 * l'application, puis installe les scripts de démarrage (Plasma + SDL).
 */
class RootfsInstaller(
    private val context: Context,
    private val log: (String) -> Unit
) {

    companion object {
        private const val ROOTFS_BASE =
            "https://github.com/Jfdedit3/Ddd/releases/download/rootfs-droiddeck-ubuntu-r1-rc6-x11-parts/"
        private const val BUFFER_SIZE = 512 * 1024
        private const val MAX_CONNECTIONS = 64
        private const val MIN_SEGMENT_SIZE = 1L * 1024 * 1024
    }

    val rootfsDir: File get() = File(context.filesDir, "ubuntu")
    val rootHome: File get() = File(rootfsDir, "root")

    private val rootfsMarker get() = File(rootfsDir, ".rootfs-droiddeck-rc6")
    private val plasmaMarker get() = File(rootfsDir, ".plasma-sdl-ready")
    val hasRootfs: Boolean
        get() = rootfsMarker.isFile && File(rootfsDir, "usr/bin/bash").isFile
    val isInstalled: Boolean
        get() = hasRootfs && plasmaMarker.isFile

    fun markPlasmaInstalled() { plasmaMarker.writeText("ok\n") }

    suspend fun install() = withContext(Dispatchers.IO) {
        if (isInstalled || (hasRootfs && File(rootfsDir, ".ddd-droiddeck-prebuilt-v1").isFile)) {
            copyScripts()
            log("Ubuntu + Plasma déjà préparés : aucun téléchargement.")
            return@withContext
        }
        val archives = download()
        val stage = File(context.filesDir, "ubuntu-installing")
        try {
            log("Extraction Ubuntu officiel DroidDeck 26.04 + Plasma 6…")
            extract(archives, stage)
            writeEtcFiles(stage)
            copyScripts(stage)
            for (name in listOf("usr/bin/bash", "usr/bin/startplasma-x11", "usr/bin/Xvfb", "usr/bin/python3")) {
                check(File(stage, name).isFile) { "Image incomplète : $name" }
            }
            File(stage, ".rootfs-droiddeck-rc6").writeText("ok\n")
            File(stage, ".ddd-droiddeck-prebuilt-v1").writeText("ok\n")
            // Preserve any previous Ubuntu files instead of deleting user data.
            val backup = if (rootfsDir.exists()) File(context.filesDir, "ubuntu-backup-" + System.currentTimeMillis()) else null
            if (backup != null) check(rootfsDir.renameTo(backup)) { "Impossible de sauvegarder l'ancien Ubuntu" }
            if (!stage.renameTo(rootfsDir)) {
                if (backup != null) backup.renameTo(rootfsDir)
                error("Impossible d'activer le nouveau rootfs")
            }
            if (backup != null) log("Ancien Ubuntu conservé : ${backup.name}")
            archives.forEach { it.delete() }
            log("Ubuntu + Plasma prêts. Aucun apt install nécessaire.")
        } catch (e: Exception) {
            log("Archive conservée pour réessayer : ${archives.sumOf { it.length() } / (1024 * 1024)} Mo.")
            throw e
        }
    }

    private fun checksum(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered(BUFFER_SIZE).use { input ->
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    private data class Part(val name: String, val sha: String)

    private fun download(): List<File> {
        val connection = URL(ROOTFS_BASE + "parts.sha256").openConnection() as HttpURLConnection
        connection.connectTimeout = 15000
        connection.readTimeout = 30000
        val parts = try {
            check(connection.responseCode == 200) { "Image officielle pas encore publiée (HTTP ${connection.responseCode})" }
            connection.inputStream.bufferedReader().use { reader ->
                val lines = reader.lineSequence().filter { it.isNotBlank() }.take(33).toList()
                check(lines.size in 1..32) { "Nombre de parties invalide" }
                lines.mapIndexed { i, line ->
                    val fields = line.trim().split(Regex("\\s+"), limit = 2)
                    check(fields.size == 2 && fields[0].matches(Regex("[0-9a-f]{64}"))) { "SHA-256 invalide" }
                    val name = "ubuntu-plasma-arm64.tar.gz.part-" + String.format(Locale.ROOT, "%03d", i)
                    check(fields[1] == name) { "Ordre ou nom de partie invalide" }
                    Part(name, fields[0])
                }
            }
        } finally { connection.disconnect() }
        return parts.mapIndexed { i, part ->
            log("Téléchargement Ubuntu : partie ${i+1}/${parts.size}")
            downloadPart(part)
        }
    }

    private data class Segment(val start: Long, val end: Long, val file: File) {
        val size: Long get() = end - start + 1
    }

    private class RangeUnsupported : IOException("Le serveur ne prend pas en charge les plages HTTP.")

    private fun openDownload(part: Part, start: Long, end: Long? = null): HttpURLConnection {
        return (URL(ROOTFS_BASE + part.name).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20000
            readTimeout = 20000
            instanceFollowRedirects = true
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("Range", "bytes=$start-${end ?: ""}")
        }
    }

    private fun probeSize(part: Part): Long? {
        val connection = openDownload(part, 0, 0)
        try {
            if (connection.responseCode != 206) return null
            val match = Regex("bytes 0-0/([0-9]+)").matchEntire(connection.getHeaderField("Content-Range").orEmpty())
                ?: return null
            return match.groupValues[1].toLongOrNull()?.takeIf { it > 0 }
        } finally { connection.disconnect() }
    }

    private fun downloadSegment(part: Part, segment: Segment, total: Long) {
        if (segment.file.length() > segment.size) segment.file.delete()
        repeat(5) { attempt ->
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val have = segment.file.length()
            if (have == segment.size) return
            val from = segment.start + have
            val connection = openDownload(part, from, segment.end)
            try {
                val status = connection.responseCode
                if (status == 200) throw RangeUnsupported()
                if (status != 206) throw IOException("Segment HTTP $status")
                val expectedRange = "bytes $from-${segment.end}/$total"
                if (connection.getHeaderField("Content-Range") != expectedRange) {
                    throw IOException("Plage HTTP incorrecte pour $from")
                }
                connection.inputStream.use { input ->
                    FileOutputStream(segment.file, true).use { output ->
                        val buffer = ByteArray(BUFFER_SIZE)
                        var left = segment.size - have
                        while (left > 0) {
                            if (Thread.currentThread().isInterrupted) throw InterruptedException()
                            val n = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                            if (n < 0) throw IOException("Segment interrompu")
                            output.write(buffer, 0, n)
                            left -= n
                        }
                    }
                }
                check(segment.file.length() == segment.size) { "Taille du segment incorrecte" }
                return
            } catch (e: Exception) {
                if (e is RangeUnsupported || e is InterruptedException || attempt == 4) throw e
                Thread.sleep(700L * (attempt + 1))
            } finally {
                connection.disconnect()
            }
        }
    }

    private fun downloadPart(part: Part): File {
        val destination = File(context.filesDir, part.name)
        val partial = File(context.filesDir, part.name + ".partial")
        val partialHash = File(context.filesDir, part.name + ".partial.sha256")
        val segmentRoot = File(context.filesDir, part.name + ".segments")
        val expected = part.sha
        if (destination.isFile) {
            log("Vérification de l'archive existante…")
            if (checksum(destination) == expected) return destination
            destination.delete()
        }
        if (!partialHash.isFile || partialHash.readText() != expected) {
            partial.delete()
            segmentRoot.deleteRecursively()
            partialHash.writeText(expected)
        }
        val total = try { probeSize(part) } catch (e: IOException) { null }
        if (total == null) {
            log("Téléchargement simple : plages HTTP indisponibles.")
            return downloadSequential(part)
        }
        if (partial.length() > total) partial.delete()
        if (partial.length() == total) {
            if (checksum(partial) == expected) {
                check(partial.renameTo(destination)) { "Impossible de finaliser l'image" }
                partialHash.delete()
                segmentRoot.deleteRecursively()
                return destination
            }
            partial.delete()
            segmentRoot.deleteRecursively()
        }

        // Reuse the prefix already downloaded by previous APK versions.
        val prefix = partial.length()
        val remaining = total - prefix
        val count = minOf(MAX_CONNECTIONS.toLong(), maxOf(1L, (remaining + MIN_SEGMENT_SIZE - 1) / MIN_SEGMENT_SIZE)).toInt()
        val segmentSize = (remaining + count - 1) / count
        val dir = File(segmentRoot, "$expected-$prefix-$total-$count")
        check(dir.mkdirs() || dir.isDirectory) { "Impossible de créer le cache des segments" }
        val segments = (0 until count).mapNotNull { i ->
            val start = prefix + i * segmentSize
            if (start >= total) null else {
                val end = minOf(total - 1, start + segmentSize - 1)
                Segment(start, end, File(dir, "$start-$end.part"))
            }
        }
        fun downloaded(): Long = prefix + segments.sumOf { minOf(it.file.length(), it.size) }

        log("Téléchargement rapide : ${segments.size} connexions parallèles.")
        val pool = Executors.newFixedThreadPool(segments.size)
        val futures = segments.map { segment ->
            pool.submit(Callable<Unit> { downloadSegment(part, segment, total) })
        }
        var fallback = false
        var lastBytes = downloaded()
        var lastTime = android.os.SystemClock.elapsedRealtime()
        try {
            while (true) {
                // Observe completed jobs immediately, including errors.
                for (future in futures) if (future.isDone) future.get()
                val now = android.os.SystemClock.elapsedRealtime()
                val bytes = downloaded()
                val delta = now - lastTime
                if (delta >= 1000 || futures.all { it.isDone }) {
                    val speed = if (delta > 0) (bytes - lastBytes).coerceAtLeast(0) * 1000.0 / delta / 1048576 else 0.0
                    val speedText = String.format(Locale.FRANCE, "%.2f", speed)
                    log("  ${bytes / 1048576} / ${total / 1048576} Mio (${bytes * 100 / total} %) — $speedText Mio/s")
                    lastTime = now
                    lastBytes = bytes
                }
                if (futures.all { it.isDone }) break
                Thread.sleep(250)
            }
        } catch (e: ExecutionException) {
            val cause = e.cause
            if (cause is RangeUnsupported) fallback = true
            else throw IOException("Téléchargement parallèle interrompu : ${cause?.message}. Segments conservés.", cause)
        } finally {
            futures.forEach { if (!it.isDone) it.cancel(true) }
            pool.shutdownNow()
            check(pool.awaitTermination(45, TimeUnit.SECONDS)) { "Arrêt des connexions en cours ; réessaie." }
        }
        if (fallback) {
            log("Le serveur a refusé les segments : retour au téléchargement simple.")
            val result = downloadSequential(part)
            segmentRoot.deleteRecursively()
            return result
        }

        // Assemble into a distinct file so an interrupted assembly cannot destroy the old prefix.
        val assembled = File(context.filesDir, part.name + ".assembling")
        log("Assemblage des segments…")
        try {
            FileOutputStream(assembled).buffered(BUFFER_SIZE).use { output ->
                if (prefix > 0) partial.inputStream().use { it.copyTo(output, BUFFER_SIZE) }
                for (segment in segments) {
                    check(segment.file.length() == segment.size) { "Segment incomplet" }
                    segment.file.inputStream().use { it.copyTo(output, BUFFER_SIZE) }
                }
            }
            check(assembled.length() == total) { "Taille de l'archive incorrecte" }
            log("Vérification SHA-256…")
            if (checksum(assembled) != expected) {
                partial.delete()
                segmentRoot.deleteRecursively()
                throw IOException("Empreinte incorrecte ; le téléchargement doit être recommencé.")
            }
            check(assembled.renameTo(destination)) { "Impossible de finaliser l'image" }
            partial.delete()
            partialHash.delete()
            segmentRoot.deleteRecursively()
            return destination
        } finally {
            assembled.delete()
        }
    }

    private fun downloadSequential(part: Part): File {
        val destination = File(context.filesDir, part.name)
        val partial = File(context.filesDir, part.name + ".partial")
        val partialHash = File(context.filesDir, part.name + ".partial.sha256")
        val expected = part.sha
        if (destination.isFile) {
            log("Vérification de l'archive existante…")
            if (checksum(destination) == expected) return destination
            destination.delete()
        }
        if (!partialHash.isFile || partialHash.readText() != expected) {
            partial.delete()
            partialHash.writeText(expected)
        }
        repeat(4) { attempt ->
            val offset = if (partial.isFile) partial.length() else 0L
            val connection = URL(ROOTFS_BASE + part.name).openConnection() as HttpURLConnection
            connection.connectTimeout = 30000
            connection.readTimeout = 60000
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("Accept-Encoding", "identity")
            if (offset > 0) connection.setRequestProperty("Range", "bytes=$offset-")
            try {
                val code = connection.responseCode
                if (code == 416 && offset > 0) {
                    if (checksum(partial) == expected) {
                        check(partial.renameTo(destination)) { "Impossible de finaliser l'image" }
                        partialHash.delete()
                        return destination
                    }
                    partial.delete()
                    throw IOException("Reprise invalide, redémarrage du téléchargement.")
                }
                if (code != 200 && code != 206) throw IOException("Téléchargement HTTP $code")
                val append = code == 206 && offset > 0
                val range = connection.getHeaderField("Content-Range").orEmpty()
                if (append) check(range.startsWith("bytes $offset-")) { "Réponse Range invalide" }
                var copied = if (append) offset else 0L
                val total = if (append) range.substringAfterLast('/').toLongOrNull() ?: -1L else connection.contentLengthLong
                log("Téléchargement Ubuntu + Plasma" + if (append) " : reprise à ${offset / 1048576} Mo" else "…")
                var last = 0L
                connection.inputStream.use { input ->
                    FileOutputStream(partial, append).buffered(BUFFER_SIZE).use { output ->
                        val buffer = ByteArray(BUFFER_SIZE)
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            copied += n
                            val now = android.os.SystemClock.elapsedRealtime()
                            if (now - last >= 1200) {
                                last = now
                                log(if (total > 0) "  ${copied / 1048576} / ${total / 1048576} Mo (${copied * 100 / total} %)" else "  ${copied / 1048576} Mo")
                            }
                        }
                    }
                }
                check(copied > 0 && (total < 0 || copied == total)) { "Téléchargement incomplet" }
                log("Vérification SHA-256…")
                if (checksum(partial) != expected) {
                    partial.delete()
                    throw IOException("Empreinte SHA-256 incorrecte")
                }
                check(partial.renameTo(destination)) { "Impossible de finaliser l'image" }
                partialHash.delete()
                return destination
            } catch (e: Exception) {
                if (attempt == 3) throw e
                log("Nouvelle tentative : ${e.message}")
                Thread.sleep(1500L * (attempt + 1))
            } finally {
                connection.disconnect()
            }
        }
        error("Téléchargement impossible")
    }

    private data class ArchiveLink(val target: File, val name: String, val symbolic: Boolean)

    private fun extract(archives: List<File>, destination: File) {
        // Never follow old guest symlinks when removing an incomplete rootfs.
        if (Files.exists(destination.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            Files.walk(destination.toPath()).use { entries ->
                entries.sorted(Comparator.reverseOrder()).forEach { Files.delete(it) }
            }
        }
        check(destination.mkdirs() || destination.isDirectory) { "Impossible de créer le rootfs" }
        val links = mutableListOf<ArchiveLink>()
        val directories = mutableListOf<Pair<File, Int>>()
        var extracted = 0
        TarArchiveInputStream(GZIPInputStream(SequenceInputStream(Collections.enumeration(archives.map { it.inputStream() })).buffered(BUFFER_SIZE), BUFFER_SIZE)).use { tar ->
            while (true) {
                val entry: TarArchiveEntry = tar.nextTarEntry ?: break
                val target = resolvedTarget(destination, entry.name) ?: continue
                try {
                    when {
                        entry.isSymbolicLink || entry.isLink -> links.add(ArchiveLink(target, entry.linkName, entry.isSymbolicLink))
                        entry.isDirectory -> {
                            target.mkdirs()
                            directories.add(target to entry.mode)
                        }
                        entry.isFile -> {
                            target.parentFile?.mkdirs()
                            FileOutputStream(target).use { output -> tar.copyTo(output, BUFFER_SIZE) }
                            applyMode(target, entry.mode)
                        }
                        else -> Unit
                    }
                } catch (e: Exception) {
                    throw IOException("Extraction de ${entry.name} : ${e.message}", e)
                }
                extracted++
                if (extracted % 5000 == 0) log("  $extracted entrées extraites…")
            }
        }
        // Android SELinux can reject link(2). Copy hard-link contents instead.
        // Resolve chains of hard links, independently of their order in the tar.
        val pending = links.filterNot { it.symbolic }.toMutableList()
        var copiedLinks = 0
        while (pending.isNotEmpty()) {
            val iterator = pending.iterator()
            var progress = false
            while (iterator.hasNext()) {
                val link = iterator.next()
                val source = resolvedTarget(destination, link.name) ?: error("Lien physique invalide : ${link.name}")
                if (!source.isFile) continue
                try {
                    link.target.parentFile?.mkdirs()
                    Files.deleteIfExists(link.target.toPath())
                    source.copyTo(link.target)
                    applyMode(link.target, Os.stat(source.absolutePath).st_mode)
                } catch (e: Exception) {
                    throw IOException("Copie du lien ${link.target.name} vers ${link.name} : ${e.message}", e)
                }
                iterator.remove()
                copiedLinks++
                progress = true
            }
            check(progress) { "Cibles de liens physiques absentes : ${pending.take(3).joinToString { it.name }}" }
        }
        log("Liens physiques remplacés par des copies : $copiedLinks.")

        // Create symlinks only after all regular files have been extracted.
        val root = destination.toPath().toAbsolutePath().normalize()
        for (link in links.filter { it.symbolic }) {
            val target = link.target
            val name = link.name
            try {
                val parent = target.parentFile!!.toPath()
                val destination = if (name.startsWith("/")) root.resolve(name.trimStart('/')) else parent.resolve(name)
                val normalized = destination.normalize()
                check(normalized.startsWith(root)) { "Lien hors rootfs : $name" }
                target.parentFile?.mkdirs()
                Files.deleteIfExists(target.toPath())
                val relative = parent.relativize(normalized).toString().ifEmpty { "." }
                Os.symlink(relative, target.absolutePath)
            } catch (e: Exception) {
                throw IOException("Lien symbolique ${target.relativeTo(destination)} -> $name : ${e.message}", e)
            }
        }
        // Make directories accessible to the Android UID while retaining guest mode bits.
        for ((directory, mode) in directories.asReversed()) {
            if (Files.isDirectory(directory.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                Os.chmod(directory.absolutePath, (mode and 0x3ff) or 0x1c0)
            }
        }
        log("Extraction terminée : $extracted entrées.")
    }

    private fun resolvedTarget(destination: File, name: String): File? {
        val root = destination.toPath().toAbsolutePath().normalize()
        if (name.startsWith("/")) return null
        val target = root.resolve(name).normalize()
        if (target == root || !target.startsWith(root)) return null
        return target.toFile()
    }

    private fun applyMode(target: File, mode: Int) {
        // The Android UID owns all guest files; keep them writable for dpkg.
        // Preserve the executable bits and ordinary permissions, not setuid/setgid.
        Os.chmod(target.absolutePath, (mode and 0x1ff) or 0x180)
    }

    private fun writeEtcFiles(destination: File) {
        val resolv = File(destination, "etc/resolv.conf")
        // Cloud images may ship a dangling systemd-resolved symlink.
        java.nio.file.Files.deleteIfExists(resolv.toPath())
        resolv.writeText(
            """
            nameserver 8.8.8.8
            nameserver 1.1.1.1
            """.trimIndent() + "\n"
        )
        File(destination, "etc/hosts").writeText(
            """
            127.0.0.1 localhost
            127.0.1.1 ubuntu-plasma
            ::1 localhost
            """.trimIndent() + "\n"
        )
        File(destination, "etc/hostname").writeText("ubuntu-plasma\n")
    }

    fun copyScripts(destination: File = rootfsDir) {
        val rootHome = File(destination, "root")
        rootHome.mkdirs()
        for (script in listOf("bootstrap.sh", "start-plasma.sh", "sdl-input.py")) {
            val target = File(rootHome, script)
            context.assets.open("scripts/$script").use { input ->
                FileOutputStream(target).use { output -> input.copyTo(output) }
            }
            target.setExecutable(true)
        }
        for ((asset, relative) in listOf(
            "install-default-apps.sh" to "usr/local/bin/ddd-install-apps",
            "steam-arm64-install.py" to "usr/local/lib/ddd/steam-arm64-install.py",
            "ddd-steam.sh" to "usr/local/bin/ddd-steam",
            "ddd-xrandr-probe.py" to "usr/local/bin/ddd-xrandr-probe",
            "ddd-runtime.sh" to "usr/local/bin/ddd-runtime",
            "ddd-probe.sh" to "usr/local/bin/ddd-probe",
            "ddd-netmanager.py" to "usr/local/bin/ddd-netmanager",
            "ddd-network-probe.py" to "usr/local/bin/ddd-network-probe",
            "ddd-appearance.sh" to "usr/local/bin/ddd-appearance",
            "ddd-panel.sh" to "usr/local/bin/ddd-panel",
            "ddd-desktop-fix.sh" to "usr/local/bin/ddd-desktop-fix",
            "ddd-audio.sh" to "usr/local/bin/ddd-audio",
            "ddd-audio-stream.py" to "usr/local/bin/ddd-audio-stream",
            "ddd-gpu.py" to "usr/local/bin/ddd-gpu",
            "shm-probe.py" to "usr/local/lib/ddd/shm-probe.py",
            "ddd-store.sh" to "usr/local/bin/ddd-store",
            "ddd-store.py" to "usr/local/lib/ddd/store.py",
            "ddd-store.desktop" to "usr/share/applications/ddd-store.desktop"
        )) {
            val file = File(destination, relative)
            file.parentFile?.mkdirs()
            context.assets.open("scripts/$asset").use { input ->
                FileOutputStream(file).use { output -> input.copyTo(output) }
            }
            file.setExecutable(true)
        }
        for (name in listOf("libVkLayer_droiddeck_xclipse.so", "VkLayer_droiddeck_xclipse.json", "DroidDeck-LICENSE")) {
            val layerFile = File(destination, "usr/local/lib/ddd/xclipse/$name")
            layerFile.parentFile?.mkdirs()
            context.assets.open("xclipse/$name").use { input ->
                FileOutputStream(layerFile).use { output -> input.copyTo(output) }
            }
        }
        for (name in listOf("vulkan-probe", "fex-probe-x86_64")) {
            val probe = File(destination, "usr/local/lib/ddd/$name")
            probe.parentFile?.mkdirs()
            context.assets.open("compat/$name").use { input ->
                FileOutputStream(probe).use { output -> input.copyTo(output) }
            }
            probe.setExecutable(true)
        }
        // Optional smoke-test data must never prevent the desktop from starting.
        val dynamicProbe = File(destination, "usr/local/lib/ddd/fex-dynamic-probe.tar.gz")
        val tempProbe = File(dynamicProbe.parentFile, dynamicProbe.name + ".new")
        try {
            context.assets.open("compat/fex-dynamic-probe.bin").use { input ->
                FileOutputStream(tempProbe).use { output -> input.copyTo(output) }
            }
            check(tempProbe.length() > 0L) { "Archive FEX vide" }
            Files.move(tempProbe.toPath(), dynamicProbe.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        } catch (e: Exception) {
            tempProbe.delete()
            log("[FEX] Test dynamique facultatif indisponible : ${e.message}. Ubuntu démarre normalement.")
        }
        val steamCompat = File(destination, "usr/local/lib/ddd/libddd-webhelper.so")
        steamCompat.parentFile?.mkdirs()
        context.assets.open("compat/libddd-webhelper.so").use { input ->
            FileOutputStream(steamCompat).use { output -> input.copyTo(output) }
        }
        steamCompat.setExecutable(true)
        val updater = File(destination, "usr/local/bin/ddd-update")
        updater.parentFile?.mkdirs()
        context.assets.open("scripts/ddd-update.py").use { input ->
            FileOutputStream(updater).use { output -> input.copyTo(output) }
        }
        updater.setExecutable(true)
        File(rootHome, ".ddd-apk-version").writeText(context.packageManager.getPackageInfo(context.packageName, 0).versionCode.toString())
    }
}
