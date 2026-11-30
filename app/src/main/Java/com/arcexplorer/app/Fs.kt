package com.arcexplorer.app

import java.io.File

data class FItem(
    val path: String,
    val name: String,
    val isDir: Boolean,
    val size: Long,
    val modified: Long
)

/** Lapisan file: mode biasa (java.io.File) atau mode root (lewat su). */
object Fs {
    @Volatile var root = false

    fun q(s: String) = "'" + s.replace("'", "'\\''") + "'"
    fun join(dir: String, name: String) = dir.trimEnd('/') + "/" + name

    fun su(cmd: String): Pair<Int, String> = try {
        val p = ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor() to out
    } catch (e: Exception) {
        -1 to ""
    }

    fun hasRoot(): Boolean = su("id").second.contains("uid=0")

    fun exists(path: String): Boolean =
        if (root) su("[ -e ${q(path)} ] && echo yes").second.contains("yes") else File(path).exists()

    fun uniqueName(dir: String, name: String): String {
        var n = name
        var i = 1
        val base = if (name.contains('.')) name.substringBeforeLast('.') else name
        val ext = if (name.contains('.')) "." + name.substringAfterLast('.') else ""
        while (exists(join(dir, n))) {
            n = "$base ($i)$ext"
            i++
        }
        return n
    }

    // ---------- Daftar isi folder ----------

    fun list(dir: String, showHidden: Boolean): List<FItem> {
        val all = if (root) listRoot(dir) else listPlain(dir)
        return all.filter { showHidden || !it.name.startsWith(".") }
    }

    private fun listPlain(dir: String): List<FItem> =
        File(dir).listFiles()?.map {
            FItem(it.absolutePath, it.name, it.isDirectory, if (it.isDirectory) 0L else it.length(), it.lastModified())
        } ?: emptyList()

    private fun listRoot(dir: String): List<FItem> {
        val d = q(dir.trimEnd('/'))
        val out = su("stat -L -c '%n|%F|%s|%Y' $d/* $d/.[!.]* 2>/dev/null").second
        val res = ArrayList<FItem>()
        for (line in out.lines()) {
            val parts = line.split("|")
            if (parts.size < 4) continue
            val sec = parts[parts.size - 1].trim().toLongOrNull() ?: continue
            val size = parts[parts.size - 2].trim().toLongOrNull() ?: continue
            val type = parts[parts.size - 3]
            val path = parts.dropLast(3).joinToString("|")
            if (!path.startsWith("/")) continue
            val isDir = type.contains("directory")
            res.add(FItem(path, path.substringAfterLast('/'), isDir, if (isDir) 0L else size, sec * 1000))
        }
        return res
    }

    // ---------- Operasi file ----------

    fun fixOwnerLike(ref: String, path: String) {
        if (!root) return
        su("o=\$(stat -c '%u:%g' ${q(ref)}); chown -R \$o ${q(path)}; restorecon -R ${q(path)} 2>/dev/null")
    }

    fun fixOwner(path: String) {
        val parent = File(path).parent ?: return
        fixOwnerLike(parent, path)
    }

    fun mkdir(path: String): Boolean {
        if (!root) return File(path).mkdirs()
        val ok = su("mkdir -p ${q(path)}").first == 0
        if (ok) fixOwner(path)
        return ok
    }

    fun delete(path: String): Boolean =
        if (root) su("rm -rf ${q(path)}").first == 0 else File(path).deleteRecursively()

    fun rename(path: String, newName: String): Boolean {
        val dst = join(File(path).parent ?: "/", newName)
        return if (root) su("mv ${q(path)} ${q(dst)}").first == 0 else File(path).renameTo(File(dst))
    }

    private fun insideItself(src: String, dstDir: String) =
        (dstDir.trimEnd('/') + "/").startsWith(src.trimEnd('/') + "/")

    fun copy(src: String, dstDir: String): Boolean {
        if (insideItself(src, dstDir)) return false
        val dst = join(dstDir, uniqueName(dstDir, src.substringAfterLast('/')))
        return if (root) {
            val ok = su("cp -a ${q(src)} ${q(dst)}").first == 0
            if (ok) fixOwner(dst)
            ok
        } else {
            try { File(src).copyRecursively(File(dst)) } catch (e: Exception) { false }
        }
    }

    fun move(src: String, dstDir: String): Boolean {
        if (insideItself(src, dstDir)) return false
        val dst = join(dstDir, uniqueName(dstDir, src.substringAfterLast('/')))
        return if (root) {
            val ok = su("mv ${q(src)} ${q(dst)}").first == 0
            if (ok) fixOwner(dst)
            ok
        } else {
            val f = File(src)
            if (f.renameTo(File(dst))) true
            else try { f.copyRecursively(File(dst)) && f.deleteRecursively() } catch (e: Exception) { false }
        }
    }

    // ---------- Staging mode root (cache app <-> area root) ----------

    /** Salin file/folder dari area root ke cacheDir/<nama> (lewat tar, hasilnya milik app). */
    fun stageOut(path: String, cacheDir: File) {
        val parent = File(path).parent ?: "/"
        val name = File(path).name
        val p = ProcessBuilder("su", "-c", "tar -cf - -C ${q(parent)} ${q(name)} 2>/dev/null").start()
        Archive.untar(p.inputStream, cacheDir)
        p.waitFor()
    }

    /** Salin ISI localDir ke destDir (area root), lalu samakan pemilik dengan destDir. */
    fun stageIn(localDir: File, destDir: String) {
        val p = ProcessBuilder("su", "-c", "tar -xf - -C ${q(destDir)} 2>/dev/null").start()
        Archive.tarDir(localDir, p.outputStream)
        p.waitFor()
        fixOwnerLike(destDir, destDir)
    }
}
