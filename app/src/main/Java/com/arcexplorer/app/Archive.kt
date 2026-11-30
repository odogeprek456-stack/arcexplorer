package com.arcexplorer.app

import com.github.junrar.Junrar
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Ekstrak: zip/apk/jar, 7z, rar, tar, tar.gz/tgz, tar.bz2, tar.xz, gz, bz2, xz. Buat: zip, 7z, tar.gz. */
object Archive {
    private val EXT = listOf(
        ".tar.gz", ".tar.bz2", ".tar.xz", ".tgz", ".tbz2", ".txz",
        ".zip", ".apk", ".jar", ".7z", ".rar", ".tar", ".gz", ".bz2", ".xz"
    )

    fun isArchive(name: String): Boolean {
        val n = name.lowercase()
        return EXT.any { n.endsWith(it) }
    }

    fun baseName(name: String): String {
        val n = name.lowercase()
        val e = EXT.firstOrNull { n.endsWith(it) } ?: return name
        return name.dropLast(e.length)
    }

    private fun safeTarget(dest: File, name: String): File? {
        val out = File(dest, name)
        val base = dest.canonicalPath
        val p = out.canonicalPath
        return if (p == base || p.startsWith(base + File.separator)) out else null
    }

    private fun copyTo(input: InputStream, out: File) {
        out.parentFile?.mkdirs()
        FileOutputStream(out).use { o -> input.copyTo(o, 64 * 1024) }
    }

    // ---------------- Ekstrak ----------------

    fun extract(archive: File, dest: File, progress: (String) -> Unit) {
        dest.mkdirs()
        val n = archive.name.lowercase()
        when {
            n.endsWith(".zip") || n.endsWith(".apk") || n.endsWith(".jar") -> extractZip(archive, dest, progress)
            n.endsWith(".7z") -> extract7z(archive, dest, progress)
            n.endsWith(".rar") -> {
                progress("Mengekstrak RAR...")
                Junrar.extract(archive, dest)
            }
            n.endsWith(".tar.gz") || n.endsWith(".tgz") ->
                untarStream(GzipCompressorInputStream(BufferedInputStream(FileInputStream(archive))), dest, progress)
            n.endsWith(".tar.bz2") || n.endsWith(".tbz2") ->
                untarStream(BZip2CompressorInputStream(BufferedInputStream(FileInputStream(archive))), dest, progress)
            n.endsWith(".tar.xz") || n.endsWith(".txz") ->
                untarStream(XZCompressorInputStream(BufferedInputStream(FileInputStream(archive))), dest, progress)
            n.endsWith(".tar") ->
                untarStream(BufferedInputStream(FileInputStream(archive)), dest, progress)
            n.endsWith(".gz") ->
                single(GzipCompressorInputStream(BufferedInputStream(FileInputStream(archive))), File(dest, archive.name.dropLast(3)))
            n.endsWith(".bz2") ->
                single(BZip2CompressorInputStream(BufferedInputStream(FileInputStream(archive))), File(dest, archive.name.dropLast(4)))
            n.endsWith(".xz") ->
                single(XZCompressorInputStream(BufferedInputStream(FileInputStream(archive))), File(dest, archive.name.dropLast(3)))
            else -> throw IllegalArgumentException("Format tidak didukung")
        }
    }

    private fun single(input: InputStream, out: File) {
        input.use { copyTo(it, out) }
    }

    private fun extractZip(f: File, dest: File, progress: (String) -> Unit) {
        ZipFile(f).use { z ->
            val en = z.entries()
            while (en.hasMoreElements()) {
                val e = en.nextElement()
                progress(e.name)
                val t = safeTarget(dest, e.name) ?: continue
                if (e.isDirectory) t.mkdirs() else z.getInputStream(e).use { copyTo(it, t) }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun extract7z(f: File, dest: File, progress: (String) -> Unit) {
        SevenZFile(f).use { sz ->
            val buf = ByteArray(64 * 1024)
            var e = sz.nextEntry
            while (e != null) {
                progress(e.name)
                val t = safeTarget(dest, e.name)
                if (t != null) {
                    if (e.isDirectory) {
                        t.mkdirs()
                    } else {
                        t.parentFile?.mkdirs()
                        FileOutputStream(t).use { o ->
                            while (true) {
                                val r = sz.read(buf)
                                if (r < 0) break
                                o.write(buf, 0, r)
                            }
                        }
                    }
                }
                e = sz.nextEntry
            }
        }
    }

    private fun untarStream(raw: InputStream, dest: File, progress: (String) -> Unit) {
        TarArchiveInputStream(raw).use { t ->
            var e = t.nextEntry
            while (e != null) {
                progress(e.name)
                val target = safeTarget(dest, e.name)
                if (target != null) {
                    if (e.isDirectory) target.mkdirs() else if (e.isFile) copyTo(t, target)
                }
                e = t.nextEntry
            }
        }
    }

    /** Dipakai mode root: baca tar dari stream (hasil `su tar -cf -`). */
    fun untar(input: InputStream, dest: File) {
        dest.mkdirs()
        untarStream(BufferedInputStream(input), dest) {}
    }

    // ---------------- Buat arsip ----------------

    private fun walk(f: File, name: String, action: (File, String) -> Unit) {
        action(f, name)
        if (f.isDirectory) {
            f.listFiles()?.sortedBy { it.name }?.forEach { walk(it, "$name/${it.name}", action) }
        }
    }

    private fun addTar(t: TarArchiveOutputStream, f: File, name: String) {
        val e = TarArchiveEntry(f, if (f.isDirectory) "$name/" else name)
        t.putArchiveEntry(e)
        if (f.isFile) FileInputStream(f).use { it.copyTo(t, 64 * 1024) }
        t.closeArchiveEntry()
    }

    /** fmt: "zip", "7z", atau "tgz" (tar.gz) */
    fun compress(sources: List<File>, out: File, fmt: String, progress: (String) -> Unit) {
        out.parentFile?.mkdirs()
        when (fmt) {
            "zip" -> ZipOutputStream(BufferedOutputStream(FileOutputStream(out))).use { z ->
                for (s in sources) {
                    walk(s, s.name) { f, name ->
                        progress(name)
                        if (f.isDirectory) {
                            z.putNextEntry(ZipEntry("$name/"))
                            z.closeEntry()
                        } else {
                            z.putNextEntry(ZipEntry(name))
                            FileInputStream(f).use { ins -> ins.copyTo(z, 64 * 1024) }
                            z.closeEntry()
                        }
                    }
                }
            }
            "tgz" -> TarArchiveOutputStream(GzipCompressorOutputStream(BufferedOutputStream(FileOutputStream(out)))).use { t ->
                t.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                t.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX)
                for (s in sources) {
                    walk(s, s.name) { f, name ->
                        progress(name)
                        addTar(t, f, name)
                    }
                }
            }
            "7z" -> SevenZOutputFile(out).use { sz ->
                val buf = ByteArray(64 * 1024)
                for (s in sources) {
                    walk(s, s.name) { f, name ->
                        progress(name)
                        val e = sz.createArchiveEntry(f, name)
                        sz.putArchiveEntry(e)
                        if (f.isFile) {
                            FileInputStream(f).use { ins ->
                                while (true) {
                                    val r = ins.read(buf)
                                    if (r < 0) break
                                    sz.write(buf, 0, r)
                                }
                            }
                        }
                        sz.closeArchiveEntry()
                    }
                }
            }
            else -> throw IllegalArgumentException("Format tidak didukung")
        }
    }

    /** Dipakai mode root: tulis isi folder sebagai tar ke stream (ke `su tar -xf -`). */
    fun tarDir(dir: File, out: OutputStream) {
        TarArchiveOutputStream(out).use { t ->
            t.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
            t.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX)
            dir.listFiles()?.forEach { c ->
                walk(c, c.name) { f, name -> addTar(t, f, name) }
            }
        }
    }
}
