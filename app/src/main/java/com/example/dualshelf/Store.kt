package com.example.dualshelf

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.util.TypedValue
import android.widget.Button
import java.io.File

/** Shared persistence for reading progress, read checkmarks, rotations, mode, and shelf settings. */
class Store(private val ctx: Context) {
    private val progress = ctx.getSharedPreferences("progress", Context.MODE_PRIVATE)
    private val totals = ctx.getSharedPreferences("totals", Context.MODE_PRIVATE)
    private val progressPct = ctx.getSharedPreferences("progress_pct", Context.MODE_PRIVATE)
    private val readFlags = ctx.getSharedPreferences("read_flags", Context.MODE_PRIVATE)
    private val settings = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun hasPage(path: String): Boolean = progress.contains(path)
    fun page(path: String): Int = progress.getInt(path, 0)
    fun total(path: String): Int = totals.getInt(path, 0)
    fun isRead(path: String): Boolean = readFlags.getBoolean(path, false)

    fun progressFrac(path: String): Float {
        if (progressPct.contains(path)) return progressPct.getFloat(path, 0f).coerceIn(0f, 1f)
        val t = total(path)
        val p = page(path)
        return if (t > 1 && p > 0) ((p + 1).toFloat() / t).coerceIn(0f, 1f) else 0f
    }

    fun setPage(path: String, index: Int, totalPages: Int, reachedEnd: Boolean = false, frac: Float? = null) {
        progress.edit().putInt(path, index.coerceAtLeast(0)).apply()
        if (totalPages > 0) totals.edit().putInt(path, totalPages).apply()
        if (frac != null) progressPct.edit().putFloat(path, frac.coerceIn(0f, 1f)).apply()
        if (reachedEnd) readFlags.edit().putBoolean(path, true).apply()
    }

    fun setRead(path: String, read: Boolean) {
        readFlags.edit().putBoolean(path, read).apply()
    }

    fun resetBook(path: String) {
        progress.edit().remove(path).apply()
        totals.edit().remove(path).apply()
        progressPct.edit().remove(path).apply()
        readFlags.edit().remove(path).apply()
    }

    fun resetAllProgress() {
        progress.edit().clear().apply()
        totals.edit().clear().apply()
        progressPct.edit().clear().apply()
        readFlags.edit().clear().apply()
    }

    fun comicsDir(): File {
        val saved = settings.getString("comics_dir", null)
        if (!saved.isNullOrBlank()) return File(saved)
        return File(Environment.getExternalStorageDirectory(), "Comics")
    }

    fun setComicsDir(path: String) {
        settings.edit().putString("comics_dir", path).apply()
    }

    fun backgroundFile(): File = File(ctx.filesDir, "shelf_bg.jpg")
    fun hasCustomBackground(): Boolean = backgroundFile().exists()
    fun clearCustomBackground() {
        runCatching { backgroundFile().delete() }
    }

    /** false = Comic (LTR, front to back), true = Manga (RTL, back to front). */
    var isManga: Boolean
        get() = settings.getBoolean("manga_mode", false)
        set(v) = settings.edit().putBoolean("manga_mode", v).apply()

    /** 0 = Name A-Z, 1 = Name Z-A, 2 = Recently modified */
    var sortMode: Int
        get() = settings.getInt("sort_mode", 0)
        set(v) = settings.edit().putInt("sort_mode", v).apply()

    /** 0 = All, 1 = Unread, 2 = Read */
    var filterMode: Int
        get() = settings.getInt("filter_mode", 0)
        set(v) = settings.edit().putInt("filter_mode", v).apply()

    /** Rotation in degrees (0, 90, 180, 270) for screen 1. */
    var rotation1: Int
        get() = normalizeDeg(settings.getInt("rotation_1", 0))
        set(v) = settings.edit().putInt("rotation_1", normalizeDeg(v)).apply()

    /** Rotation in degrees (0, 90, 180, 270) for screen 2. */
    var rotation2: Int
        get() = normalizeDeg(settings.getInt("rotation_2", 0))
        set(v) = settings.edit().putInt("rotation_2", normalizeDeg(v)).apply()
}

fun normalizeDeg(deg: Int): Int = ((deg % 360) + 360) % 360

/** Lists mounted storage roots (internal storage, SD cards, USB drives) accessible via File API. */
fun storageRoots(ctx: Context): List<Pair<String, File>> {
    val sm = ctx.getSystemService(StorageManager::class.java)
    val result = mutableListOf<Pair<String, File>>()
    val seen = mutableSetOf<String>()
    for (vol in sm.storageVolumes) {
        if (vol.state != Environment.MEDIA_MOUNTED && vol.state != Environment.MEDIA_MOUNTED_READ_ONLY) continue
        val dir = vol.directory ?: continue
        if (dir.exists() && seen.add(dir.absolutePath)) {
            val label = vol.getDescription(ctx).ifBlank { if (vol.isPrimary) "Internal storage" else dir.name }
            result += label to dir
        }
    }
    if (result.isEmpty()) {
        result += "Internal storage" to Environment.getExternalStorageDirectory()
    }
    return result
}

/** Converts an ACTION_OPEN_DOCUMENT_TREE URI from externalstorage provider into a File path. */
fun resolveTreeUriToFile(ctx: Context, uri: Uri): File? {
    if (uri.authority != "com.android.externalstorage.documents") return null
    val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return null
    val split = docId.split(':', limit = 2)
    val volId = split.getOrNull(0) ?: return null
    val rel = split.getOrNull(1).orEmpty().trimStart('/')
    val sm = ctx.getSystemService(StorageManager::class.java)
    val base: File? = when {
        volId.equals("primary", ignoreCase = true) -> Environment.getExternalStorageDirectory()
        else -> {
            sm.storageVolumes.firstOrNull {
                it.uuid.equals(volId, ignoreCase = true)
            }?.directory ?: File("/storage/$volId").takeIf { it.exists() }
        }
    }
    return base?.let { if (rel.isEmpty()) it else File(it, rel) }
}

/** Creates a compact, translucent rounded pill button suitable for overlaying on comic pages. */
fun glassButton(ctx: Context, label: String, active: Boolean = false, textSizeSp: Float = 12f): Button {
    val d = ctx.resources.displayMetrics.density
    return Button(ctx).apply {
        text = label
        isAllCaps = false
        setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp)
        minWidth = 0
        minimumWidth = 0
        minHeight = 0
        minimumHeight = 0
        stateListAnimator = null
        elevation = 0f
        setPadding((10 * d).toInt(), (6 * d).toInt(), (10 * d).toInt(), (6 * d).toInt())
        styleGlassButton(this, active)
    }
}

fun styleGlassButton(btn: Button, active: Boolean) {
    val d = btn.resources.displayMetrics.density
    val bg = GradientDrawable().apply {
        cornerRadius = 18 * d
        setColor(if (active) Color.argb(120, 0, 175, 200) else Color.argb(72, 16, 16, 16))
        setStroke(maxOf(1, (1 * d).toInt()),
            if (active) Color.argb(210, 140, 245, 255) else Color.argb(130, 255, 255, 255))
    }
    btn.background = bg
    btn.setTextColor(if (active) Color.WHITE else Color.argb(230, 255, 255, 255))
}
