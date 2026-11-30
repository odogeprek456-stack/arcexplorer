package com.arcexplorer.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.StrictMode
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.MimeTypeMap
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    private val BG = 0xFF0E1116.toInt()
    private val TOP = 0xFF171B22.toInt()
    private val TEXT = 0xFFE6EDF3.toInt()
    private val MUTED = 0xFF8B98A5.toInt()
    private val ACCENT = 0xFF22D3EE.toInt()
    private val SEL = 0x3322D3EE
    private val DLG = android.R.style.Theme_DeviceDefault_Dialog_Alert

    private val base = Environment.getExternalStorageDirectory().absolutePath
    private var cwd = base
    private var items: List<FItem> = emptyList()
    private val selected = LinkedHashSet<String>()
    private var clip: List<String> = emptyList()
    private var clipMove = false
    private var sortMode = 0
    private var showHidden = false
    private var skipPerm = false

    private lateinit var container: FrameLayout
    private lateinit var main: LinearLayout
    private lateinit var permView: LinearLayout
    private lateinit var pathText: TextView
    private lateinit var lv: ListView
    private lateinit var ad: Adapter
    private lateinit var bottom: LinearLayout
    private lateinit var rootChip: TextView

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    // ---------------- Siklus hidup ----------------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        StrictMode.setVmPolicy(StrictMode.VmPolicy.Builder().build())
        window.statusBarColor = TOP
        window.navigationBarColor = BG
        if (Build.VERSION.SDK_INT < 30 &&
            checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
        }
        buildUi()
        setContentView(container)
    }

    override fun onResume() {
        super.onResume()
        val ok = hasAccess() || skipPerm
        main.visibility = if (ok) View.VISIBLE else View.GONE
        permView.visibility = if (ok) View.GONE else View.VISIBLE
        if (ok) reload()
    }

    private fun hasAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (selected.isNotEmpty()) {
            selected.clear(); ad.notifyDataSetChanged(); updateBars()
        } else if (cwd != base && File(cwd).parent != null) {
            goUp()
        } else {
            super.onBackPressed()
        }
    }

    // ---------------- UI ----------------

    private fun iconBtn(t: String, onClick: (View) -> Unit) = TextView(this).apply {
        text = t
        textSize = 20f
        setTextColor(ACCENT)
        gravity = Gravity.CENTER
        setPadding(dp(14), dp(6), dp(14), dp(6))
        setOnClickListener { onClick(it) }
    }

    private fun chip(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 13f
        setTextColor(TEXT)
        setPadding(dp(14), dp(7), dp(14), dp(7))
        background = GradientDrawable().apply {
            setColor(0x22FFFFFF)
            cornerRadius = dp(16).toFloat()
        }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(dp(4), dp(2), dp(4), dp(2)) }
        setOnClickListener { onClick() }
    }

    private fun buildUi() {
        container = FrameLayout(this).apply { setBackgroundColor(BG) }
        main = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // Bar atas
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(TOP)
            setPadding(dp(4), dp(6), dp(4), dp(6))
        }
        top.addView(iconBtn("↑") { goUp() })
        pathText = TextView(this).apply {
            setTextColor(TEXT)
            textSize = 13f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.START
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        top.addView(pathText)
        top.addView(iconBtn("⋮") { showMenu(it) })
        main.addView(top)

        // Pintasan
        val chips = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), dp(4), dp(8), dp(6))
        }
        chips.addView(chip("Internal") { go(base) })
        chips.addView(chip("Download") { go("$base/Download") })
        chips.addView(chip("DCIM") { go("$base/DCIM") })
        chips.addView(chip("Android/data") { go("$base/Android/data") })
        chips.addView(chip("/") { go("/") })
        rootChip = chip("Root: OFF") { toggleRoot() }
        chips.addView(rootChip)
        val scroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(TOP)
            addView(chips)
        }
        main.addView(scroll)

        // Daftar
        ad = Adapter()
        lv = ListView(this)
        lv.divider = null
        lv.adapter = ad
        lv.setOnItemClickListener { _, _, p, _ -> onItem(p) }
        lv.setOnItemLongClickListener { _, _, p, _ -> toggleSel(items[p].path); true }
        val empty = TextView(this).apply {
            text = "Folder kosong atau tidak bisa diakses.\nCoba nyalakan mode Root."
            setTextColor(MUTED)
            gravity = Gravity.CENTER
            textSize = 14f
        }
        val wrap = FrameLayout(this)
        wrap.addView(lv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        wrap.addView(empty, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        lv.emptyView = empty
        main.addView(wrap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // Bar bawah
        bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(TOP)
            visibility = View.GONE
        }
        main.addView(bottom)
        container.addView(main, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // Layar izin
        permView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(32), dp(32), dp(32), dp(32))
            visibility = View.GONE
        }
        permView.addView(TextView(this).apply {
            text = "Arc Explorer butuh izin \"Akses semua file\" buat menjelajah penyimpanan."
            setTextColor(TEXT)
            textSize = 15f
            gravity = Gravity.CENTER
        })
        permView.addView(chip("Buka pengaturan izin") {
            if (Build.VERSION.SDK_INT >= 30) {
                startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
            } else {
                requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
            }
        }.apply { setPadding(dp(20), dp(12), dp(20), dp(12)) })
        permView.addView(chip("Lewati, pakai mode root saja") {
            skipPerm = true
            onResume()
        })
        container.addView(permView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun showMenu(anchor: View) {
        val m = PopupMenu(this, anchor)
        m.menu.add(0, 1, 0, "Folder baru")
        m.menu.add(0, 2, 1, "Urutkan: nama")
        m.menu.add(0, 3, 2, "Urutkan: ukuran")
        m.menu.add(0, 4, 3, "Urutkan: tanggal")
        m.menu.add(0, 5, 4, if (showHidden) "Sembunyikan file tersembunyi" else "Tampilkan file tersembunyi")
        m.menu.add(0, 6, 5, "Segarkan")
        m.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> newFolder()
                2 -> { sortMode = 0; resort() }
                3 -> { sortMode = 1; resort() }
                4 -> { sortMode = 2; resort() }
                5 -> { showHidden = !showHidden; reload() }
                6 -> reload()
            }
            true
        }
        m.show()
    }

    private fun toggleRoot() {
        if (Fs.root) {
            Fs.root = false
            rootChip.text = "Root: OFF"
            reload()
            return
        }
        Thread {
            val ok = Fs.hasRoot()
            runOnUiThread {
                if (ok) {
                    Fs.root = true
                    rootChip.text = "Root: ON"
                } else {
                    toast("Root tidak tersedia atau ditolak")
                }
                reload()
            }
        }.start()
    }

    // ---------------- Navigasi & daftar ----------------

    private fun go(path: String) {
        cwd = path
        selected.clear()
        reload()
    }

    private fun goUp() {
        val par = File(cwd).parent
        if (par != null) go(par) else toast("Sudah di paling atas")
    }

    private fun sortItems(l: List<FItem>): List<FItem> {
        val cmp: Comparator<FItem> = when (sortMode) {
            1 -> compareByDescending<FItem> { it.size }
            2 -> compareByDescending<FItem> { it.modified }
            else -> compareBy<FItem> { it.name.lowercase() }
        }
        return l.sortedWith(compareByDescending<FItem> { it.isDir }.then(cmp))
    }

    private fun resort() {
        items = sortItems(items)
        ad.notifyDataSetChanged()
    }

    private fun reload() {
        val dir = cwd
        val hidden = showHidden
        Thread {
            val l = Fs.list(dir, hidden)
            runOnUiThread {
                if (dir == cwd) {
                    items = sortItems(l)
                    selected.retainAll(items.map { it.path }.toSet())
                    ad.notifyDataSetChanged()
                    lv.setSelection(0)
                    updateBars()
                }
            }
        }.start()
    }

    private fun onItem(p: Int) {
        val f = items[p]
        if (selected.isNotEmpty()) { toggleSel(f.path); return }
        when {
            f.isDir -> go(f.path)
            Archive.isArchive(f.name) -> archiveDialog(f)
            else -> openFile(f.path)
        }
    }

    private fun toggleSel(path: String) {
        if (!selected.remove(path)) selected.add(path)
        ad.notifyDataSetChanged()
        updateBars()
    }

    private fun barBtn(t: String, onClick: () -> Unit) = TextView(this).apply {
        text = t
        textSize = 13f
        setTextColor(ACCENT)
        gravity = Gravity.CENTER
        setPadding(dp(4), dp(14), dp(4), dp(14))
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        setOnClickListener { onClick() }
    }

    private fun updateBars() {
        bottom.removeAllViews()
        if (selected.isNotEmpty()) {
            pathText.text = "${selected.size} dipilih"
            bottom.visibility = View.VISIBLE
            bottom.addView(barBtn("Salin") { clip = selected.toList(); clipMove = false; selected.clear(); ad.notifyDataSetChanged(); updateBars() })
            bottom.addView(barBtn("Pindah") { clip = selected.toList(); clipMove = true; selected.clear(); ad.notifyDataSetChanged(); updateBars() })
            bottom.addView(barBtn("Hapus") { doDelete() })
            bottom.addView(barBtn("Arsip") { doCompress() })
            if (selected.size == 1) bottom.addView(barBtn("Nama") { doRename() })
            bottom.addView(barBtn("Semua") { selected.addAll(items.map { it.path }); ad.notifyDataSetChanged(); updateBars() })
            bottom.addView(barBtn("✕") { selected.clear(); ad.notifyDataSetChanged(); updateBars() })
        } else {
            pathText.text = cwd
            if (clip.isNotEmpty()) {
                bottom.visibility = View.VISIBLE
                bottom.addView(barBtn("Tempel di sini (${clip.size}, ${if (clipMove) "pindah" else "salin"})") { doPaste() })
                bottom.addView(barBtn("Batal") { clip = emptyList(); updateBars() })
            } else {
                bottom.visibility = View.GONE
            }
        }
    }

    // ---------------- Adapter ----------------

    private fun iconFor(f: FItem): String {
        if (f.isDir) return "📁"
        val n = f.name.lowercase()
        return when {
            Archive.isArchive(n) && !n.endsWith(".apk") -> "📦"
            n.endsWith(".apk") -> "🤖"
            n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".webp") || n.endsWith(".gif") -> "🖼"
            n.endsWith(".mp4") || n.endsWith(".mkv") || n.endsWith(".avi") || n.endsWith(".webm") -> "🎞"
            n.endsWith(".mp3") || n.endsWith(".m4a") || n.endsWith(".wav") || n.endsWith(".flac") || n.endsWith(".ogg") -> "🎵"
            else -> "📄"
        }
    }

    private fun fmtSize(b: Long): String {
        if (b < 1024) return "$b B"
        val u = arrayOf("KB", "MB", "GB", "TB")
        var v = b.toDouble()
        var i = -1
        while (v >= 1024 && i < 3) { v /= 1024; i++ }
        return String.format("%.1f %s", v, u[i])
    }

    private val dateFmt = SimpleDateFormat("dd MMM yy HH:mm", Locale("id"))

    private inner class Adapter : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val f = items[position]
            val sel = f.path in selected
            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(10), dp(14), dp(10))
                setBackgroundColor(if (sel) SEL else Color.TRANSPARENT)
            }
            row.addView(TextView(this@MainActivity).apply {
                text = iconFor(f)
                textSize = 24f
                setPadding(0, 0, dp(14), 0)
            })
            val col = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(TextView(this@MainActivity).apply {
                text = f.name
                textSize = 15f
                setTextColor(TEXT)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.MIDDLE
            })
            val sub = (if (f.isDir) "Folder" else fmtSize(f.size)) + "  •  " + dateFmt.format(Date(f.modified))
            col.addView(TextView(this@MainActivity).apply {
                text = sub
                textSize = 11f
                setTextColor(MUTED)
            })
            row.addView(col)
            if (sel) {
                row.addView(TextView(this@MainActivity).apply {
                    text = "✓"
                    textSize = 18f
                    setTextColor(ACCENT)
                })
            }
            return row
        }
    }

    // ---------------- Aksi ----------------

    private fun work(title: String, job: ((String) -> Unit) -> Unit) {
        val tv = TextView(this).apply {
            text = "Memproses..."
            setPadding(dp(24), dp(16), dp(24), dp(16))
        }
        val d = AlertDialog.Builder(this, DLG).setTitle(title).setView(tv).setCancelable(false).create()
        d.show()
        Thread {
            var err: String? = null
            try {
                job { msg -> runOnUiThread { tv.text = msg } }
            } catch (e: Throwable) {
                err = e.message ?: e.toString()
            }
            runOnUiThread {
                d.dismiss()
                if (err != null) toast("Gagal: $err") else toast("Selesai")
                reload()
            }
        }.start()
    }

    private fun doDelete() {
        val paths = selected.toList()
        AlertDialog.Builder(this, DLG)
            .setTitle("Hapus ${paths.size} item?")
            .setMessage("Tidak bisa dibatalkan.")
            .setPositiveButton("Hapus") { _, _ ->
                selected.clear()
                work("Menghapus") { p ->
                    paths.forEach { p(File(it).name); Fs.delete(it) }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun doPaste() {
        val src = clip.toList()
        val move = clipMove
        val dst = cwd
        clip = emptyList()
        updateBars()
        work(if (move) "Memindahkan" else "Menyalin") { p ->
            var fail = 0
            src.forEach { s ->
                p(File(s).name)
                val ok = if (move) Fs.move(s, dst) else Fs.copy(s, dst)
                if (!ok) fail++
            }
            if (fail > 0) throw Exception("$fail item gagal")
        }
    }

    private fun doRename() {
        val path = selected.first()
        val et = EditText(this).apply { setText(File(path).name) }
        AlertDialog.Builder(this, DLG)
            .setTitle("Ganti nama")
            .setView(et)
            .setPositiveButton("OK") { _, _ ->
                val nn = et.text.toString().trim()
                if (nn.isNotEmpty() && !nn.contains('/')) {
                    selected.clear()
                    work("Mengganti nama") { Fs.rename(path, nn) }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun newFolder() {
        val et = EditText(this).apply { setText("Folder baru") }
        val dir = cwd
        AlertDialog.Builder(this, DLG)
            .setTitle("Folder baru")
            .setView(et)
            .setPositiveButton("Buat") { _, _ ->
                val nn = et.text.toString().trim()
                if (nn.isNotEmpty() && !nn.contains('/')) {
                    work("Membuat folder") { Fs.mkdir(Fs.join(dir, nn)) }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun openFile(path: String) {
        val f = File(path)
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "*/*"
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.fromFile(f), mime)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { startActivity(i) } catch (e: Exception) { toast("Tidak ada app untuk membuka file ini") }
    }

    private fun archiveDialog(f: FItem) {
        AlertDialog.Builder(this, DLG)
            .setTitle(f.name)
            .setItems(arrayOf("Ekstrak di sini", "Ekstrak ke folder ${Archive.baseName(f.name)}", "Buka dengan app lain")) { _, w ->
                when (w) {
                    0 -> extract(f.path, false)
                    1 -> extract(f.path, true)
                    2 -> openFile(f.path)
                }
            }
            .show()
    }

    private fun stageDir(): File {
        val s = File(cacheDir, "stage")
        s.deleteRecursively()
        s.mkdirs()
        return s
    }

    private fun extract(path: String, toFolder: Boolean) {
        val f = File(path)
        val dstBase = cwd
        work("Mengekstrak ${f.name}") { p ->
            val dest = if (toFolder) Fs.join(dstBase, Fs.uniqueName(dstBase, Archive.baseName(f.name))) else dstBase
            if (!Fs.root) {
                Archive.extract(f, File(dest), p)
            } else {
                val stage = stageDir()
                p("Menyalin arsip...")
                Fs.stageOut(path, stage)
                val out = File(stage, "out")
                out.mkdirs()
                Archive.extract(File(stage, f.name), out, p)
                if (toFolder) Fs.mkdir(dest)
                p("Menyalin hasil ke tujuan...")
                Fs.stageIn(out, dest)
                stage.deleteRecursively()
            }
        }
    }

    private fun doCompress() {
        val paths = selected.toList()
        val et = EditText(this).apply {
            setText(if (paths.size == 1) File(paths[0]).name else "arsip")
        }
        AlertDialog.Builder(this, DLG)
            .setTitle("Buat arsip")
            .setMessage("Nama arsip, lalu pilih format:")
            .setView(et)
            .setPositiveButton("ZIP") { _, _ -> compress(paths, et.text.toString(), "zip") }
            .setNeutralButton("7Z") { _, _ -> compress(paths, et.text.toString(), "7z") }
            .setNegativeButton("TAR.GZ") { _, _ -> compress(paths, et.text.toString(), "tgz") }
            .show()
    }

    private fun compress(paths: List<String>, nameIn: String, fmt: String) {
        val ext = if (fmt == "tgz") ".tar.gz" else ".$fmt"
        val dst = cwd
        selected.clear()
        updateBars()
        work("Membuat arsip") { p ->
            val name = Fs.uniqueName(dst, nameIn.trim().ifEmpty { "arsip" } + ext)
            if (!Fs.root) {
                Archive.compress(paths.map { File(it) }, File(dst, name), fmt, p)
            } else {
                val stage = stageDir()
                val src = File(stage, "src")
                src.mkdirs()
                paths.forEach { p("Menyalin ${File(it).name}..."); Fs.stageOut(it, src) }
                val pack = File(stage, "pack")
                pack.mkdirs()
                Archive.compress(src.listFiles()?.toList() ?: emptyList(), File(pack, name), fmt, p)
                p("Menyimpan arsip...")
                Fs.stageIn(pack, dst)
                stage.deleteRecursively()
            }
        }
    }
}
