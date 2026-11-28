package com.ddd.ubuplasma

import android.content.Context
import android.system.Os
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.util.zip.GZIPInputStream
import java.security.MessageDigest
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.LinkOption
import java.io.IOException

/**
 * Télécharge et extrait un rootfs Ubuntu ARM64 dans les fichiers privés de
 * l'application, puis installe les scripts de démarrage (Plasma + SDL).
 */
class RootfsInstaller(
    private val context: Context,
    private val log: (String) -> Unit
) {

    companion object {
        private const val ROOTFS_URL =
            "https://github.com/Jfdedit3/Ddd/releases/download/rootfs-sdl-jammy-v1/ubuntu-plasma-arm64.tar.gz"
        private const val BUFFER_SIZE = 512 * 1024
    }

    val rootfsDir: File get() = File(context.filesDir, "ubuntu")
    val rootHome: File get() = File(rootfsDir, "root")

    private val rootfsMarker get() = File(rootfsDir, ".rootfs-v2")
    private val plasmaMarker get() = File(rootfsDir, ".plasma-sdl-ready")
    val hasRootfs: Boolean
        get() = rootfsMarker.isFile && File(rootfsDir, "usr/bin/bash").isFile
    val isInstalled: Boolean
        get() = hasRootfs && plasmaMarker.isFile

    fun markPlasmaInstalled() { plasmaMarker.writeText("ok\n") }

    suspend fun install() = withContext(Dispatchers.IO) {
        if (isInstalled || (hasRootfs && File(rootfsDir, ".ddd-prebuilt-v1").isFile)) {
            copyScripts()
            log("Ubuntu + Plasma déjà préparés : aucun téléchargement.")
            return@withContext
        }
        val archive = download()
        val stage = File(context.filesDir, "ubuntu-installing")
        try {
            log("Extraction d'Ubuntu + KDE Plasma préinstallés…")
            extract(archive, stage)
            writeEtcFiles(stage)
            copyScripts(stage)
            for (name in listOf("usr/bin/bash", "usr/bin/startplasma-x11", "usr/bin/Xvfb", "usr/bin/python3")) {
                check(File(stage, name).isFile) { "Image incomplète : $name" }
            }
            File(stage, ".rootfs-v2").writeText("ok\n")
            File(stage, ".ddd-prebuilt-v1").writeText("ok\n")
            // Preserve any previous Ubuntu files instead of deleting user data.
            val backup = if (rootfsDir.exists()) File(context.filesDir, "ubuntu-backup-" + System.currentTimeMillis()) else null
            if (backup != null) check(rootfsDir.renameTo(backup)) { "Impossible de sauvegarder l'ancien Ubuntu" }
            if (!stage.renameTo(rootfsDir)) {
                if (backup != null) backup.renameTo(rootfsDir)
                error("Impossible d'activer le nouveau rootfs")
            }
            if (backup != null) log("Ancien Ubuntu conservé : ${backup.name}")
            archive.delete()
            log("Ubuntu + Plasma prêts. Aucun apt install nécessaire.")
        } catch (e: Exception) {
            log("Archive conservée pour réessayer : ${archive.length() / (1024 * 1024)} Mo.")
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

    private fun expectedChecksum(): String {
        val connection = URL("$ROOTFS_URL.sha256").openConnection() as HttpURLConnection
        connection.connectTimeout = 15000
        connection.readTimeout = 30000
        try {
            if (connection.responseCode != 200) throw IOException("Image préinstallée pas encore publiée (HTTP ${connection.responseCode}). Consulte GitHub Actions.")
            val value = connection.inputStream.bufferedReader().use { it.readLine().orEmpty().trim().substringBefore(' ') }
            check(value.matches(Regex("[0-9a-fA-F]{64}"))) { "Empreinte SHA-256 invalide" }
            return value.lowercase()
        } finally { connection.disconnect() }
    }

    private fun download(): File {
        val destination = File(context.filesDir, "ubuntu-plasma-arm64.tar.gz")
        val partial = File(context.filesDir, "ubuntu-plasma-arm64.tar.gz.part")
        val partialHash = File(context.filesDir, "ubuntu-plasma-arm64.tar.gz.part.sha256")
        val expected = expectedChecksum()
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
            val connection = URL(ROOTFS_URL).openConnection() as HttpURLConnection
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

    private fun extract(archive: File, destination: File) {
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
        TarArchiveInputStream(GZIPInputStream(archive.inputStream().buffered(BUFFER_SIZE), BUFFER_SIZE)).use { tar ->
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
    }
}
