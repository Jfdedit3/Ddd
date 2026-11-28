package com.ddd.ubuplasma

import android.content.Context
import android.system.Os
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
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
            "https://cloud-images.ubuntu.com/releases/22.04/release/ubuntu-22.04-server-cloudimg-arm64-root.tar.xz"
        private const val BUFFER_SIZE = 64 * 1024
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
        if (hasRootfs) {
            copyScripts()
            log("Rootfs existant réutilisé.")
            return@withContext
        }
        val archive = download()
        try {
            log("Extraction du rootfs dans ${rootfsDir.absolutePath}…")
            extract(archive)
            writeEtcFiles()
            copyScripts()
            check(File(rootfsDir, "usr/bin/bash").isFile) { "Rootfs incomplet : bash absent" }
            rootfsMarker.writeText("ok\n")
            archive.delete()
            log("Rootfs Ubuntu installé.")
        } catch (e: Exception) {
            log("Archive conservée pour la prochaine tentative : ${archive.length() / (1024 * 1024)} Mo.")
            throw e
        }
    }

    private fun download(): File {
        // A completed archive is kept until extraction has succeeded.
        val destination = File(context.filesDir, "ubuntu-rootfs.tar.xz")
        if (destination.isFile && destination.length() > 0) {
            log("Archive Ubuntu déjà téléchargée : ${destination.length() / (1024 * 1024)} Mo.")
            return destination
        }
        val partial = File(context.filesDir, "ubuntu-rootfs.tar.xz.part")
        val connection = URL(ROOTFS_URL).openConnection() as HttpURLConnection
        connection.connectTimeout = 30_000
        connection.readTimeout = 60_000
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("Accept-Encoding", "identity")
        log("Téléchargement du rootfs Ubuntu ARM64…")
        try {
            connection.connect()
            val code = connection.responseCode
            if (code != 200) throw IOException("Téléchargement échoué (HTTP $code)")
            val total = connection.contentLengthLong
            var copied = 0L
            var lastReport = 0L
            connection.inputStream.use { input ->
                FileOutputStream(partial).use { output ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        copied += read
                        if (copied - lastReport >= 8L * 1024 * 1024) {
                            lastReport = copied
                            log(if (total > 0) "  ${copied / (1024 * 1024)} Mo / ${total / (1024 * 1024)} Mo" else "  ${copied / (1024 * 1024)} Mo")
                        }
                    }
                    output.fd.sync()
                }
            }
            check(copied > 0 && (total < 0 || copied == total)) { "Archive incomplète : $copied / $total octets" }
            check(partial.renameTo(destination)) { "Impossible de finaliser l'archive Ubuntu" }
            log("Téléchargement terminé : ${copied / (1024 * 1024)} Mo.")
            return destination
        } finally {
            connection.disconnect()
        }
    }

    private data class ArchiveLink(val target: File, val name: String, val symbolic: Boolean)

    private fun extract(archive: File) {
        // Never follow old guest symlinks when removing an incomplete rootfs.
        if (Files.exists(rootfsDir.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            Files.walk(rootfsDir.toPath()).use { entries ->
                entries.sorted(Comparator.reverseOrder()).forEach { Files.delete(it) }
            }
        }
        check(rootfsDir.mkdirs() || rootfsDir.isDirectory) { "Impossible de créer le rootfs" }
        val links = mutableListOf<ArchiveLink>()
        val directories = mutableListOf<Pair<File, Int>>()
        var extracted = 0
        TarArchiveInputStream(XZCompressorInputStream(archive.inputStream().buffered())).use { tar ->
            while (true) {
                val entry: TarArchiveEntry = tar.nextTarEntry ?: break
                val target = resolvedTarget(entry.name) ?: continue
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
                val source = resolvedTarget(link.name) ?: error("Lien physique invalide : ${link.name}")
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
        val root = rootfsDir.toPath().toAbsolutePath().normalize()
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
                throw IOException("Lien symbolique ${target.relativeTo(rootfsDir)} -> $name : ${e.message}", e)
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

    private fun resolvedTarget(name: String): File? {
        val root = rootfsDir.toPath().toAbsolutePath().normalize()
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

    private fun writeEtcFiles() {
        val resolv = File(rootfsDir, "etc/resolv.conf")
        // Cloud images may ship a dangling systemd-resolved symlink.
        java.nio.file.Files.deleteIfExists(resolv.toPath())
        resolv.writeText(
            """
            nameserver 8.8.8.8
            nameserver 1.1.1.1
            """.trimIndent() + "\n"
        )
        File(rootfsDir, "etc/hosts").writeText(
            """
            127.0.0.1 localhost
            127.0.1.1 ubuntu-plasma
            ::1 localhost
            """.trimIndent() + "\n"
        )
        File(rootfsDir, "etc/hostname").writeText("ubuntu-plasma\n")
    }

    fun copyScripts() {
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
