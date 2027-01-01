package com.example.dualshelf

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.text.TextUtils
import android.view.*
import android.widget.*
import java.io.File
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private data class ShelfItem(
        val file: File,
        val isFolder: Boolean,
        val bookCount: Int = 0,
        val readCount: Int = 0,
        val coverBook: File? = null
    )

    private val store by lazy { Store(this) }
    private lateinit var currentDir: File
    private var allItems = listOf<ShelfItem>()
    private var items = listOf<ShelfItem>()
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var grid: ScrollingShelfGridView
    private lateinit var backBtn: Button
    private lateinit var titleText: TextView
    private lateinit var subtitle: TextView
    private lateinit var emptyView: TextView
    private var customBg: Bitmap? = null
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun isBookFile(f: File) =
        f.isFile && f.extension.lowercase() in BOOK_EXTENSIONS

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        currentDir = store.comicsDir()

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.rgb(42, 26, 16))
            setPadding(dp(10), dp(10), dp(10), dp(10))

            backBtn = glassButton(context, "←", textSizeSp = 15f).apply {
                visibility = View.GONE
                setOnClickListener { navigateUp() }
            }
            addView(backBtn, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })

            val titleCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                titleText = TextView(context).apply {
                    text = "DualShelf"
                    setTextColor(Color.WHITE)
                    textSize = 18f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTypeface(null, Typeface.BOLD)
                }
                addView(titleText)
                subtitle = TextView(context).apply {
                    setTextColor(Color.rgb(210, 185, 160))
                    textSize = 11f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.MIDDLE
                }
                addView(subtitle)
            }
            addView(titleCol, LinearLayout.LayoutParams(0, -2, 1f))

            val menuBtn = glassButton(context, "Menu ⋮", textSizeSp = 12f).apply {
                setOnClickListener { showMenu() }
            }
            addView(menuBtn, LinearLayout.LayoutParams(-2, -2))
        }

        grid = ScrollingShelfGridView(this).apply {
            numColumns = GridView.AUTO_FIT
            columnWidth = dp(120)
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            setOnItemClickListener { _, _, i, _ ->
                val item = items[i]
                if (item.isFolder) {
                    currentDir = item.file
                    setSelection(0)
                    scanLibrary()
                } else {
                    startActivity(Intent(context, ReaderActivity::class.java).putExtra("path", item.file.path))
                }
            }
            setOnItemLongClickListener { _, _, i, _ ->
                val item = items[i]
                if (item.isFolder) showFolderOptions(item) else showBookOptions(item.file)
                true
            }
        }
        grid.adapter = Shelf()

        emptyView = TextView(this).apply {
            setTextColor(Color.rgb(235, 220, 200))
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(24), dp(24), dp(24))
            setShadowLayer(4f, 0f, 1f, Color.argb(200, 0, 0, 0))
            visibility = View.GONE
        }

        val gridWrap = FrameLayout(this).apply {
            addView(grid, FrameLayout.LayoutParams(-1, -1))
            addView(emptyView, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        }

        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(topBar, LinearLayout.LayoutParams(-1, -2))
            addView(gridWrap, LinearLayout.LayoutParams(-1, 0, 1f))
        })

        loadBackground()
    }

    override fun onResume() {
        super.onResume()
        if (!Environment.isExternalStorageManager()) {
            Toast.makeText(this, "Allow file access, then come back", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:$packageName")))
            return
        }
        val root = store.comicsDir()
        if (!isSameOrSubdir(currentDir, root)) {
            currentDir = root
        }
        scanLibrary()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (isInsideSubfolder()) {
            navigateUp()
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }

    private fun isInsideSubfolder(): Boolean {
        val rootPath = runCatching { store.comicsDir().canonicalPath }.getOrElse { store.comicsDir().absolutePath }
        val curPath = runCatching { currentDir.canonicalPath }.getOrElse { currentDir.absolutePath }
        return curPath != rootPath && curPath.startsWith(rootPath + File.separator)
    }

    private fun isSameOrSubdir(dir: File, root: File): Boolean {
        val rootPath = runCatching { root.canonicalPath }.getOrElse { root.absolutePath }
        val curPath = runCatching { dir.canonicalPath }.getOrElse { dir.absolutePath }
        return curPath == rootPath || curPath.startsWith(rootPath + File.separator)
    }

    private fun navigateUp() {
        val root = store.comicsDir()
        val parent = currentDir.parentFile
        currentDir = if (parent != null && isSameOrSubdir(parent, root)) parent else root
        grid.setSelection(0)
        scanLibrary()
    }

    private fun loadBackground() {
        val bgFile = store.backgroundFile()
        if (!bgFile.exists()) {
            customBg = null
            grid.bgBitmap = null
            (grid.adapter as BaseAdapter).notifyDataSetChanged()
            return
        }
        worker.execute {
            val bmp = decodeSampledFile(bgFile, 1440)
            runOnUiThread {
                customBg = bmp
                grid.bgBitmap = bmp
                (grid.adapter as BaseAdapter).notifyDataSetChanged()
            }
        }
    }

    private fun decodeSampledFile(file: File, maxSide: Int): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        var sample = 1
        while (maxOf(opts.outWidth, opts.outHeight) / sample > maxSide) sample *= 2
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun collectBooksRecursive(dir: File): List<File> =
        dir.walk()
            .onEnter { !it.isHidden && it.canRead() }
            .filter { isBookFile(it) }
            .sortedBy { naturalKey(it.name) }
            .toList()

    private fun scanLibrary() {
        val root = store.comicsDir()
        if (!root.exists()) runCatching { root.mkdirs() }
        val dir = if (currentDir.exists() && currentDir.isDirectory) currentDir else root.also { currentDir = it }
        updateHeader()
        worker.execute {
            val children = dir.listFiles()?.toList().orEmpty()
            val folders = children
                .filter { it.isDirectory && !it.isHidden && it.canRead() }
                .map { sub ->
                    val subBooks = collectBooksRecursive(sub)
                    val read = subBooks.count { store.isRead(it.path) }
                    ShelfItem(
                        file = sub,
                        isFolder = true,
                        bookCount = subBooks.size,
                        readCount = read,
                        coverBook = subBooks.firstOrNull()
                    )
                }
            val directBooks = children
                .filter { isBookFile(it) }
                .map { book -> ShelfItem(file = book, isFolder = false) }
            val combined = folders + directBooks
            runOnUiThread {
                if (currentDir.absolutePath == dir.absolutePath) {
                    allItems = combined
                    applyFilterAndSort()
                }
            }
        }
    }

    private fun applyFilterAndSort() {
        val filtered = when (store.filterMode) {
            1 -> allItems.filter { item ->
                if (item.isFolder) item.bookCount == 0 || item.readCount < item.bookCount
                else !store.isRead(item.file.path)
            }
            2 -> allItems.filter { item ->
                if (item.isFolder) item.readCount > 0
                else store.isRead(item.file.path)
            }
            else -> allItems
        }
        val comparator: Comparator<ShelfItem> = when (store.sortMode) {
            1 -> compareByDescending { naturalKey(it.file.name) }
            2 -> compareByDescending { it.file.lastModified() }
            else -> compareBy { naturalKey(it.file.name) }
        }
        // Keep folders grouped ahead of books
        val sortedFolders = filtered.filter { it.isFolder }.sortedWith(comparator)
        val sortedBooks = filtered.filter { !it.isFolder }.sortedWith(comparator)
        items = sortedFolders + sortedBooks

        (grid.adapter as BaseAdapter).notifyDataSetChanged()
        updateHeader()
        if (items.isEmpty()) {
            val dir = currentDir.path
            emptyView.text = when {
                allItems.isEmpty() -> "No folders or books found in:\n$dir\n\nTap Menu ⋮ to choose another folder (like an SD card)."
                store.filterMode == 1 -> "Everything here is marked read! \nTap Menu ⋮ → Filter to show All."
                else -> "Nothing marked read here yet.\nTap Menu ⋮ → Filter to show All."
            }
            emptyView.visibility = View.VISIBLE
        } else {
            emptyView.visibility = View.GONE
        }
    }

    private fun updateHeader() {
        val inSub = isInsideSubfolder()
        backBtn.visibility = if (inSub) View.VISIBLE else View.GONE
        titleText.text = if (inSub) currentDir.name else "DualShelf"

        val folderCount = allItems.count { it.isFolder }
        val directBooks = allItems.filter { !it.isFolder }
        val totalBooks = directBooks.size + allItems.filter { it.isFolder }.sumOf { it.bookCount }
        val readBooks = directBooks.count { store.isRead(it.file.path) } +
            allItems.filter { it.isFolder }.sumOf { it.readCount }
        val filterLabel = when (store.filterMode) {
            1 -> " · Unread"
            2 -> " · Read"
            else -> ""
        }
        val locLabel = if (inSub) {
            "${store.comicsDir().name.ifBlank { "Root" }} / ${currentDir.name}"
        } else {
            store.comicsDir().name.ifBlank { store.comicsDir().path }
        }
        val folderPart = if (folderCount > 0) " · $folderCount ${if (folderCount == 1) "folder" else "folders"}" else ""
        subtitle.text = "$locLabel$folderPart · $readBooks/$totalBooks read$filterLabel"
    }

    private fun showFolderOptions(item: ShelfItem) {
        val labels = arrayOf(
            "Open folder",
            "Mark all books inside as read",
            "Mark all books inside as unread",
            "Reset progress in folder"
        )
        AlertDialog.Builder(this)
            .setTitle("${item.file.name} (${item.readCount}/${item.bookCount} read)")
            .setItems(labels) { _, which ->
                when (which) {
                    0 -> {
                        currentDir = item.file
                        grid.setSelection(0)
                        scanLibrary()
                    }
                    1 -> updateFolderBooks(item.file) { store.setRead(it.path, true) }
                    2 -> updateFolderBooks(item.file) { store.setRead(it.path, false) }
                    3 -> updateFolderBooks(item.file) { store.resetBook(it.path) }
                }
            }
            .show()
    }

    private fun updateFolderBooks(dir: File, action: (File) -> Unit) {
        worker.execute {
            collectBooksRecursive(dir).forEach(action)
            runOnUiThread { scanLibrary() }
        }
    }

    private fun showBookOptions(f: File) {
        val read = store.isRead(f.path)
        val hasSaved = store.hasPage(f.path)
        val saved = store.page(f.path)
        val total = store.total(f.path)
        val openLabel = if (hasSaved) {
            if (total > 0) "Resume (page ${saved + 1} / $total)" else "Resume (page ${saved + 1})"
        } else "Open book"
        val labels = arrayOf(
            openLabel,
            if (read) "Mark as unread" else "Mark as read",
            "Reset progress"
        )
        AlertDialog.Builder(this)
            .setTitle(f.nameWithoutExtension)
            .setItems(labels) { _, which ->
                when (which) {
                    0 -> startActivity(Intent(this, ReaderActivity::class.java).putExtra("path", f.path))
                    1 -> {
                        store.setRead(f.path, !read)
                        applyFilterAndSort()
                    }
                    2 -> {
                        store.resetBook(f.path)
                        applyFilterAndSort()
                    }
                }
            }
            .show()
    }

    private fun showMenu() {
        val filterName = arrayOf("All", "Unread", "Read")[store.filterMode.coerceIn(0, 2)]
        val sortName = arrayOf("Name (A–Z)", "Name (Z–A)", "Recently modified")[store.sortMode.coerceIn(0, 2)]
        val bgName = if (store.hasCustomBackground()) "Custom image" else "Default"
        val menuItems = arrayOf(
            "Comics folder…",
            "Background: $bgName…",
            "Filter: $filterName",
            "Sort: $sortName",
            "Refresh library",
            "Clear cover cache",
            "Reset all reading progress…"
        )
        AlertDialog.Builder(this)
            .setTitle("DualShelf Menu")
            .setItems(menuItems) { _, which ->
                when (which) {
                    0 -> showFolderRootPicker()
                    1 -> showBackgroundDialog()
                    2 -> showFilterDialog()
                    3 -> showSortDialog()
                    4 -> scanLibrary()
                    5 -> {
                        worker.execute {
                            cacheDir.listFiles()?.forEach { if (it.extension == "jpg") it.delete() }
                            runOnUiThread {
                                Toast.makeText(this, "Cover cache cleared", Toast.LENGTH_SHORT).show()
                                (grid.adapter as BaseAdapter).notifyDataSetChanged()
                            }
                        }
                    }
                    6 -> confirmResetAll()
                }
            }
            .show()
    }

    private fun showBackgroundDialog() {
        val options = if (store.hasCustomBackground()) {
            arrayOf("Choose background image…", "Use default wood background")
        } else {
            arrayOf("Choose background image…")
        }
        AlertDialog.Builder(this)
            .setTitle("Shelf background")
            .setItems(options) { _, which ->
                if (which == 0) launchBackgroundPicker()
                else {
                    store.clearCustomBackground()
                    loadBackground()
                    Toast.makeText(this, "Default background restored", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    @Suppress("DEPRECATION")
    private fun launchBackgroundPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }
        runCatching { startActivityForResult(intent, REQ_PICK_BG) }
            .onFailure { Toast.makeText(this, "No image picker available", Toast.LENGTH_LONG).show() }
    }

    private fun saveBackgroundFromUri(uri: Uri) {
        worker.execute {
            val saved = runCatching {
                val raw = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@runCatching false
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching false
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1440) sample *= 2
                val bmp = BitmapFactory.decodeByteArray(
                    raw, 0, raw.size,
                    BitmapFactory.Options().apply { inSampleSize = sample }
                ) ?: return@runCatching false
                store.backgroundFile().outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
                true
            }.getOrDefault(false)
            runOnUiThread {
                if (saved) {
                    loadBackground()
                    Toast.makeText(this, "Background updated", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "Couldn't load that image", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun showFilterDialog() {
        val options = arrayOf("All items", "Unread only", "Read only")
        AlertDialog.Builder(this)
            .setTitle("Filter shelf")
            .setSingleChoiceItems(options, store.filterMode.coerceIn(0, 2)) { d, which ->
                store.filterMode = which
                d.dismiss()
                applyFilterAndSort()
            }
            .show()
    }

    private fun showSortDialog() {
        val options = arrayOf("Name (A–Z)", "Name (Z–A)", "Recently modified")
        AlertDialog.Builder(this)
            .setTitle("Sort shelf")
            .setSingleChoiceItems(options, store.sortMode.coerceIn(0, 2)) { d, which ->
                store.sortMode = which
                d.dismiss()
                applyFilterAndSort()
            }
            .show()
    }

    private fun confirmResetAll() {
        AlertDialog.Builder(this)
            .setTitle("Reset all progress?")
            .setMessage("This clears saved pages and read checkmarks for all books.")
            .setPositiveButton("Reset") { _, _ ->
                store.resetAllProgress()
                scanLibrary()
                Toast.makeText(this, "Reading progress reset", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showFolderRootPicker() {
        val roots = storageRoots(this)
        val current = store.comicsDir().path
        val labels = roots.map { (name, dir) -> "$name\n${dir.path}" } + "System folder picker (SD card / custom)"
        AlertDialog.Builder(this)
            .setTitle("Comics folder\nCurrent: $current")
            .setItems(labels.toTypedArray()) { _, which ->
                if (which < roots.size) {
                    browseFolder(roots[which].second, roots[which].second)
                } else {
                    launchSystemFolderPicker()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun browseFolder(dir: File, root: File) {
        val subDirs = dir.listFiles { f -> f.isDirectory && !f.isHidden && f.canRead() }
            ?.sortedBy { naturalKey(it.name) }
            .orEmpty()
        val hasParent = dir.parentFile != null && dir.absolutePath != root.absolutePath
        val entries = mutableListOf<String>()
        if (hasParent) entries += "⬆ .. (Parent folder)"
        entries.addAll(subDirs.map { "📁 ${it.name}" })
        if (entries.isEmpty()) entries += "(No subfolders here)"

        AlertDialog.Builder(this)
            .setTitle(dir.path)
            .setItems(entries.toTypedArray()) { _, which ->
                when {
                    hasParent && which == 0 -> browseFolder(dir.parentFile!!, root)
                    subDirs.isNotEmpty() -> {
                        val idx = if (hasParent) which - 1 else which
                        browseFolder(subDirs[idx], root)
                    }
                    else -> browseFolder(dir, root)
                }
            }
            .setPositiveButton("Use this folder") { _, _ ->
                selectComicsFolder(dir)
            }
            .setNeutralButton("Change storage") { _, _ -> showFolderRootPicker() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    @Suppress("DEPRECATION")
    private fun launchSystemFolderPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        runCatching { startActivityForResult(intent, REQ_PICK_FOLDER) }
            .onFailure { Toast.makeText(this, "No system folder picker available", Toast.LENGTH_LONG).show() }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            REQ_PICK_FOLDER -> {
                runCatching {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val file = resolveTreeUriToFile(this, uri)
                if (file != null && file.exists() && file.isDirectory) {
                    selectComicsFolder(file)
                } else {
                    Toast.makeText(this, "Couldn't access that folder path; try choosing via storage list", Toast.LENGTH_LONG).show()
                }
            }
            REQ_PICK_BG -> saveBackgroundFromUri(uri)
        }
    }

    private fun selectComicsFolder(dir: File) {
        store.setComicsDir(dir.absolutePath)
        currentDir = dir
        grid.setSelection(0)
        Toast.makeText(this, "Comics folder set to:\n${dir.path}", Toast.LENGTH_LONG).show()
        scanLibrary()
    }

    private fun cover(f: File): Bitmap? {
        val cache = File(cacheDir, "${f.path.hashCode()}_${f.lastModified()}.jpg")
        if (cache.exists()) return BitmapFactory.decodeFile(cache.path)
        return runCatching { Book.open(f).use { it.page(0, 500) } }.getOrNull()?.also { bmp ->
            cache.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        }
    }

    private inner class Shelf : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(i: Int) = items[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, old: View?, parent: ViewGroup): View {
            val cell = old as? LinearLayout ?: LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                val coverFrame = FrameLayout(context).apply {
                    // Subtle stacked card behind folders to make subfolders unmistakably distinct
                    addView(View(context).apply {
                        background = GradientDrawable().apply {
                            cornerRadius = dp(6).toFloat()
                            setColor(Color.argb(170, 184, 134, 62))
                            setStroke(dp(1), Color.argb(180, 240, 205, 135))
                        }
                        visibility = View.GONE
                    }, FrameLayout.LayoutParams(-1, -1).apply {
                        leftMargin = dp(14)
                        rightMargin = dp(6)
                        topMargin = dp(18)
                        bottomMargin = dp(4)
                    })
                    // Cover image (for books or folder preview)
                    addView(ImageView(context).apply {
                        scaleType = ImageView.ScaleType.FIT_END
                        setPadding(dp(8), dp(12), dp(8), 0)
                    }, FrameLayout.LayoutParams(-1, -1))
                    // Empty folder icon fallback
                    addView(FolderIconView(context).apply {
                        visibility = View.GONE
                    }, FrameLayout.LayoutParams(-1, -1))
                    // Read checkmark badge
                    addView(CheckBadgeView(context).apply {
                        visibility = View.GONE
                    }, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.TOP or Gravity.END).apply {
                        topMargin = dp(8)
                        rightMargin = dp(6)
                    })
                    // Folder pill badge (bottom-right) showing book count / progress
                    addView(TextView(context).apply {
                        textSize = 10f
                        setTextColor(Color.WHITE)
                        setPadding(dp(6), dp(2), dp(6), dp(2))
                        background = GradientDrawable().apply {
                            cornerRadius = dp(10).toFloat()
                            setColor(Color.argb(195, 36, 24, 14))
                            setStroke(maxOf(1, dp(1)), Color.argb(180, 226, 174, 86))
                        }
                        visibility = View.GONE
                    }, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
                        rightMargin = dp(8)
                        bottomMargin = dp(6)
                    })
                    // Progress bar track + fill at the bottom edge of the cover
                    val barTrack = FrameLayout(context).apply {
                        setBackgroundColor(Color.argb(140, 0, 0, 0))
                        addView(View(context).apply {
                            setBackgroundColor(Color.rgb(90, 210, 140))
                        }, FrameLayout.LayoutParams(0, -1, Gravity.START))
                        visibility = View.GONE
                    }
                    addView(barTrack, FrameLayout.LayoutParams(-1, dp(4), Gravity.BOTTOM).apply {
                        leftMargin = dp(8)
                        rightMargin = dp(8)
                    })
                }
                addView(coverFrame, -1, dp(165))
                addView(View(context).apply { setBackgroundColor(Color.rgb(170, 122, 76)) }, -1, dp(12))
                addView(TextView(context).apply {
                    setTextColor(Color.WHITE)
                    maxLines = 2
                    minLines = 2
                    gravity = Gravity.CENTER
                    textSize = 12f
                    setPadding(dp(4), dp(2), dp(4), dp(2))
                })
            }

            val coverFrame = cell.getChildAt(0) as FrameLayout
            val folderBack = coverFrame.getChildAt(0)
            val image = coverFrame.getChildAt(1) as ImageView
            val folderIcon = coverFrame.getChildAt(2)
            val badge = coverFrame.getChildAt(3)
            val folderPill = coverFrame.getChildAt(4) as TextView
            val barTrack = coverFrame.getChildAt(5) as FrameLayout
            val barFill = barTrack.getChildAt(0)
            val titleView = cell.getChildAt(2) as TextView

            val item = items[i]
            val title = if (item.isFolder) item.file.name else item.file.nameWithoutExtension
            titleView.text = title
            if (customBg != null) {
                titleView.setShadowLayer(4f, 0f, 1.5f, Color.argb(235, 0, 0, 0))
            } else {
                titleView.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            }

            val frac: Float
            val completed: Boolean
            if (item.isFolder) {
                folderBack.visibility = View.VISIBLE
                folderPill.visibility = View.VISIBLE
                folderPill.text = if (item.bookCount > 0) "${item.readCount}/${item.bookCount}" else "Empty"
                completed = item.bookCount > 0 && item.readCount == item.bookCount
                frac = if (!completed && item.bookCount > 0 && item.readCount > 0) {
                    (item.readCount.toFloat() / item.bookCount).coerceIn(0f, 1f)
                } else 0f
                val preview = item.coverBook
                image.setImageDrawable(null)
                if (preview == null) {
                    image.tag = null
                    folderIcon.visibility = View.VISIBLE
                } else {
                    folderIcon.visibility = View.GONE
                    image.setPadding(dp(8), dp(24), dp(14), dp(8))
                    image.tag = preview
                    worker.execute {
                        if (image.tag != preview) return@execute
                        val bmp = cover(preview)
                        runOnUiThread {
                            if (image.tag == preview) {
                                if (bmp != null) image.setImageBitmap(bmp)
                                else folderIcon.visibility = View.VISIBLE
                            }
                        }
                    }
                }
            } else {
                folderBack.visibility = View.GONE
                folderIcon.visibility = View.GONE
                folderPill.visibility = View.GONE
                image.setPadding(dp(8), dp(12), dp(8), 0)
                val f = item.file
                completed = store.isRead(f.path)
                val hasSaved = store.hasPage(f.path)
                frac = if (!completed && hasSaved) store.progressFrac(f.path) else 0f
                image.setImageDrawable(null)
                image.tag = f
                worker.execute {
                    if (image.tag != f) return@execute
                    val bmp = cover(f)
                    runOnUiThread { if (image.tag == f) image.setImageBitmap(bmp) }
                }
            }

            badge.visibility = if (completed) View.VISIBLE else View.GONE
            if (frac > 0f) {
                barTrack.visibility = View.VISIBLE
                barTrack.tag = frac
                barTrack.post {
                    val curFrac = (barTrack.tag as? Float) ?: return@post
                    val w = barTrack.width
                    if (w > 0) {
                        barFill.layoutParams = (barFill.layoutParams as FrameLayout.LayoutParams).apply {
                            width = (w * curFrac).toInt().coerceAtLeast(dp(4))
                        }
                    }
                }
            } else {
                barTrack.tag = null
                barTrack.visibility = View.GONE
            }
            return cell
        }
    }

    companion object {
        private val BOOK_EXTENSIONS = setOf("cbz", "cbr", "pdf")
        private const val REQ_PICK_FOLDER = 1001
        private const val REQ_PICK_BG = 1002
    }
}
