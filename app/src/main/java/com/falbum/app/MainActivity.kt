package com.falbum.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Point
import android.graphics.RectF
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.Layout
import android.text.Spanned
import android.text.style.AlignmentSpan
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.TextWatcher
import android.text.InputType
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.view.Gravity
import android.content.ClipboardManager
import android.content.ClipData
import android.view.MotionEvent
import android.view.DragEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.provider.OpenableColumns
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.falbum.app.data.Folder
import com.falbum.app.data.Library
import com.falbum.app.data.LibraryStorage
import com.falbum.app.data.Note
import com.falbum.app.data.NoteVersion
import com.falbum.app.data.TrashEntry
import com.falbum.app.data.PortableLibraryCodec
import com.falbum.app.editor.RichText
import com.falbum.app.export.DocumentExporter
import com.falbum.app.export.ExportChapter
import java.util.Collections
import java.util.ArrayDeque
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    private enum class Screen { HOME, FOLDER, EDITOR, READER, VERSION, SETTINGS, TRASH, TRASH_PREVIEW }
    private enum class HeaderActionIcon { BACK, PENCIL, BOOK, HISTORY, EXPORT, IMPORT, SETTINGS, CHECK, TRASH, GRIP, SEARCH, RESTORE }
    private enum class ExportFormat(val extension: String, val mimeType: String) {
        TXT("txt", "text/plain"),
        DOCX("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
        PDF("pdf", "application/pdf"),
        FALBUM("falbum.json", "application/json")
    }

    private data class Palette(
        val background: Int,
        val surface: Int,
        val text: Int,
        val secondary: Int,
        val accent: Int,
        val outline: Int,
        val editor: Int
    )

    private data class EditorSnapshot(
        val content: SpannableStringBuilder,
        val selectionStart: Int,
        val selectionEnd: Int
    )

    private data class DragToken(val kind: String, val itemId: String)

    private val light = Palette(
        background = Color.rgb(247, 244, 239),
        surface = Color.WHITE,
        text = Color.rgb(43, 42, 40),
        secondary = Color.rgb(125, 119, 111),
        accent = Color.rgb(190, 96, 65),
        outline = Color.rgb(226, 220, 211),
        editor = Color.rgb(255, 254, 251)
    )
    private val dark = Palette(
        background = Color.rgb(24, 25, 28),
        surface = Color.rgb(35, 37, 42),
        text = Color.rgb(239, 237, 232),
        secondary = Color.rgb(166, 164, 158),
        accent = Color.rgb(232, 137, 101),
        outline = Color.rgb(66, 68, 74),
        editor = Color.rgb(29, 30, 34)
    )

    private lateinit var storage: LibraryStorage
    private var library = Library()
    private var screen = Screen.HOME
    private var previousScreen: Screen? = null
    private var currentFolderId: String? = null
    private var currentNoteId: String? = null
    private var currentVersionId: String? = null
    private var currentTrashEntryId: String? = null
    private var homeSearchApplied = ""
    private var folderSearchApplied = ""
    private var folderSearchOwnerId: String? = null
    private var activeTextSearchQuery = ""
    private var activeTextSearchTarget: TextView? = null
    private var activeTextSearchMatches: List<IntRange> = emptyList()
    private var activeTextSearchIndex = 0
    private val activeSearchSpans = mutableListOf<BackgroundColorSpan>()
    private var reorderIndicator: View? = null
    private var reorderSourceView: View? = null
    private var reorderContainer: LinearLayout? = null
    private var reorderDropIndex: Int? = null
    private var versionTitleField: EditText? = null
    private var versionReturnScreen: Screen? = null
    private var rootLayout: LinearLayout? = null
    private var titleField: EditText? = null
    private var bodyField: EditText? = null
    private var readerTextView: TextView? = null
    private var readerContent: SpannableStringBuilder? = null
    private var readerSelection: Pair<Int, Int>? = null
    private var versionTextView: TextView? = null
    private var versionContent: SpannableStringBuilder? = null
    private var versionSelection: Pair<Int, Int>? = null
    private var pendingExportChapters: List<ExportChapter> = emptyList()
    private var pendingExportBaseName: String = "f-album"
    private var pendingExportFormat: ExportFormat = ExportFormat.TXT
    private var pendingPortableJson: String? = null
    private var pendingBold = false
    private var pendingItalic = false
    private var pendingUnderline = false
    private var pendingStrike = false
    private var pendingHighlight: Int? = null
    private var pendingForeground: Int? = null
    private var replacingParagraphIndent = false
    private var rememberedEditorSelection: Pair<Int, Int>? = null
    private var suppressUndoTracking = false
    private var undoGroupDepth = 0
    private var lastUndoWasTyping = false
    private var lastTypingUndoAt = 0L
    private val undoSnapshots = ArrayDeque<EditorSnapshot>()
    private val redoSnapshots = ArrayDeque<EditorSnapshot>()
    private val saveHandler = Handler(Looper.getMainLooper())
    private val delayedSave = Runnable {
        if (::storage.isInitialized) storage.save(library)
    }

    private val colors: Palette get() = if (storage.isDarkTheme()) dark else light

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        storage = LibraryStorage(this)
        library = storage.load()
        applySystemBars()
        renderHome()
    }

    override fun onPause() {
        saveCurrentNote()
        saveHandler.removeCallbacks(delayedSave)
        super.onPause()
    }

    @Deprecated("Deprecated in Android SDK; retained for a simple native back-stack")
    override fun onBackPressed() {
        when (screen) {
            Screen.EDITOR -> {
                saveCurrentNote()
                if (previousScreen == Screen.READER) {
                    previousScreen = null
                    renderReader()
                } else {
                    previousScreen = null
                    screen = Screen.FOLDER
                    renderFolder()
                }
            }
            Screen.READER -> {
                saveCurrentNote()
                if (previousScreen == Screen.EDITOR) {
                    previousScreen = null
                    renderEditor()
                } else {
                    previousScreen = null
                    screen = Screen.FOLDER
                    renderFolder()
                }
            }
            Screen.VERSION -> {
                val returnTo = versionReturnScreen ?: Screen.READER
                val selectedVersion = currentNote()?.history?.firstOrNull { it.id == currentVersionId }
                if (selectedVersion != null) {
                    selectedVersion.title = versionTitleField?.text?.toString()?.trim()?.ifBlank { "Версия" }
                        ?: selectedVersion.title
                }
                saveLibrary()
                versionTitleField = null
                versionTextView = null
                versionContent = null
                versionSelection = null
                currentVersionId = null
                versionReturnScreen = null
                when (returnTo) {
                    Screen.EDITOR -> renderEditor()
                    Screen.READER -> renderReader()
                    Screen.FOLDER -> renderFolder()
                    else -> renderReader()
                }
            }
            Screen.FOLDER -> {
                previousScreen = null
                screen = Screen.HOME
                currentFolderId = null
                renderHome()
            }
            Screen.SETTINGS, Screen.TRASH -> {
                screen = Screen.HOME
                renderHome()
            }
            Screen.TRASH_PREVIEW -> {
                currentTrashEntryId = null
                renderTrash()
            }
            Screen.HOME -> super.onBackPressed()
        }
    }

    private fun applySystemBars() {
        val p = colors
        window.statusBarColor = p.background
        window.navigationBarColor = p.background
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = if (storage.isDarkTheme()) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun newRoot(): LinearLayout {
        applySystemBars()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colors.background)
            clipChildren = true
            clipToPadding = true
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        rootLayout = root
        setContentView(root)
        return root
    }

    private fun text(
        value: String,
        size: Float = 16f,
        color: Int = colors.text,
        bold: Boolean = false
    ): TextView = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        gravity = Gravity.CENTER_VERTICAL
        includeFontPadding = true
    }

    private fun clickableText(
        value: String,
        onClick: () -> Unit,
        size: Float = 16f,
        color: Int = colors.text,
        bold: Boolean = false
    ): TextView = text(value, size, color, bold).apply {
        gravity = Gravity.CENTER
        setPadding(dp(10), dp(8), dp(10), dp(8))
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
        background = roundedDrawable(colors.surface, dp(10), colors.outline, dp(1))
    }

    private fun dialogBuilder(): AlertDialog.Builder {
        val theme = if (storage.isDarkTheme()) {
            android.R.style.Theme_Material_Dialog_Alert
        } else {
            android.R.style.Theme_Material_Light_Dialog_Alert
        }
        return AlertDialog.Builder(this, theme)
    }

    private fun roundedDrawable(fill: Int, radius: Int, stroke: Int? = null, strokeWidth: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = radius.toFloat()
            if (stroke != null && strokeWidth > 0) setStroke(strokeWidth, stroke)
        }

    private fun headerIconFor(label: String): HeaderActionIcon? = when (label) {
        "Изменить" -> HeaderActionIcon.PENCIL
        "Чтение", "Читать" -> HeaderActionIcon.BOOK
        "История" -> HeaderActionIcon.HISTORY
        "Экспорт" -> HeaderActionIcon.EXPORT
        "Импорт" -> HeaderActionIcon.IMPORT
        "Настройки" -> HeaderActionIcon.SETTINGS
        "Удалить", "Корзина" -> HeaderActionIcon.TRASH
        "Поиск" -> HeaderActionIcon.SEARCH
        "Восстановить" -> HeaderActionIcon.RESTORE
        else -> null
    }

    /** A ScrollView that can temporarily refuse EditText's automatic cursor-visibility scrolls. */
    private class ViewportLockedScrollView(context: Context) : ScrollView(context) {
        private var lockAutoScroll = false
        private val releaseLock = Runnable { lockAutoScroll = false }
        val isHoldingViewport: Boolean get() = lockAutoScroll

        fun holdViewport(durationMs: Long = 180L) {
            removeCallbacks(releaseLock)
            lockAutoScroll = true
            postDelayed(releaseLock, durationMs)
        }

        override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
            // A real finger gesture always wins over a pending toolbar viewport restore.
            if (event.actionMasked == MotionEvent.ACTION_DOWN && lockAutoScroll) {
                removeCallbacks(releaseLock)
                lockAutoScroll = false
            }
            return super.onInterceptTouchEvent(event)
        }

        override fun requestChildRectangleOnScreen(
            child: View,
            rectangle: Rect,
            immediate: Boolean
        ): Boolean {
            if (lockAutoScroll) return true
            return super.requestChildRectangleOnScreen(child, rectangle, immediate)
        }
    }

    /** Draw every header glyph into the same 24dp viewport with identical centring and stroke. */
    private fun headerGlyph(icon: HeaderActionIcon): View = object : View(this) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colors.accent
            style = Paint.Style.STROKE
            strokeWidth = 1.25f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val density = resources.displayMetrics.density
            val iconSize = dp(24).toFloat()
            val save = canvas.save()
            canvas.translate((width - iconSize) / 2f, (height - iconSize) / 2f)
            canvas.scale(density, density)

            when (icon) {
                HeaderActionIcon.BACK -> {
                    canvas.drawLine(19.5f, 12f, 4.5f, 12f, paint)
                    canvas.drawLine(4.5f, 12f, 11f, 5.5f, paint)
                    canvas.drawLine(4.5f, 12f, 11f, 18.5f, paint)
                }
                HeaderActionIcon.PENCIL -> {
                    val body = Path().apply {
                        moveTo(4.2f, 18.8f)
                        lineTo(6.4f, 13.2f)
                        lineTo(16.7f, 2.9f)
                        lineTo(21.1f, 7.3f)
                        lineTo(10.8f, 17.6f)
                        close()
                    }
                    canvas.drawPath(body, paint)
                    canvas.drawLine(4.2f, 18.8f, 10.8f, 17.6f, paint)
                    canvas.drawLine(15.2f, 4.4f, 19.6f, 8.8f, paint)
                }
                HeaderActionIcon.BOOK -> {
                    val left = Path().apply {
                        moveTo(12f, 5.5f)
                        cubicTo(8.9f, 3.6f, 5.3f, 3.9f, 2.7f, 5.2f)
                        lineTo(2.7f, 19.2f)
                        cubicTo(6.1f, 17.7f, 9.2f, 18.1f, 12f, 20.2f)
                        close()
                    }
                    val right = Path().apply {
                        moveTo(12f, 5.5f)
                        cubicTo(15.1f, 3.6f, 18.7f, 3.9f, 21.3f, 5.2f)
                        lineTo(21.3f, 19.2f)
                        cubicTo(17.9f, 17.7f, 14.8f, 18.1f, 12f, 20.2f)
                        close()
                    }
                    canvas.drawPath(left, paint)
                    canvas.drawPath(right, paint)
                    canvas.drawLine(12f, 5.5f, 12f, 20.2f, paint)
                }
                HeaderActionIcon.HISTORY -> {
                    // Clock wrapped by a nearly complete counter-clockwise return arrow.
                    // The arrowhead sits at the left opening of the circular stroke,
                    // matching the supplied reference while keeping the app's thin outline.
                    canvas.drawArc(RectF(3.1f, 3.1f, 20.9f, 20.9f), 135f, -315f, false, paint)
                    val arrowHead = Path().apply {
                        // Downward-pointing head at the left opening, as in the reference.
                        moveTo(0.8f, 12.0f)
                        lineTo(4.5f, 16.8f)
                        lineTo(8.2f, 12.0f)
                    }
                    canvas.drawPath(arrowHead, paint)
                    canvas.drawLine(12f, 6.8f, 12f, 12f, paint)
                    canvas.drawLine(12f, 12f, 16.2f, 14.5f, paint)
                }
                HeaderActionIcon.EXPORT -> {
                    canvas.drawLine(3.2f, 18.8f, 20.8f, 18.8f, paint)
                    canvas.drawLine(5f, 21f, 19f, 21f, paint)
                    canvas.drawLine(12f, 3.5f, 12f, 14.8f, paint)
                    canvas.drawLine(7.5f, 8f, 12f, 3.5f, paint)
                    canvas.drawLine(16.5f, 8f, 12f, 3.5f, paint)
                }
                HeaderActionIcon.IMPORT -> {
                    canvas.drawLine(3.2f, 18.8f, 20.8f, 18.8f, paint)
                    canvas.drawLine(5f, 21f, 19f, 21f, paint)
                    canvas.drawLine(12f, 3.5f, 12f, 14.8f, paint)
                    canvas.drawLine(7.5f, 10.3f, 12f, 14.8f, paint)
                    canvas.drawLine(16.5f, 10.3f, 12f, 14.8f, paint)
                }
                HeaderActionIcon.SETTINGS -> {
                    canvas.drawCircle(12f, 12f, 4.1f, paint)
                    canvas.drawCircle(12f, 12f, 1.4f, paint)
                    for (angle in 0 until 8) {
                        val radians = Math.toRadians(angle * 45.0)
                        val x1 = 12f + (5.5 * kotlin.math.cos(radians)).toFloat()
                        val y1 = 12f + (5.5 * kotlin.math.sin(radians)).toFloat()
                        val x2 = 12f + (8.4 * kotlin.math.cos(radians)).toFloat()
                        val y2 = 12f + (8.4 * kotlin.math.sin(radians)).toFloat()
                        canvas.drawLine(x1, y1, x2, y2, paint)
                    }
                }
                HeaderActionIcon.TRASH -> {
                    canvas.drawLine(5f, 6.5f, 19f, 6.5f, paint)
                    canvas.drawLine(9f, 3.5f, 15f, 3.5f, paint)
                    canvas.drawRoundRect(RectF(6.5f, 7.5f, 17.5f, 21f), 1.5f, 1.5f, paint)
                    canvas.drawLine(10f, 10f, 10f, 18f, paint)
                    canvas.drawLine(14f, 10f, 14f, 18f, paint)
                }
                HeaderActionIcon.GRIP -> {
                    canvas.drawLine(4.5f, 10.2f, 19.5f, 10.2f, paint)
                    canvas.drawLine(4.5f, 13.8f, 19.5f, 13.8f, paint)
                }
                HeaderActionIcon.SEARCH -> {
                    canvas.drawCircle(10.3f, 10.3f, 6.1f, paint)
                    canvas.drawLine(14.8f, 14.8f, 21f, 21f, paint)
                }
                HeaderActionIcon.RESTORE -> {
                    // Up arrow: restore an item from the trash back to the library.
                    canvas.drawLine(12f, 20f, 12f, 4f, paint)
                    canvas.drawLine(12f, 4f, 4.5f, 11.5f, paint)
                    canvas.drawLine(12f, 4f, 19.5f, 11.5f, paint)
                }
                HeaderActionIcon.CHECK -> {
                    canvas.drawLine(4.8f, 12.2f, 9.4f, 16.6f, paint)
                    canvas.drawLine(9.4f, 16.6f, 19.5f, 6.4f, paint)
                }
            }
            canvas.restoreToCount(save)
        }
    }

    /** Icon-only buttons share one square frame and one centred 24dp glyph. */
    private fun headerIconButton(
        icon: HeaderActionIcon,
        description: String,
        action: () -> Unit
    ): View = FrameLayout(this).apply {
        background = roundedDrawable(colors.surface, dp(9), colors.outline, dp(1))
        isClickable = true
        isFocusable = false
        contentDescription = description
        addView(headerGlyph(icon), FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
        setOnClickListener { action() }
    }

    /** Reading/editor buttons keep their labels inside the same 42dp-high outlined button. */
    private fun labeledHeaderIconButton(
        icon: HeaderActionIcon,
        description: String,
        action: () -> Unit
    ): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        setPadding(dp(8), 0, dp(9), 0)
        background = roundedDrawable(colors.surface, dp(9), colors.outline, dp(1))
        isClickable = true
        isFocusable = false
        addView(headerGlyph(icon), LinearLayout.LayoutParams(dp(24), dp(24)).apply {
            marginEnd = dp(5)
        })
        val label = if (icon == HeaderActionIcon.PENCIL) "Редактор" else "Чтение"
        addView(text(label, 12f, colors.accent, true).apply {
            gravity = Gravity.CENTER
            includeFontPadding = false
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
        contentDescription = description
        setOnClickListener { action() }
    }

    private fun buildTopBar(
        title: String,
        back: Boolean = false,
        actions: List<Pair<String, () -> Unit>> = emptyList()
    ): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(4), dp(12), dp(4))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(58))
        }
        if (back) {
            val backButton = headerIconButton(HeaderActionIcon.BACK, "Назад") { onBackPressed() }
            bar.addView(backButton, LinearLayout.LayoutParams(dp(42), dp(42)).apply {
                marginEnd = dp(8)
            })
        }
        bar.addView(text(title, 21f, colors.text, true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        actions.forEach { (label, action) ->
            val icon = headerIconFor(label)
            val button = when (icon) {
                HeaderActionIcon.PENCIL, HeaderActionIcon.BOOK -> labeledHeaderIconButton(icon, label, action)
                null -> clickableText(label, action, 14f, colors.accent, true)
                else -> headerIconButton(icon, label, action)
            }
            val params = when (icon) {
                HeaderActionIcon.PENCIL, HeaderActionIcon.BOOK, null ->
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(42))
                else -> LinearLayout.LayoutParams(dp(42), dp(42))
            }
            params.marginStart = dp(5)
            bar.addView(button, params)
        }
        return bar
    }

    private fun rowIconButton(
        icon: HeaderActionIcon,
        description: String,
        action: () -> Unit
    ): FrameLayout = FrameLayout(this).apply {
        background = roundedDrawable(colors.surface, dp(9), colors.outline, dp(1))
        isClickable = true
        isFocusable = false
        contentDescription = description
        addView(headerGlyph(icon), FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        setOnClickListener { action() }
    }

    private fun markerButtonView(
        description: String,
        onDown: () -> Unit,
        onClick: () -> Unit
    ): View = FrameLayout(this).apply {
        background = roundedDrawable(colors.surface, dp(9), colors.outline, dp(1))
        isClickable = true
        isFocusable = false
        contentDescription = description
        addView(View(this@MainActivity).apply {
            background = roundedDrawable(Color.rgb(255, 215, 0), dp(3))
        }, FrameLayout.LayoutParams(dp(31), dp(21), Gravity.CENTER))
        addView(text("Аа", 13f, Color.rgb(48, 42, 18), true).apply {
            gravity = Gravity.CENTER
            includeFontPadding = false
        }, FrameLayout.LayoutParams(dp(31), dp(22), Gravity.CENTER))
        setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) onDown()
            false
        }
        setOnClickListener { onClick() }
    }

    private fun startReorderDrag(handle: View, token: DragToken, fullCard: View): Boolean {
        val clip = ClipData.newPlainText(token.kind, token.itemId)
        reorderSourceView = fullCard
        val shadow = object : View.DragShadowBuilder(fullCard) {
            override fun onProvideShadowMetrics(outShadowSize: Point, outShadowTouchPoint: Point) {
                outShadowSize.set(fullCard.width.coerceAtLeast(1), fullCard.height.coerceAtLeast(1))
                val handleLocation = IntArray(2)
                val cardLocation = IntArray(2)
                handle.getLocationOnScreen(handleLocation)
                fullCard.getLocationOnScreen(cardLocation)
                outShadowTouchPoint.set(
                    (handleLocation[0] - cardLocation[0] + handle.width / 2).coerceIn(0, fullCard.width),
                    (handleLocation[1] - cardLocation[1] + handle.height / 2).coerceIn(0, fullCard.height)
                )
            }

            override fun onDrawShadow(canvas: Canvas) {
                fullCard.draw(canvas)
            }
        }
        val started = handle.startDragAndDrop(clip, shadow, token, 0)
        if (!started) reorderSourceView = null
        return started
    }

    private fun updateReorderIndicator(container: LinearLayout, kind: String, insertAt: Int) {
        val indicator = reorderIndicator ?: View(this).apply {
            setBackgroundColor(colors.accent)
            isClickable = false
            isFocusable = false
        }.also { reorderIndicator = it }
        val previousParent = indicator.parent as? ViewGroup
        var destination = insertAt.coerceIn(0, container.childCount)
        if (previousParent === container) {
            val previousIndex = container.indexOfChild(indicator)
            container.removeView(indicator)
            if (previousIndex in 0 until destination) destination--
        } else {
            previousParent?.removeView(indicator)
        }
        container.addView(indicator, destination, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(3)
        ).apply {
            setMargins(dp(12), dp(3), dp(12), dp(3))
        })
        reorderContainer = container
        reorderDropIndex = (0 until container.indexOfChild(indicator)).count { index ->
            val child = container.getChildAt(index)
            val token = child.tag as? DragToken
            token?.kind == kind && child.visibility == View.VISIBLE
        }
    }

    private fun clearReorderVisuals() {
        reorderIndicator?.let { indicator -> (indicator.parent as? ViewGroup)?.removeView(indicator) }
        reorderIndicator = null
        reorderContainer = null
        reorderDropIndex = null
        reorderSourceView?.visibility = View.VISIBLE
        reorderSourceView = null
    }

    private fun applyReorder(kind: String, itemId: String, index: Int) {
        val items: MutableList<*> = if (kind == "folder") library.folders else currentFolder()?.notes ?: return
        @Suppress("UNCHECKED_CAST")
        val mutable = items as MutableList<Any>
        val from = mutable.indexOfFirst { item -> when (item) {
            is Folder -> item.id == itemId
            is Note -> item.id == itemId
            else -> false
        } }
        if (from < 0) return
        val item = mutable.removeAt(from)
        val destination = index.coerceIn(0, mutable.size)
        mutable.add(destination, item)
        saveLibrary()
        if (kind == "folder") renderHome() else renderFolder()
    }

    private fun autoScrollReorderList(reference: View, localY: Float) {
        val referenceLocation = IntArray(2)
        reference.getLocationOnScreen(referenceLocation)
        val screenY = referenceLocation[1] + localY
        var node: View? = reference
        while (node != null && node !is ScrollView) node = node.parent as? View
        val scroll = node as? ScrollView ?: return
        val scrollLocation = IntArray(2)
        scroll.getLocationOnScreen(scrollLocation)
        val yInViewport = screenY - scrollLocation[1]
        val edge = dp(58)
        when {
            yInViewport < edge -> scroll.scrollBy(0, -dp(16))
            yInViewport > scroll.height - edge -> scroll.scrollBy(0, dp(16))
        }
    }

    private fun attachReorderDropTarget(target: View, kind: String, targetId: String, container: LinearLayout) {
        target.tag = DragToken(kind, targetId)
        target.setOnDragListener { view, event ->
            val token = event.localState as? DragToken
            if (token == null || token.kind != kind) return@setOnDragListener false
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> {
                    if (token.itemId == targetId) target.visibility = View.GONE
                    true
                }
                DragEvent.ACTION_DRAG_ENTERED, DragEvent.ACTION_DRAG_LOCATION -> {
                    // Scroll the list automatically when the pointer approaches an edge,
                    // so a card can be dragged from the top to the very last item.
                    autoScrollReorderList(view, event.y)
                    // The orange insertion line is the authoritative destination.
                    // The source card is already GONE, so the line can move across
                    // the entire list without depending on the original card position.
                    val before = event.y < view.height / 2f
                    val index = container.indexOfChild(view) + if (before) 0 else 1
                    updateReorderIndicator(container, kind, index)
                    true
                }
                DragEvent.ACTION_DRAG_EXITED -> true
                DragEvent.ACTION_DROP -> {
                    val destination = reorderDropIndex ?: 0
                    clearReorderVisuals()
                    applyReorder(kind, token.itemId, destination)
                    true
                }
                DragEvent.ACTION_DRAG_ENDED -> {
                    clearReorderVisuals()
                    true
                }
                else -> true
            }
        }
    }

    /**
     * Fallback drop target for the whole list. Android otherwise accepts a drop only
     * on individual cards / boundary strips; a visible insertion line in the gap
     * could therefore still result in the dragged card snapping back.
     */
    private fun attachReorderContainerFallback(container: LinearLayout, kind: String) {
        if (container.tag == "reorder-container-$kind") return
        container.tag = "reorder-container-$kind"
        container.setOnDragListener { view, event ->
            val token = event.localState as? DragToken
            if (token == null || token.kind != kind) return@setOnDragListener false
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> true
                DragEvent.ACTION_DRAG_ENTERED, DragEvent.ACTION_DRAG_LOCATION -> {
                    autoScrollReorderList(container, event.y)
                    val visibleItems = (0 until container.childCount).map { container.getChildAt(it) }
                        .filter { child ->
                            val item = child.tag as? DragToken
                            item?.kind == kind && child.visibility == View.VISIBLE && child.height > 0
                        }
                    val nextItem = visibleItems.firstOrNull { child ->
                        event.y < child.top + child.height / 2f
                    }
                    val insertionChildIndex = if (nextItem != null) {
                        container.indexOfChild(nextItem)
                    } else {
                        // Prefer the trailing boundary zone so dropping below the last
                        // card has a generous target and the same visible orange line.
                        (0 until container.childCount)
                            .firstOrNull { container.getChildAt(it).tag == "reorder-end-$kind" }
                            ?: container.childCount
                    }
                    updateReorderIndicator(container, kind, insertionChildIndex)
                    true
                }
                DragEvent.ACTION_DRAG_EXITED -> true
                DragEvent.ACTION_DROP -> {
                    val destination = reorderDropIndex ?: run {
                        val count = (0 until container.childCount).count {
                            val item = container.getChildAt(it).tag as? DragToken
                            item?.kind == kind && container.getChildAt(it).visibility == View.VISIBLE
                        }
                        count
                    }
                    clearReorderVisuals()
                    applyReorder(kind, token.itemId, destination)
                    true
                }
                DragEvent.ACTION_DRAG_ENDED -> {
                    clearReorderVisuals()
                    true
                }
                else -> true
            }
        }
    }

    private fun attachReorderBoundaryZone(
        zone: View,
        kind: String,
        container: LinearLayout,
        atEnd: Boolean,
        itemCount: () -> Int
    ) {
        zone.setOnDragListener { _, event ->
            val token = event.localState as? DragToken
            if (token == null || token.kind != kind) return@setOnDragListener false
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> {
                    zone.visibility = View.VISIBLE
                    zone.layoutParams = zone.layoutParams.apply { height = dp(28) }
                    true
                }
                DragEvent.ACTION_DRAG_ENTERED, DragEvent.ACTION_DRAG_LOCATION -> {
                    val insertionIndex = if (atEnd) container.childCount else container.indexOfChild(zone)
                    updateReorderIndicator(container, kind, insertionIndex)
                    true
                }
                DragEvent.ACTION_DRAG_EXITED -> true
                DragEvent.ACTION_DROP -> {
                    val destination = reorderDropIndex ?: if (atEnd) itemCount() - 1 else 0
                    clearReorderVisuals()
                    applyReorder(kind, token.itemId, destination.coerceAtLeast(0))
                    true
                }
                DragEvent.ACTION_DRAG_ENDED -> {
                    zone.visibility = View.VISIBLE
                    zone.layoutParams = zone.layoutParams.apply { height = dp(28) }
                    zone.setBackgroundColor(Color.TRANSPARENT)
                    clearReorderVisuals()
                    true
                }
                else -> true
            }
        }
    }

    private fun createReorderBoundaryZone(container: LinearLayout, kind: String, atEnd: Boolean, itemCount: () -> Int): View {
        val zone = View(this).apply {
            visibility = View.VISIBLE
            setBackgroundColor(Color.TRANSPARENT)
            tag = if (atEnd) "reorder-end-$kind" else "reorder-start-$kind"
        }
        // Keep generous, finger-sized drop zones at both ends of the list.
        // The visible orange insertion line is rendered separately at 3dp.
        if (atEnd) container.addView(zone, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(28)))
        else container.addView(zone, 1.coerceAtMost(container.childCount), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(28)))
        attachReorderDropTargetToBoundary(container, kind)
        attachReorderContainerFallback(container, kind)
        attachReorderBoundaryZone(zone, kind, container, atEnd, itemCount)
        return zone
    }

    private fun attachReorderDropTargetToBoundary(container: LinearLayout, kind: String) {
        // A no-op marker used only to make the container a valid drop target through
        // the fallback listener; actual insertion position is calculated from the line.
        if (container.tag != "reorder-container-$kind") attachReorderContainerFallback(container, kind)
    }

    private fun <T> moveItem(items: MutableList<T>, draggedId: String, targetId: String, idOf: (T) -> String) {
        val from = items.indexOfFirst { idOf(it) == draggedId }
        val to = items.indexOfFirst { idOf(it) == targetId }
        if (from < 0 || to < 0 || from == to) return
        val item = items.removeAt(from)
        val targetAfterRemoval = items.indexOfFirst { idOf(it) == targetId }
        if (targetAfterRemoval >= 0) items.add(targetAfterRemoval, item)
    }

    private fun copyVersion(version: NoteVersion): NoteVersion = version.copy()

    private fun copyNote(note: Note): Note = Note(
        id = note.id,
        title = note.title,
        html = note.html,
        justified = note.justified,
        lastEditedAt = note.lastEditedAt,
        history = note.history.map { copyVersion(it) }.toMutableList()
    )

    private fun copyFolder(folder: Folder): Folder = Folder(
        id = folder.id,
        name = folder.name,
        notes = folder.notes.map { copyNote(it) }.toMutableList()
    )

    private fun addToTrash(entry: TrashEntry) {
        library.trash.removeAll { it.deletedAt < System.currentTimeMillis() - TRASH_RETENTION_MS }
        library.trash.add(0, entry)
        saveLibrary()
    }

    private fun mergeRestoredNote(target: Note, restored: Note) {
        target.title = restored.title
        target.html = restored.html
        target.justified = restored.justified
        target.lastEditedAt = maxOf(target.lastEditedAt, restored.lastEditedAt)
        restored.history.forEach { version ->
            if (target.history.none { it.id == version.id }) target.history.add(copyVersion(version))
        }
        target.history.sortBy { it.createdAt }
    }

    private fun findOrCreateTrashFolder(entry: TrashEntry): Folder {
        val existing = library.folders.firstOrNull { it.id == entry.folderId }
        if (existing != null) return existing
        val created = Folder(
            id = entry.folderId.ifBlank { java.util.UUID.randomUUID().toString() },
            name = entry.folderName.ifBlank { "Восстановленные заметки" }
        )
        library.folders.add(created)
        return created
    }

    private fun restoreTrashEntry(entry: TrashEntry) {
        when (entry.kind) {
            "folder" -> {
                val restored = entry.folder?.let { copyFolder(it) }
                if (restored != null) {
                    val existing = library.folders.firstOrNull { it.id == restored.id }
                    if (existing == null) {
                        library.folders.add(restored)
                    } else {
                        if (existing.name.isBlank()) existing.name = restored.name
                        restored.notes.forEach { restoredNote ->
                            val existingNote = existing.notes.firstOrNull { it.id == restoredNote.id }
                            if (existingNote == null) existing.notes.add(restoredNote)
                            else mergeRestoredNote(existingNote, restoredNote)
                        }
                    }
                }
            }
            "note" -> {
                val restoredNote = entry.note?.let { copyNote(it) }
                if (restoredNote != null) {
                    val folder = findOrCreateTrashFolder(entry)
                    val existingNote = folder.notes.firstOrNull { it.id == restoredNote.id }
                    if (existingNote == null) folder.notes.add(restoredNote)
                    else mergeRestoredNote(existingNote, restoredNote)
                }
            }
            "version" -> {
                val version = entry.version?.let { copyVersion(it) }
                if (version != null) {
                    val folder = findOrCreateTrashFolder(entry)
                    val snapshot = entry.note
                    val targetNote = snapshot?.let { original ->
                        folder.notes.firstOrNull { it.id == original.id }
                    } ?: run {
                        val recreated = snapshot?.let { copyNote(it) } ?: Note(
                            title = version.noteTitle.ifBlank { "Восстановленная глава" },
                            html = version.html,
                            justified = version.justified
                        )
                        folder.notes.add(recreated)
                        recreated
                    }
                    if (targetNote.history.none { it.id == version.id }) {
                        targetNote.history.add(version)
                        targetNote.history.sortBy { it.createdAt }
                    }
                }
            }
        }
        library.trash.removeAll { it.id == entry.id }
        currentTrashEntryId = null
        saveLibrary()
        Toast.makeText(this, "Элемент восстановлен", Toast.LENGTH_SHORT).show()
        renderTrash()
    }

    private fun permanentlyDeleteTrashEntry(entry: TrashEntry) {
        dialogBuilder().setTitle("Удалить окончательно?")
            .setMessage("Этот элемент нельзя будет восстановить.")
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Удалить") { _, _ ->
                library.trash.removeAll { it.id == entry.id }
                currentTrashEntryId = null
                saveLibrary()
                renderTrash()
                Toast.makeText(this, "Удалено окончательно", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun trashEntryTitle(entry: TrashEntry): String = when (entry.kind) {
        "folder" -> entry.folder?.name ?: entry.folderName.ifBlank { "Папка" }
        "note" -> entry.note?.title ?: "Заметка"
        "version" -> entry.version?.title ?: "Версия"
        else -> "Элемент"
    }

    private fun trashEntryDescription(entry: TrashEntry): String = when (entry.kind) {
        "folder" -> "Папка · ${entry.folder?.notes?.size ?: 0} заметок · удалена ${formatTimestamp(entry.deletedAt)}"
        "note" -> "Заметка из «${entry.folderName}» · удалена ${formatTimestamp(entry.deletedAt)}"
        "version" -> "Версия главы «${entry.note?.title ?: entry.version?.noteTitle.orEmpty()}» · удалена ${formatTimestamp(entry.deletedAt)}"
        else -> "Удалено ${formatTimestamp(entry.deletedAt)}"
    }

    private fun renderTrash() {
        screen = Screen.TRASH
        currentTrashEntryId = null
        val cutoff = System.currentTimeMillis() - TRASH_RETENTION_MS
        library.trash.removeAll { it.deletedAt < cutoff }
        saveLibrary()
        val root = newRoot()
        root.addView(buildTopBar("Корзина", back = true))
        val content = makeScrollContent()
        addSectionLabel(content, "УДАЛЁННОЕ · ${library.trash.size} · ХРАНИТСЯ 30 ДНЕЙ")
        if (library.trash.isEmpty()) {
            content.addView(text("Корзина пуста", 17f, colors.secondary).apply {
                gravity = Gravity.CENTER
                setPadding(dp(20), dp(50), dp(20), dp(50))
            })
        } else {
            library.trash.sortedByDescending { it.deletedAt }.forEach { entry ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(10), dp(8), dp(8), dp(8))
                    background = roundedDrawable(colors.surface, dp(13), colors.outline, dp(1))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        currentTrashEntryId = entry.id
                        renderTrashPreview()
                    }
                }
                val info = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(4), dp(3), dp(5), dp(3))
                }
                info.addView(text(trashEntryTitle(entry), 15f, colors.text, true))
                info.addView(text(trashEntryDescription(entry), 11f, colors.secondary))
                row.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(rowIconButton(HeaderActionIcon.RESTORE, "Восстановить") {
                    restoreTrashEntry(entry)
                }, LinearLayout.LayoutParams(dp(36), dp(38)).apply { marginStart = dp(3) })
                row.addView(rowIconButton(HeaderActionIcon.TRASH, "Удалить окончательно") {
                    permanentlyDeleteTrashEntry(entry)
                }, LinearLayout.LayoutParams(dp(36), dp(38)).apply { marginStart = dp(3) })
                content.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8)
                })
            }
        }
    }

    private fun renderTrashPreview() {
        val entry = library.trash.firstOrNull { it.id == currentTrashEntryId } ?: run { renderTrash(); return }
        screen = Screen.TRASH_PREVIEW
        val root = newRoot()
        root.addView(buildTopBar(
            "Просмотр удалённого",
            back = true,
            actions = listOf(
                "Восстановить" to { restoreTrashEntry(entry) },
                "Удалить" to { permanentlyDeleteTrashEntry(entry) }
            )
        ))
        val content = makeScrollContent()
        content.addView(text(trashEntryTitle(entry), 20f, colors.text, true).apply {
            setPadding(0, dp(4), 0, dp(5))
        })
        content.addView(text(trashEntryDescription(entry), 12f, colors.secondary).apply {
            setPadding(0, 0, 0, dp(14))
        })

        fun addNotePreview(note: Note, heading: String = note.title) {
            content.addView(text(heading, 16f, colors.text, true).apply {
                setPadding(0, dp(12), 0, dp(5))
            })
            val formatted = RichText.fromHtml(note.html)
            RichText.applyChecklistVisuals(formatted, colors.secondary)
            val body = TextView(this).apply {
                setText(formatted, TextView.BufferType.SPANNABLE)
                textSize = 16f
                setTextColor(colors.text)
                setTextIsSelectable(true)
                setPadding(dp(12), dp(10), dp(12), dp(14))
                background = roundedDrawable(colors.editor, dp(10), colors.outline, dp(1))
                gravity = Gravity.TOP or Gravity.START
                justificationMode = if (note.justified) Layout.JUSTIFICATION_MODE_INTER_WORD else Layout.JUSTIFICATION_MODE_NONE
            }
            content.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        when (entry.kind) {
            "folder" -> {
                val folder = entry.folder
                if (folder == null || folder.notes.isEmpty()) {
                    content.addView(text("В папке нет заметок.", 14f, colors.secondary))
                } else {
                    folder.notes.forEach { addNotePreview(it) }
                }
            }
            "note" -> entry.note?.let { addNotePreview(it) }
            "version" -> {
                val version = entry.version
                if (version != null) {
                    content.addView(text("Глава: ${entry.note?.title ?: version.noteTitle}", 12f, colors.secondary))
                    val formatted = RichText.fromHtml(version.html)
                    RichText.applyChecklistVisuals(formatted, colors.secondary)
                    val body = TextView(this).apply {
                        setText(formatted, TextView.BufferType.SPANNABLE)
                        textSize = 16f
                        setTextColor(colors.text)
                        setTextIsSelectable(true)
                        setPadding(dp(12), dp(10), dp(12), dp(14))
                        background = roundedDrawable(colors.editor, dp(10), colors.outline, dp(1))
                        gravity = Gravity.TOP or Gravity.START
                        justificationMode = if (version.justified) Layout.JUSTIFICATION_MODE_INTER_WORD else Layout.JUSTIFICATION_MODE_NONE
                    }
                    content.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                }
            }
        }
    }

    private fun confirmDeleteFolder(folder: Folder) {
        dialogBuilder().setTitle("Удалить папку?")
            .setMessage("Папка и все заметки внутри неё будут удалены.")
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Удалить") { _, _ ->
                library.folders.removeAll { it.id == folder.id }
                addToTrash(TrashEntry(kind = "folder", folderId = folder.id, folderName = folder.name, folder = copyFolder(folder)))
                renderHome()
            }.show()
    }

    private fun confirmDeleteNote(folder: Folder, note: Note) {
        dialogBuilder().setTitle("Удалить заметку?")
            .setMessage("Текст заметки и её история будут удалены.")
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Удалить") { _, _ ->
                folder.notes.removeAll { it.id == note.id }
                addToTrash(TrashEntry(kind = "note", folderId = folder.id, folderName = folder.name, note = copyNote(note)))
                renderFolder()
            }.show()
    }

    /** Small outlined document icons for editor-wide actions. */
    private fun editorActionIconButton(
        kind: String,
        description: String,
        action: () -> Unit
    ): View = object : View(this) {
        private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colors.text
            style = Paint.Style.STROKE
            strokeWidth = 1.15f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val save = canvas.save()
            val scale = dp(24).toFloat() / 24f
            canvas.translate((width - dp(24)) / 2f, (height - dp(24)) / 2f)
            canvas.scale(scale, scale)
            when (kind) {
                "select_all" -> {
                    canvas.drawRoundRect(RectF(5f, 2.5f, 19f, 21.5f), 1.5f, 1.5f, iconPaint)
                    canvas.drawLine(12f, 8f, 12f, 16f, iconPaint)
                    canvas.drawLine(8f, 12f, 16f, 12f, iconPaint)
                }
                "copy_all" -> {
                    canvas.drawRoundRect(RectF(8f, 2.5f, 20f, 17.5f), 1.5f, 1.5f, iconPaint)
                    canvas.drawRoundRect(RectF(4f, 6.5f, 16f, 21.5f), 1.5f, 1.5f, iconPaint)
                }
            }
            canvas.restoreToCount(save)
        }
    }.apply {
        contentDescription = description
        isClickable = true
        isFocusable = false
        background = roundedDrawable(colors.surface, dp(9), colors.outline, dp(1))
        setOnClickListener { action() }
    }

    private fun makeScrollContent(): LinearLayout {
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(24))
        }
        scroll.addView(content)
        rootLayout?.addView(scroll)
        return content
    }

    /** A thin, non-interactive scroll thumb that fades after 1.5 seconds of inactivity. */
    private fun installFadingScrollIndicator(scroll: ScrollView, frame: FrameLayout) {
        val thumb = View(this).apply {
            setBackgroundColor(colors.accent)
            alpha = 0f
            visibility = View.GONE
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val thumbParams = FrameLayout.LayoutParams(dp(3).coerceAtLeast(1), dp(28), Gravity.END or Gravity.TOP).apply {
            rightMargin = dp(3)
        }
        frame.addView(thumb, thumbParams)
        val fade = Runnable {
            thumb.animate().cancel()
            thumb.animate().alpha(0f).setDuration(280).withEndAction {
                thumb.visibility = View.GONE
            }.start()
        }

        fun updateThumb(show: Boolean) {
            val viewport = scroll.height
            val childHeight = if (scroll.childCount > 0) scroll.getChildAt(0).height else viewport
            val range = maxOf(viewport, childHeight)
            if (viewport <= 0 || range <= viewport + dp(2)) {
                scroll.removeCallbacks(fade)
                thumb.visibility = View.GONE
                return
            }
            val thumbHeight = (viewport.toFloat() * viewport / range).toInt()
                .coerceAtLeast(dp(24)).coerceAtMost(viewport)
            thumbParams.height = thumbHeight
            thumb.layoutParams = thumbParams
            val maxScroll = (range - viewport).coerceAtLeast(1)
            val maxThumbTop = (viewport - thumbHeight).coerceAtLeast(0)
            thumb.translationY = (scroll.scrollY.toFloat() / maxScroll * maxThumbTop).coerceIn(0f, maxThumbTop.toFloat())
            if (show) {
                scroll.removeCallbacks(fade)
                thumb.animate().cancel()
                thumb.visibility = View.VISIBLE
                thumb.alpha = 1f
                scroll.postDelayed(fade, 1500)
            }
        }

        scroll.setOnScrollChangeListener { _, _, _, _, _ -> updateThumb(true) }
        scroll.viewTreeObserver.addOnGlobalLayoutListener { updateThumb(false) }
        scroll.post { updateThumb(false) }
    }

    private fun addSectionLabel(parent: LinearLayout, value: String) {
        parent.addView(text(value, 13f, colors.secondary, true),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(34)))
    }


    private fun addNameSearchBar(
        root: LinearLayout,
        initial: String,
        hintText: String,
        onSearch: (String) -> Unit,
        onClear: () -> Unit
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(3), dp(12), dp(5))
        }
        val clear = clickableText("×", onClear, 22f, colors.secondary, true).apply {
            background = roundedDrawable(colors.surface, dp(9), colors.outline, dp(1))
            setPadding(0, 0, 0, 0)
        }
        row.addView(clear, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(6) })
        val field = EditText(this).apply {
            setSingleLine(true)
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            inputType = InputType.TYPE_CLASS_TEXT
            setText(initial)
            hint = hintText
            textSize = 14f
            setTextColor(colors.text)
            setHintTextColor(colors.secondary)
            setPadding(dp(12), 0, dp(12), 0)
            background = roundedDrawable(colors.surface, dp(9), colors.outline, dp(1))
            setOnEditorActionListener { _, actionId, event ->
                val enter = event?.keyCode == android.view.KeyEvent.KEYCODE_ENTER && event.action == android.view.KeyEvent.ACTION_UP
                if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH || enter) {
                    onSearch(text.toString().trim())
                    true
                } else false
            }
        }
        row.addView(field, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(6) })
        row.addView(headerIconButton(HeaderActionIcon.SEARCH, "Искать") {
            onSearch(field.text.toString().trim())
        }, LinearLayout.LayoutParams(dp(40), dp(40)))
        root.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))
    }

    private fun countMeaningfulWords(value: String): Int {
        var count = 0
        value.split('\n').forEach { rawLine ->
            var line = rawLine.trim()
            if (line.isBlank() || line == "***") return@forEach
            when {
                line.startsWith(CHECKED_CHECKBOX_PREFIX) -> line = line.removePrefix(CHECKED_CHECKBOX_PREFIX).trimStart()
                line.startsWith(CHECKBOX_PREFIX) -> line = line.removePrefix(CHECKBOX_PREFIX).trimStart()
                line.startsWith(BULLET_PREFIX) -> line = line.removePrefix(BULLET_PREFIX).trimStart()
            }
            count += Regex("\\S+").findAll(line).count()
        }
        return count
    }

    /** Temporarily remove neon search overlays before applying document formatting.
     * BackgroundColorSpan is also the real marker type, so without this guard a
     * formatting command could accidentally turn temporary search hits into saved highlights.
     */
    private inline fun <T> withoutSearchOverlay(editable: Editable, action: () -> T): T {
        val attached = activeSearchSpans.mapNotNull { span ->
            val start = editable.getSpanStart(span)
            val end = editable.getSpanEnd(span)
            if (start >= 0 && end > start) Triple(span, start to end, editable.getSpanFlags(span)) else null
        }
        attached.forEach { editable.removeSpan(it.first) }
        return try {
            action()
        } finally {
            attached.forEach { (span, range, flags) ->
                val start = range.first.coerceIn(0, editable.length)
                val end = range.second.coerceIn(start, editable.length)
                if (end > start) editable.setSpan(span, start, end, flags)
            }
        }
    }

    private fun htmlWithoutSearchMarks(source: CharSequence): String {
        val clean = SpannableStringBuilder(source)
        activeSearchSpans.forEach { clean.removeSpan(it) }
        return RichText.toHtml(clean)
    }

    private fun clearTextSearch() {
        val target = activeTextSearchTarget
        val spannable = target?.text as? Spannable
        if (spannable != null) activeSearchSpans.forEach { spannable.removeSpan(it) }
        activeSearchSpans.clear()
        activeTextSearchTarget = null
        activeTextSearchQuery = ""
        activeTextSearchMatches = emptyList()
        activeTextSearchIndex = 0
    }

    private fun findTextMatches(source: String, query: String): List<IntRange> {
        if (query.isBlank()) return emptyList()
        val result = mutableListOf<IntRange>()
        var from = 0
        while (from <= source.length - query.length) {
            val found = source.indexOf(query, from, ignoreCase = true)
            if (found < 0) break
            result.add(found until (found + query.length))
            from = found + query.length.coerceAtLeast(1)
        }
        return result
    }

    private fun scrollTextToMatch(target: TextView, range: IntRange) {
        target.post {
            val layout = target.layout ?: return@post
            if (range.first !in 0..target.text.length) return@post

            // The scroll target must be calculated in ScrollView-content coordinates.
            // Adding the screen positions of root siblings (toolbar/title/search rows)
            // moves the match too far down and makes it appear behind the toolbar.
            var ancestor: View? = target
            while (ancestor != null && ancestor !is ScrollView) {
                ancestor = ancestor.parent as? View
            }
            val scroll = ancestor as? ScrollView ?: return@post

            var contentTop = 0
            var node: View = target
            while (node.parent is View && node.parent !== scroll) {
                contentTop += node.top
                node = node.parent as View
            }
            // Include the direct child's top relative to the ScrollView content.
            contentTop += node.top

            val line = layout.getLineForOffset(range.first.coerceAtMost(target.text.length))
            val lineTopInContent = contentTop + target.compoundPaddingTop + layout.getLineTop(line)
            // Keep the active match comfortably inside the visible text viewport.
            val safeTop = dp(14)
            val desiredScrollY = (lineTopInContent - safeTop).coerceAtLeast(0)
            scroll.smoothScrollTo(scroll.scrollX, desiredScrollY)
        }
    }

    private fun performTextSearch(
        target: TextView?,
        query: String,
        resultLabel: TextView
    ) {
        clearTextSearch()
        if (target == null || query.isBlank()) {
            resultLabel.text = "Найдено результатов: 0/0"
            return
        }
        val spannable = target.text as? Spannable
        if (spannable == null) {
            resultLabel.text = "Найдено результатов: 0/0"
            return
        }
        activeTextSearchTarget = target
        activeTextSearchQuery = query
        activeTextSearchMatches = findTextMatches(target.text.toString(), query)
        activeTextSearchIndex = 0
        activeTextSearchMatches.forEach { range ->
            val span = BackgroundColorSpan(Color.rgb(110, 255, 0))
            spannable.setSpan(span, range.first, range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            activeSearchSpans.add(span)
        }
        updateTextSearchResultLabel(resultLabel)
        if (activeTextSearchMatches.isNotEmpty()) {
            scrollTextToMatch(target, activeTextSearchMatches[0])
        }
    }

    private fun updateTextSearchResultLabel(label: TextView) {
        val total = activeTextSearchMatches.size
        val current = if (total == 0) 0 else activeTextSearchIndex + 1
        label.text = "Найдено результатов: $current/$total"
    }

    private fun moveTextSearch(target: TextView?, delta: Int, resultLabel: TextView) {
        if (activeTextSearchMatches.isEmpty() || target == null || target !== activeTextSearchTarget) {
            resultLabel.text = "Найдено результатов: 0/0"
            return
        }
        activeTextSearchIndex = (activeTextSearchIndex + delta + activeTextSearchMatches.size) % activeTextSearchMatches.size
        updateTextSearchResultLabel(resultLabel)
        scrollTextToMatch(target, activeTextSearchMatches[activeTextSearchIndex])
    }

    private fun buildTextSearchPanel(targetProvider: () -> TextView?): LinearLayout {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(3), dp(12), dp(5))
            visibility = View.GONE
        }

        val fieldRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val resultRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // Symmetric gutters align the navigation row beneath the search field,
            // rather than pushing both arrows toward the lower-left corner.
            setPadding(dp(43), dp(3), dp(43), 0)
        }

        val resultLabel = text("Найдено результатов: 0/0", 12f, colors.text, true).apply {
            tag = "search-result-label"
            gravity = Gravity.CENTER
            includeFontPadding = false
            maxLines = 1
        }

        val field = EditText(this).apply {
            tag = "search-field"
            setSingleLine(true)
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            inputType = InputType.TYPE_CLASS_TEXT
            hint = "Найти в тексте"
            textSize = 14f
            setTextColor(colors.text)
            setHintTextColor(colors.secondary)
            setPadding(dp(10), 0, dp(10), 0)
            includeFontPadding = false
            background = roundedDrawable(colors.surface, dp(8), colors.outline, dp(1))
        }

        fun closeSearchPanel() {
            clearTextSearch()
            field.setText("")
            resultLabel.text = "Найдено результатов: 0/0"
            panel.visibility = View.GONE
        }

        val clear = clickableText("×", {
            // Cross closes the complete search UI and removes all temporary green spans.
            closeSearchPanel()
        }, 23f, colors.secondary, true).apply {
            includeFontPadding = false
            background = roundedDrawable(colors.surface, dp(8), colors.outline, dp(1))
        }
        val submit = headerIconButton(HeaderActionIcon.SEARCH, "Найти") {
            performTextSearch(targetProvider(), field.text.toString().trim(), resultLabel)
        }
        fieldRow.addView(clear, LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(5) })
        fieldRow.addView(field, LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(5) })
        fieldRow.addView(submit, LinearLayout.LayoutParams(dp(38), dp(38)))

        fun navigationButton(label: String, description: String, delta: Int): FrameLayout = FrameLayout(this).apply {
            contentDescription = description
            isClickable = true
            isFocusable = true
            background = roundedDrawable(colors.surface, dp(8), colors.outline, dp(1))
            // Keep the current button dimensions and glyph size; only remove the
            // inherited clickableText padding that was pushing the arrows down.
            addView(text(label, 23f, colors.accent, true).apply {
                gravity = Gravity.CENTER
                includeFontPadding = false
                setPadding(0, 0, 0, 0)
            }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER))
            setOnClickListener { moveTextSearch(targetProvider(), delta, resultLabel) }
        }
        resultRow.addView(navigationButton("←", "Предыдущее совпадение", -1),
            LinearLayout.LayoutParams(dp(44), dp(36)).apply { marginEnd = dp(6) })
        resultRow.addView(resultLabel, LinearLayout.LayoutParams(0, dp(36), 1f))
        resultRow.addView(navigationButton("→", "Следующее совпадение", 1),
            LinearLayout.LayoutParams(dp(44), dp(36)).apply { marginStart = dp(6) })

        panel.addView(fieldRow)
        panel.addView(resultRow)
        field.setOnEditorActionListener { _, actionId, event ->
            val enter = event?.keyCode == android.view.KeyEvent.KEYCODE_ENTER && event.action == android.view.KeyEvent.ACTION_UP
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH || enter) {
                performTextSearch(targetProvider(), field.text.toString().trim(), resultLabel)
                true
            } else false
        }
        return panel
    }

    private fun toggleSearchPanel(panel: LinearLayout?) {
        panel ?: return
        if (panel.visibility == View.VISIBLE) {
            panel.findViewWithTag<View>("search-field")?.let { field ->
                // Cross is the explicit close control. The header toggle also closes
                // and clears rather than leaving temporary search highlights behind.
                clearTextSearch()
                (field as? EditText)?.setText("")
            }
            panel.findViewWithTag<TextView>("search-result-label")?.text = "Найдено результатов: 0/0"
            panel.visibility = View.GONE
        } else {
            clearTextSearch()
            panel.findViewWithTag<EditText>("search-field")?.setText("")
            panel.findViewWithTag<TextView>("search-result-label")?.text = "Найдено результатов: 0/0"
            panel.visibility = View.VISIBLE
            panel.findViewWithTag<EditText>("search-field")?.requestFocus()
        }
    }

    private fun renderSettings() {
        screen = Screen.SETTINGS
        val root = newRoot()
        root.addView(buildTopBar("Настройки", back = true))
        val content = makeScrollContent()

        val appearanceTitle = text("ВНЕШНИЙ ВИД", 13f, colors.secondary, true)
        content.addView(appearanceTitle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(36)))

        val themeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = roundedDrawable(colors.surface, dp(13), colors.outline, dp(1))
        }
        val themeInfo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        themeInfo.addView(text("Тёмная тема", 16f, colors.text, true))
        themeInfo.addView(text("Переключить оформление приложения", 12f, colors.secondary))
        themeRow.addView(themeInfo, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val themeSwitch = Switch(this).apply {
            isChecked = storage.isDarkTheme()
            buttonTintList = ColorStateList.valueOf(colors.accent)
            setOnCheckedChangeListener { _, checked ->
                storage.setDarkTheme(checked)
                renderSettings()
            }
        }
        themeRow.addView(themeSwitch)
        content.addView(themeRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        })

        val toolbarRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = roundedDrawable(colors.surface, dp(13), colors.outline, dp(1))
        }
        val toolbarInfo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        toolbarInfo.addView(text("Панель инструментов внизу", 16f, colors.text, true))
        toolbarInfo.addView(text("Показывать меню над счётчиком слов и символов", 12f, colors.secondary))
        toolbarRow.addView(toolbarInfo, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val toolbarSwitch = Switch(this).apply {
            isChecked = storage.isToolbarAtBottom()
            buttonTintList = ColorStateList.valueOf(colors.accent)
            setOnCheckedChangeListener { _, checked ->
                storage.setToolbarAtBottom(checked)
                Toast.makeText(this@MainActivity, "Расположение панели будет применено при следующем открытии экрана", Toast.LENGTH_SHORT).show()
            }
        }
        toolbarRow.addView(toolbarSwitch)
        content.addView(toolbarRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val importInfo = text(
            "Для переноса папок между устройствами используй экспорт в формате .falbum.json. Он сохраняет названия, порядок глав, оформление и историю версий. DOCX и TXT можно импортировать как отдельные заметки.",
            13f,
            colors.secondary
        ).apply { setPadding(dp(4), dp(14), dp(4), 0) }
        content.addView(importInfo)
    }

    private fun renderHome() {
        clearTextSearch()
        screen = Screen.HOME
        titleField = null
        bodyField = null
        readerTextView = null
        readerContent = null
        readerSelection = null
        versionTextView = null
        versionContent = null
        versionSelection = null
        val root = newRoot()
        root.addView(buildTopBar(
            "f-album",
            actions = listOf(
                "Корзина" to { renderTrash() },
                "Настройки" to { renderSettings() },
                "Импорт" to { launchImportDocument() }
            )
        ))
        addNameSearchBar(root, homeSearchApplied, "Поиск по папкам", { query ->
            homeSearchApplied = query
            renderHome()
        }, {
            homeSearchApplied = ""
            renderHome()
        })
        val content = makeScrollContent()
        val visibleFolders = library.folders.filter { homeSearchApplied.isBlank() || it.name.contains(homeSearchApplied, ignoreCase = true) }
        addSectionLabel(content, "ВАШИ ПАПКИ · ${visibleFolders.size}")
        createReorderBoundaryZone(content, "folder", false) { library.folders.size }

        if (visibleFolders.isEmpty()) {
            val empty = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(24), dp(54), dp(24), dp(54))
                background = roundedDrawable(colors.surface, dp(18), colors.outline, dp(1))
            }
            empty.addView(text(if (homeSearchApplied.isBlank()) "Пока здесь пусто" else "Ничего не найдено", 20f, colors.text, true).apply { gravity = Gravity.CENTER })
            empty.addView(text(if (homeSearchApplied.isBlank()) "Создай папку — например, для отдельной истории, проекта или дневника." else "Попробуй изменить поисковый запрос.", 14f, colors.secondary).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(10), 0, dp(4))
            })
            content.addView(empty, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        } else {
            visibleFolders.forEach { folder ->
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                    background = roundedDrawable(colors.surface, dp(14), colors.outline, dp(1))
                }
                card.addView(rowIconButton(HeaderActionIcon.TRASH, "Удалить папку") {
                    confirmDeleteFolder(folder)
                }, LinearLayout.LayoutParams(dp(34), dp(38)).apply { marginEnd = dp(8) })

                val info = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(4), dp(2), dp(4), dp(2))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        currentFolderId = folder.id
                        folderSearchOwnerId = folder.id
                        folderSearchApplied = ""
                        screen = Screen.FOLDER
                        renderFolder()
                    }
                }
                info.addView(text(folder.name, 17f, colors.text, true))
                val countLabel = when (folder.notes.size) {
                    1 -> "1 заметка"
                    2, 3, 4 -> "${folder.notes.size} заметки"
                    else -> "${folder.notes.size} заметок"
                }
                val lastEdited = folder.notes.maxOfOrNull { it.lastEditedAt }
                val dateLabel = if (lastEdited != null && lastEdited > 0L) formatTimestamp(lastEdited) else "пока без изменений"
                info.addView(text("$countLabel · $dateLabel", 12f, colors.secondary))
                card.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                card.addView(rowIconButton(HeaderActionIcon.PENCIL, "Переименовать папку") {
                    showNameDialog("Переименовать папку", "Название", folder.name) { name ->
                        if (name.isNotBlank()) {
                            folder.name = name.trim()
                            saveLibrary()
                            renderHome()
                        }
                    }
                }, LinearLayout.LayoutParams(dp(34), dp(38)).apply { marginStart = dp(4) })
                val grip = rowIconButton(HeaderActionIcon.GRIP, "Переместить папку удержанием") {}
                grip.isEnabled = homeSearchApplied.isBlank()
                grip.alpha = if (grip.isEnabled) 1f else 0.45f
                if (grip.isEnabled) grip.setOnLongClickListener { startReorderDrag(grip, DragToken("folder", folder.id), card) }
                card.addView(grip, LinearLayout.LayoutParams(dp(34), dp(38)).apply { marginStart = dp(4) })
                attachReorderDropTarget(card, "folder", folder.id, content)
                content.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(9)
                })
            }
        }

        createReorderBoundaryZone(content, "folder", true) { library.folders.size }
        val addButton = clickableText("＋  Новая папка", {
            showNameDialog("Новая папка", "Название папки") { name ->
                if (name.isNotBlank()) {
                    library.folders.add(Folder(name = name.trim()))
                    saveLibrary()
                    renderHome()
                }
            }
        }, 15f, Color.WHITE, true).apply { background = roundedDrawable(colors.accent, dp(13)) }
        root.addView(addButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50)).apply {
            setMargins(dp(16), dp(7), dp(16), dp(14))
        })
    }

    private fun showFolderOptions(folder: Folder) {
        dialogBuilder()
            .setTitle(folder.name)
            .setItems(arrayOf("Переименовать", "Удалить папку")) { _, which ->
                if (which == 0) {
                    showNameDialog("Переименовать папку", "Название", folder.name) { name ->
                        if (name.isNotBlank()) {
                            folder.name = name.trim()
                            saveLibrary()
                            renderHome()
                        }
                    }
                } else {
                    dialogBuilder()
                        .setTitle("Удалить папку?")
                        .setMessage("Папка и все заметки внутри неё будут удалены.")
                        .setNegativeButton("Отмена", null)
                        .setPositiveButton("Удалить") { _, _ ->
                            library.folders.removeAll { it.id == folder.id }
                            addToTrash(TrashEntry(kind = "folder", folderId = folder.id, folderName = folder.name, folder = copyFolder(folder)))
                            renderHome()
                        }
                        .show()
                }
            }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun renderFolder() {
        clearTextSearch()
        val folder = currentFolder() ?: run { renderHome(); return }
        screen = Screen.FOLDER
        titleField = null
        bodyField = null
        readerTextView = null
        readerContent = null
        readerSelection = null
        versionTextView = null
        versionContent = null
        versionSelection = null
        val root = newRoot()
        root.addView(buildTopBar(
            folder.name,
            back = true,
            actions = listOf(
                "Импорт" to { launchImportDocument() },
                "Экспорт" to {
                    showExportDialog(
                        folder.name,
                        folder.notes.map { DocumentExporter.noteChapter(it) },
                        PortableLibraryCodec.encodeFolder(folder)
                    )
                }
            )
        ))
        if (folderSearchOwnerId != folder.id) {
            folderSearchOwnerId = folder.id
            folderSearchApplied = ""
        }
        addNameSearchBar(root, folderSearchApplied, "Поиск по названиям заметок", { query ->
            folderSearchApplied = query
            renderFolder()
        }, {
            folderSearchApplied = ""
            renderFolder()
        })
        val content = makeScrollContent()
        val visibleNotes = folder.notes.filter { folderSearchApplied.isBlank() || it.title.contains(folderSearchApplied, ignoreCase = true) }
        addSectionLabel(content, "ЗАМЕТКИ · ${visibleNotes.size}")
        createReorderBoundaryZone(content, "note", false) { folder.notes.size }
        if (visibleNotes.isEmpty()) {
            content.addView(text(if (folderSearchApplied.isBlank()) "В этой папке пока нет заметок. Создай первую главу кнопкой ниже." else "Ничего не найдено. Измени поисковый запрос.", 15f, colors.secondary).apply {
                setPadding(dp(8), dp(22), dp(8), dp(22))
            })
        } else {
            visibleNotes.forEach { note ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(8), dp(7), dp(8), dp(7))
                    background = roundedDrawable(colors.surface, dp(14), colors.outline, dp(1))
                }
                row.addView(rowIconButton(HeaderActionIcon.TRASH, "Удалить заметку") {
                    confirmDeleteNote(folder, note)
                }, LinearLayout.LayoutParams(dp(34), dp(38)).apply { marginEnd = dp(8) })
                val noteInfo = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(4), dp(2), dp(4), dp(2))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        currentNoteId = note.id
                        previousScreen = Screen.FOLDER
                        screen = Screen.READER
                        renderReader()
                    }
                }
                noteInfo.addView(text(note.title.ifBlank { "Без названия" }, 16f, colors.text, true))
                noteInfo.addView(text("Изменено: ${formatTimestamp(note.lastEditedAt)}", 12f, colors.secondary))
                row.addView(noteInfo, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(rowIconButton(HeaderActionIcon.PENCIL, "Переименовать главу") {
                    showNameDialog("Переименовать заметку", "Название главы", note.title) { name ->
                        if (name.isNotBlank()) {
                            note.title = name.trim()
                            note.lastEditedAt = System.currentTimeMillis()
                            saveLibrary()
                            renderFolder()
                        }
                    }
                }, LinearLayout.LayoutParams(dp(34), dp(38)).apply { marginStart = dp(4) })
                val grip = rowIconButton(HeaderActionIcon.GRIP, "Переместить заметку удержанием") {}
                grip.isEnabled = folderSearchApplied.isBlank()
                grip.alpha = if (grip.isEnabled) 1f else 0.45f
                if (grip.isEnabled) grip.setOnLongClickListener { startReorderDrag(grip, DragToken("note", note.id), row) }
                row.addView(grip, LinearLayout.LayoutParams(dp(34), dp(38)).apply { marginStart = dp(4) })
                attachReorderDropTarget(row, "note", note.id, content)
                content.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8)
                })
            }
        }

        createReorderBoundaryZone(content, "note", true) { folder.notes.size }
        val addButton = clickableText("＋  Новая заметка", {
            showNameDialog("Новая заметка", "Название главы", "Глава ${folder.notes.size + 1}") { name ->
                val note = Note(title = name.trim().ifBlank { "Глава ${folder.notes.size + 1}" })
                folder.notes.add(note)
                currentNoteId = note.id
                folderSearchOwnerId = folder.id
                saveLibrary()
                previousScreen = Screen.FOLDER
                screen = Screen.READER
                renderReader()
            }
        }, 15f, Color.WHITE, true).apply {
            background = roundedDrawable(colors.accent, dp(13))
        }
        root.addView(addButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50)).apply {
            setMargins(dp(16), dp(7), dp(16), dp(14))
        })
    }

    private fun showNoteOptions(folder: Folder, note: Note) {
        dialogBuilder()
            .setTitle(note.title)
            .setItems(arrayOf("Переименовать", "Удалить заметку")) { _, which ->
                if (which == 0) {
                    showNameDialog("Переименовать заметку", "Название главы", note.title) { name ->
                        if (name.isNotBlank()) {
                            note.title = name.trim()
                            note.lastEditedAt = System.currentTimeMillis()
                            saveLibrary()
                            renderFolder()
                        }
                    }
                } else {
                    dialogBuilder()
                        .setTitle("Удалить заметку?")
                        .setMessage("Текст этой заметки будет удалён.")
                        .setNegativeButton("Отмена", null)
                        .setPositiveButton("Удалить") { _, _ ->
                            folder.notes.removeAll { it.id == note.id }
                            addToTrash(TrashEntry(kind = "note", folderId = folder.id, folderName = folder.name, note = copyNote(note)))
                            renderFolder()
                        }
                        .show()
                }
            }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun renderEditor() {
        clearTextSearch()
        val folder = currentFolder() ?: run { renderHome(); return }
        val note = currentNote() ?: run { renderFolder(); return }
        screen = Screen.EDITOR
        versionTitleField = null
        readerTextView = null
        readerContent = null
        readerSelection = null
        versionTextView = null
        versionContent = null
        versionSelection = null
        rememberedEditorSelection = null
        undoSnapshots.clear()
        redoSnapshots.clear()
        undoGroupDepth = 0
        lastUndoWasTyping = false
        lastTypingUndoAt = 0L
        pendingBold = false
        pendingItalic = false
        pendingUnderline = false
        pendingStrike = false
        pendingHighlight = null
        pendingForeground = null

        val root = newRoot()
        var editorSearchPanel: LinearLayout? = null
        root.addView(buildTopBar(
            "Редактор",
            back = true,
            actions = listOf(
                "Чтение" to { saveCurrentNote(); previousScreen = Screen.EDITOR; renderReader() },
                "История" to { saveCurrentNote(); showHistoryDialog(note) },
                "Экспорт" to { saveCurrentNote(); showExportDialog(note.title, listOf(DocumentExporter.noteChapter(note)), PortableLibraryCodec.encodeNote(note)) }
            )
        ))

        val title = EditText(this).apply {
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setText(note.title)
            textSize = 17f
            setTextColor(colors.text)
            hint = "Название заметки"
            setHintTextColor(colors.secondary)
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            includeFontPadding = false
            setPadding(dp(13), 0, dp(13), 0)
            background = roundedDrawable(colors.surface, dp(10), colors.outline, dp(1))
        }
        titleField = title
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(3), dp(12), dp(3))
        }
        titleRow.addView(title, LinearLayout.LayoutParams(0, dp(44), 1f).apply {
            marginEnd = dp(7)
        })
        val saveVersionButton = headerIconButton(HeaderActionIcon.CHECK, "Сохранить версию") {
            saveManualVersion(note)
        }
        titleRow.addView(saveVersionButton, LinearLayout.LayoutParams(dp(42), dp(42)))
        root.addView(titleRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50)))
        title.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = saveCurrentNote(debounce = true)
            override fun afterTextChanged(s: Editable?) = Unit
        })

        fun attachSelectionPreserver(view: View): View = view.apply {
            // Toolbar actions must not steal focus from EditText; otherwise Android
            // collapses selection handles and may scroll to the old cursor position.
            isFocusable = false
            isFocusableInTouchMode = false
            setOnTouchListener { _, event ->
                if (event.action == MotionEvent.ACTION_DOWN) {
                    bodyField?.let { rememberEditorSelection(it) }
                }
                false
            }
        }

        fun makeTool(
            label: String,
            action: () -> Unit,
            italic: Boolean = false,
            labelColor: Int = colors.text
        ): TextView = attachSelectionPreserver(
            clickableText(label, action, 14f, labelColor, true).apply {
                if (italic) setTypeface(typeface, Typeface.ITALIC)
                minWidth = dp(42)
                setPadding(dp(11), dp(7), dp(11), dp(7))
                background = roundedDrawable(colors.surface, dp(9), colors.outline, dp(1))
            }
        ) as TextView

        fun addTool(parent: LinearLayout, view: View) {
            parent.addView(view, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(38)
            ).apply { marginEnd = dp(6) })
        }

        fun markerTool(parent: LinearLayout) {
            val markerButton = markerButtonView("Маркер", {
                bodyField?.let { rememberEditorSelection(it) }
            }) { showColorPicker(true) }.apply { minimumWidth = dp(42) }
            attachSelectionPreserver(markerButton)
            addTool(parent, markerButton)
        }

        // The first row selects a tool group. Global actions stay after all groups.
        val groupRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val groupScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            setPadding(dp(10), dp(3), dp(10), dp(3))
            addView(groupRow)
        }
        val toolRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val toolScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            setPadding(dp(10), dp(3), dp(10), dp(3))
            addView(toolRow)
        }

        val groupNames = listOf("Стили", "Выравнивание", "Спец. символы", "Форматирование")
        var activeGroup = "Стили"
        val groupButtons = linkedMapOf<String, TextView>()

        fun updateGroupAppearance() {
            groupButtons.forEach { (name, button) ->
                val selected = name == activeGroup
                button.setTextColor(if (selected) colors.accent else colors.text)
                button.background = roundedDrawable(
                    if (selected) colors.editor else colors.surface,
                    dp(9),
                    if (selected) colors.accent else colors.outline,
                    dp(1)
                )
            }
        }

        fun showToolGroup(group: String) {
            activeGroup = group
            toolRow.removeAllViews()
            when (group) {
                "Стили" -> {
                    addTool(toolRow, makeTool("B", { toggleFormat(RichText.BOLD) }))
                    addTool(toolRow, makeTool("I", { toggleFormat(RichText.ITALIC) }, italic = true))
                    addTool(toolRow, makeTool("U̲", { toggleUnderline() }))
                    addTool(toolRow, makeTool("S̶", { toggleStrike() }))
                    markerTool(toolRow)
                    addTool(toolRow, makeTool("Аа", { showColorPicker(false) }, labelColor = Color.rgb(190, 35, 45)))
                }
                "Выравнивание" -> {
                    addTool(toolRow, makeTool("Слева", { applyAlignment(Layout.Alignment.ALIGN_NORMAL) }))
                    addTool(toolRow, makeTool("По центру", { applyAlignment(Layout.Alignment.ALIGN_CENTER) }))
                    addTool(toolRow, makeTool("Справа", { applyAlignment(Layout.Alignment.ALIGN_OPPOSITE) }))
                }
                "Спец. символы" -> {
                    addTool(toolRow, makeTool("***", { insertCenteredDivider() }))
                    addTool(toolRow, makeTool("• Список", { startList(checklist = false) }))
                    addTool(toolRow, makeTool("☑ Чек-лист", { startList(checklist = true) }))
                }
                "Форматирование" -> {
                    addTool(toolRow, makeTool("TAB абзацам", { applyTabToAllParagraphs() }))
                    addTool(toolRow, makeTool("Убрать таб", { removeTabFromSelectedParagraphs() }))
                    addTool(toolRow, makeTool("Добавить отступы", { addBlankLinesBetweenParagraphs() }))
                    addTool(toolRow, makeTool("Убрать отступы", { removeBlankLines() }))
                }
            }
            updateGroupAppearance()
            toolScroll.post { toolScroll.scrollTo(0, 0) }
        }

        groupNames.forEach { name ->
            val button = attachSelectionPreserver(
                clickableText(name, { showToolGroup(name) }, 12f, colors.text, true).apply {
                    setPadding(dp(10), dp(7), dp(10), dp(7))
                    minWidth = dp(42)
                }
            ) as TextView
            groupButtons[name] = button
            groupRow.addView(button, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(38)
            ).apply { marginEnd = dp(5) })
        }

        fun globalActionButton(label: String, description: String, action: () -> Unit): View {
            val button = clickableText(label, action, 19f, colors.text, true).apply {
                contentDescription = description
                setPadding(dp(4), dp(2), dp(4), dp(2))
                minWidth = dp(38)
                background = roundedDrawable(colors.surface, dp(9), colors.outline, dp(1))
            }
            return attachSelectionPreserver(button)
        }

        fun addDrawnAction(kind: String, description: String, action: () -> Unit) {
            val icon = editorActionIconButton(kind, description, action)
            attachSelectionPreserver(icon)
            groupRow.addView(icon, LinearLayout.LayoutParams(dp(38), dp(38)).apply {
                marginStart = dp(5)
            })
        }

        // Search is the last group-independent control before undo/redo/select/copy.
        val searchAction = attachSelectionPreserver(headerIconButton(HeaderActionIcon.SEARCH, "Поиск по тексту") {
            toggleSearchPanel(editorSearchPanel)
        })
        groupRow.addView(searchAction, LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginStart = dp(5) })

        // Group-independent actions are intentionally placed after all four groups.
        groupRow.addView(globalActionButton("↩︎", "Отменить действие (Ctrl+Z)") { undoLastAction() },
            LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginStart = dp(5) })
        groupRow.addView(globalActionButton("↪︎", "Повторить действие (Ctrl+Y)") { redoLastAction() },
            LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginStart = dp(5) })
        addDrawnAction("select_all", "Выбрать всё") {
            bodyField?.let { body ->
                preserveEditorViewport(body) {
                    body.selectAll()
                    rememberedEditorSelection = 0 to body.text.length
                }
            }
        }
        addDrawnAction("copy_all", "Копировать всё") { copyAllEditorText() }

        showToolGroup(activeGroup)

        val indentRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(2), dp(14), dp(2))
        }
        val autoIndent = android.widget.CheckBox(this).apply {
            text = "Автоотступ при переходе на новый абзац"
            textSize = 13f
            setTextColor(colors.secondary)
            buttonTintList = ColorStateList.valueOf(colors.accent)
            isChecked = storage.isAutoIndentEnabled()
            setOnCheckedChangeListener { _, checked -> storage.setAutoIndentEnabled(checked) }
        }
        indentRow.addView(autoIndent)
        editorSearchPanel = buildTextSearchPanel { bodyField }
        val editorToolbarPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colors.surface)
            clipChildren = true
            clipToPadding = true
            if (storage.isToolbarAtBottom()) {
                // A real 1dp boundary separates the toolbar from the editor viewport.
                addView(View(this@MainActivity).apply { setBackgroundColor(colors.outline) },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)))
            }
            addView(groupScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)))
            addView(editorSearchPanel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(toolScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)))
            addView(indentRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(38)))
            if (!storage.isToolbarAtBottom()) {
                addView(View(this@MainActivity).apply { setBackgroundColor(colors.outline) },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)))
            }
        }
        if (!storage.isToolbarAtBottom()) {
            root.addView(editorToolbarPanel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        val body = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            gravity = Gravity.TOP or Gravity.START
            textSize = 17f
            setTextColor(colors.text)
            setHintTextColor(colors.secondary)
            hint = "Начни писать…"
            setPadding(dp(16), dp(14), dp(16), dp(24))
            setBackgroundColor(colors.editor)
            setLineSpacing(dp(3).toFloat(), 1f)
            setHorizontallyScrolling(false)
            isVerticalScrollBarEnabled = false
        }
        val initialText = RichText.fromHtml(note.html)
        RichText.applyChecklistVisuals(initialText, colors.secondary)
        body.setText(initialText)
        body.justificationMode = if (note.justified) {
            Layout.JUSTIFICATION_MODE_INTER_WORD
        } else {
            Layout.JUSTIFICATION_MODE_NONE
        }
        // Open every note at its beginning, not at the last character.
        body.setSelection(0)
        bodyField = body
        var checklistTouchLineStart: Int? = null
        body.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    val checkboxLine = findChecklistMarkerAt(body, event)
                    if (checkboxLine != null) {
                        rememberedEditorSelection = null
                        checklistTouchLineStart = checkboxLine
                        true
                    } else {
                        rememberedEditorSelection = null
                        false
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val lineStart = checklistTouchLineStart
                    checklistTouchLineStart = null
                    if (lineStart != null) {
                        toggleChecklistItem(body, lineStart)
                        true
                    } else false
                }
                MotionEvent.ACTION_CANCEL -> {
                    val handled = checklistTouchLineStart != null
                    checklistTouchLineStart = null
                    handled
                }
                else -> checklistTouchLineStart != null
            }
        }
        body.setOnKeyListener { _, keyCode, event ->
            if (event.action == android.view.KeyEvent.ACTION_DOWN && event.isCtrlPressed) {
                when {
                    keyCode == android.view.KeyEvent.KEYCODE_Z && event.isShiftPressed -> {
                        redoLastAction()
                        true
                    }
                    keyCode == android.view.KeyEvent.KEYCODE_Z -> {
                        undoLastAction()
                        true
                    }
                    keyCode == android.view.KeyEvent.KEYCODE_Y -> {
                        redoLastAction()
                        true
                    }
                    else -> false
                }
            } else false
        }

        val editorFrame = FrameLayout(this).apply {
            setBackgroundColor(colors.editor)
        }
        val editorScroll = ViewportLockedScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            setBackgroundColor(colors.editor)
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        editorScroll.addView(body, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        editorFrame.addView(editorScroll, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        installFadingScrollIndicator(editorScroll, editorFrame)
        root.addView(editorFrame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        if (storage.isToolbarAtBottom()) {
            root.addView(editorToolbarPanel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        editorScroll.post {
            body.minimumHeight = editorScroll.height
            editorScroll.scrollTo(0, 0)
            body.setSelection(0)
        }


        val stats = text("Слова: 0 · Символы: 0", 12f, colors.secondary).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(2), dp(16), dp(4))
        }
        fun refreshStats(value: CharSequence) {
            val content = value.toString()
            val words = countMeaningfulWords(content)
            val characters = content.codePointCount(0, content.length)
            stats.text = "Слова: $words · Символы: $characters"
        }
        refreshStats(body.text)
        root.addView(stats, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(28)))

        var changeStart = 0
        var insertedCount = 0
        var removedCount = 0
        var pendingUndoSnapshot: EditorSnapshot? = null
        var pendingAlignmentSnapshot: List<RichText.ParagraphAlignmentRecord> = emptyList()
        var changingProgrammatically = false
        body.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
                changeStart = start
                removedCount = count
                insertedCount = after
                pendingAlignmentSnapshot = (s as? Spanned)?.let { RichText.captureParagraphAlignments(it) }.orEmpty()
                pendingUndoSnapshot = if (!suppressUndoTracking && undoGroupDepth == 0 && !changingProgrammatically && s != null) {
                    EditorSnapshot(
                        SpannableStringBuilder(s),
                        body.selectionStart.coerceAtLeast(0),
                        body.selectionEnd.coerceAtLeast(0)
                    )
                } else null
            }

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit

            override fun afterTextChanged(editable: Editable?) {
                if (editable == null) return
                if (suppressUndoTracking) {
                    pendingUndoSnapshot = null
                    pendingAlignmentSnapshot = emptyList()
                    refreshStats(editable)
                    saveCurrentNote(debounce = true)
                    return
                }
                if (changingProgrammatically || undoGroupDepth > 0) {
                    pendingUndoSnapshot = null
                    pendingAlignmentSnapshot = emptyList()
                    refreshStats(editable)
                    return
                }

                val start = changeStart.coerceIn(0, editable.length)
                val end = (changeStart + insertedCount).coerceIn(start, editable.length)
                val insertedText = editable.subSequence(start, end).toString()
                if (pendingAlignmentSnapshot.isNotEmpty()) {
                    RichText.restoreParagraphAlignmentsAfterEdit(
                        editable,
                        pendingAlignmentSnapshot,
                        changeStart,
                        removedCount,
                        insertedText
                    )
                }
                pendingAlignmentSnapshot = emptyList()
                // Defer recording until after the inserted character is known:
                // Enter must be its own undo step, not merged into word typing.
                pendingUndoSnapshot?.let { snapshot ->
                    val isOrdinarySingleCharacter = removedCount == 0 && insertedCount == 1 &&
                        start < editable.length && editable[start] != '\n'
                    pushUndoSnapshot(
                        body,
                        snapshot.content,
                        snapshot.selectionStart,
                        snapshot.selectionEnd,
                        mergeTyping = isOrdinarySingleCharacter
                    )
                }
                pendingUndoSnapshot = null

                if (end > start && !replacingParagraphIndent) {
                    applyPendingStyles(editable, start, end)
                }
                refreshStats(editable)

                // Only a single typed newline starts/continues a list. A pasted
                // multi-line block is left untouched.
                val typedEnter = insertedCount == 1 && start < editable.length && editable[start] == '\n'
                var handledListEnter = false
                val beforeListAlignmentSnapshot = RichText.captureParagraphAlignments(editable)
                if (typedEnter) {
                    val currentLineStart = editable.toString().lastIndexOf('\n', (start - 1).coerceAtLeast(-1)) + 1
                    val currentLine = editable.subSequence(currentLineStart, start).toString()
                    val currentPrefix = when {
                        currentLine.startsWith(BULLET_PREFIX) -> BULLET_PREFIX
                        currentLine.startsWith(CHECKBOX_PREFIX) || currentLine.startsWith(CHECKED_CHECKBOX_PREFIX) -> CHECKBOX_PREFIX
                        else -> null
                    }
                    if (currentPrefix != null) {
                        changingProgrammatically = true
                        if (currentLine.removePrefix(if (currentLine.startsWith(CHECKED_CHECKBOX_PREFIX)) CHECKED_CHECKBOX_PREFIX else currentPrefix).isBlank()) {
                            // A second Enter on an empty list item exits the list
                            // and removes the just-created empty marker row.
                            editable.delete(currentLineStart, (start + 1).coerceAtMost(editable.length))
                            body.setSelection(currentLineStart.coerceIn(0, editable.length))
                        } else {
                            val nextPrefix = if (currentPrefix == BULLET_PREFIX) BULLET_PREFIX else CHECKBOX_PREFIX
                            editable.insert((start + 1).coerceAtMost(editable.length), nextPrefix)
                            body.setSelection((start + 1 + nextPrefix.length).coerceIn(0, editable.length))
                        }
                        changingProgrammatically = false
                        RichText.restoreParagraphAlignmentsByContent(editable, beforeListAlignmentSnapshot)
                        handledListEnter = true
                    }
                }

                // A manual Enter inside a centred/right-aligned paragraph creates
                // a new paragraph with that same explicit alignment. This is a
                // deliberate split, not accidental inheritance from a neighbour.
                val previousLineStart = editable.toString().lastIndexOf('\n', (start - 1).coerceAtLeast(-1)) + 1
                val previousAlignment = if (typedEnter && !handledListEnter) {
                    paragraphAlignmentAt(editable, previousLineStart)
                } else null
                if (previousAlignment != null && start + 1 < editable.length) {
                    RichText.applyAlignment(
                        editable,
                        start + 1,
                        start + 1,
                        previousAlignment
                    )
                }

                // Auto-indent only a single newline typed by the user and only
                // for left/default or justified paragraphs, never centre/right.
                if (!handledListEnter && storage.isAutoIndentEnabled() && typedEnter) {
                    val allowIndent = previousAlignment != Layout.Alignment.ALIGN_CENTER &&
                        previousAlignment != Layout.Alignment.ALIGN_OPPOSITE
                    if (allowIndent) {
                        val beforeIndentAlignmentSnapshot = RichText.captureParagraphAlignments(editable)
                        val paragraphStart = start + 1
                        val oldIndentEnd = leadingIndentEnd(editable, paragraphStart)
                        changingProgrammatically = true
                        editable.replace(paragraphStart, oldIndentEnd, PARAGRAPH_INDENT)
                        changingProgrammatically = false
                        RichText.restoreParagraphAlignmentsByContent(editable, beforeIndentAlignmentSnapshot)
                        body.setSelection((paragraphStart + PARAGRAPH_INDENT.length).coerceIn(0, editable.length))
                        refreshStats(editable)
                    }
                }
                // Rebuild paragraph spans after newline removal/insertion so a divider's
                // centre alignment cannot remain attached to an emptied or merged row.
                RichText.normalizeParagraphAlignments(editable)
                saveCurrentNote(debounce = true)
            }
        })
    }

    private fun renderReader() {
        clearTextSearch()
        val note = currentNote() ?: run { renderFolder(); return }
        screen = Screen.READER
        versionTitleField = null
        titleField = null
        bodyField = null
        versionTextView = null
        versionContent = null
        readerSelection = null

        val root = newRoot()
        var readerSearchPanel: LinearLayout? = null
        root.addView(buildTopBar(
            "Чтение",
            back = true,
            actions = listOf(
                "История" to { saveCurrentNote(); showHistoryDialog(note) },
                "Экспорт" to { saveCurrentNote(); showExportDialog(note.title, listOf(DocumentExporter.noteChapter(note)), PortableLibraryCodec.encodeNote(note)) },
                "Изменить" to { saveCurrentNote(); previousScreen = Screen.READER; renderEditor() }
            )
        ))

        val markerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(6), dp(12), dp(6))
        }
        val markerButton = markerButtonView("Маркер", {
            currentReaderSelection()?.let { readerSelection = it }
        }) { showColorPicker(true) }
        markerRow.addView(markerButton, LinearLayout.LayoutParams(dp(42), dp(42)))
        val readerSearchButton = headerIconButton(HeaderActionIcon.SEARCH, "Поиск по тексту") {
            toggleSearchPanel(readerSearchPanel)
        }
        markerRow.addView(readerSearchButton, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginStart = dp(7) })
        readerSearchPanel = buildTextSearchPanel { readerTextView }
        if (!storage.isToolbarAtBottom()) {
            root.addView(markerRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(54)))
            root.addView(readerSearchPanel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        root.addView(text(note.title.ifBlank { "Без названия" }, 19f, colors.text, true).apply {
            setPadding(dp(16), dp(6), dp(16), dp(8))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val readerFrame = FrameLayout(this).apply { setBackgroundColor(colors.editor) }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            setBackgroundColor(colors.editor)
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        val content = RichText.fromHtml(note.html)
        RichText.applyChecklistVisuals(content, colors.secondary)
        readerContent = content
        val reader = TextView(this).apply {
            setTextIsSelectable(true)
            setText(content, TextView.BufferType.SPANNABLE)
            textSize = 17f
            setTextColor(colors.text)
            setPadding(dp(16), dp(14), dp(16), dp(24))
            setBackgroundColor(colors.editor)
            setLineSpacing(dp(3).toFloat(), 1f)
            gravity = Gravity.TOP or Gravity.START
            justificationMode = if (note.justified) Layout.JUSTIFICATION_MODE_INTER_WORD else Layout.JUSTIFICATION_MODE_NONE
        }
        readerTextView = reader
        scroll.addView(reader, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        readerFrame.addView(scroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        installFadingScrollIndicator(scroll, readerFrame)
        root.addView(readerFrame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        if (storage.isToolbarAtBottom()) {
            root.addView(markerRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(54)))
            root.addView(readerSearchPanel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        val stats = text("", 12f, colors.secondary).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(2), dp(16), dp(4))
        }
        val plain = content.toString()
        val words = countMeaningfulWords(plain)
        val characters = plain.codePointCount(0, plain.length)
        stats.text = "Слова: $words · Символы: $characters"
        root.addView(stats, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(28)))
    }

    private fun applyPendingStyles(editable: Editable, start: Int, end: Int) {
        var segmentStart = -1
        for (i in start until end) {
            val eligible = editable[i] != '\n' && editable[i] != '\t' && editable[i] != '\r'
            if (eligible && segmentStart < 0) segmentStart = i
            if ((!eligible || i == end - 1) && segmentStart >= 0) {
                val segmentEnd = if (eligible && i == end - 1) i + 1 else i
                if (segmentEnd > segmentStart) {
                    if (pendingBold) editable.setSpan(StyleSpan(Typeface.BOLD), segmentStart, segmentEnd, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    if (pendingItalic) editable.setSpan(StyleSpan(Typeface.ITALIC), segmentStart, segmentEnd, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    if (pendingUnderline) editable.setSpan(UnderlineSpan(), segmentStart, segmentEnd, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    if (pendingStrike) editable.setSpan(StrikethroughSpan(), segmentStart, segmentEnd, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    pendingHighlight?.let { editable.setSpan(BackgroundColorSpan(it), segmentStart, segmentEnd, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE) }
                    pendingForeground?.let { editable.setSpan(ForegroundColorSpan(it), segmentStart, segmentEnd, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE) }
                }
                segmentStart = -1
            }
        }
    }

    private fun toggleFormat(bit: Int) {
        val body = bodyField ?: return
        val range = editorSelectionRange(body)
        val start = range.first
        val end = range.second
        if (start == end) {
            if (bit == RichText.BOLD) pendingBold = !pendingBold else pendingItalic = !pendingItalic
            Toast.makeText(this, if (if (bit == RichText.BOLD) pendingBold else pendingItalic) "Стиль включён для нового текста" else "Стиль выключен", Toast.LENGTH_SHORT).show()
        } else {
            pushUndoSnapshot(body)
            withoutSearchOverlay(body.text) { RichText.toggleFontStyle(body.text, start, end, bit) }
            restoreEditorSelection(body, range)
            saveCurrentNote()
        }
    }

    private fun toggleUnderline() {
        val body = bodyField ?: return
        val range = editorSelectionRange(body)
        val start = range.first
        val end = range.second
        if (start == end) {
            pendingUnderline = !pendingUnderline
            Toast.makeText(this, if (pendingUnderline) "Подчёркивание включено для нового текста" else "Подчёркивание выключено", Toast.LENGTH_SHORT).show()
        } else {
            pushUndoSnapshot(body)
            withoutSearchOverlay(body.text) { RichText.toggleUnderline(body.text, start, end) }
            restoreEditorSelection(body, range)
            saveCurrentNote()
        }
    }

    private fun toggleStrike() {
        val body = bodyField ?: return
        val range = editorSelectionRange(body)
        val start = range.first
        val end = range.second
        if (start == end) {
            pendingStrike = !pendingStrike
            Toast.makeText(this, if (pendingStrike) "Зачёркивание включено для нового текста" else "Зачёркивание выключено", Toast.LENGTH_SHORT).show()
        } else {
            pushUndoSnapshot(body)
            withoutSearchOverlay(body.text) { RichText.toggleStrike(body.text, start, end) }
            restoreEditorSelection(body, range)
            saveCurrentNote()
        }
    }

    private data class NamedColor(val name: String, val value: Int)

    private fun currentReaderSelection(): Pair<Int, Int>? {
        val reader = readerTextView ?: return null
        val start = reader.selectionStart
        val end = reader.selectionEnd
        return if (start >= 0 && end >= 0 && start != end) {
            minOf(start, end) to maxOf(start, end)
        } else null
    }

    private fun currentVersionSelection(): Pair<Int, Int>? {
        val preview = versionTextView ?: return null
        val start = preview.selectionStart
        val end = preview.selectionEnd
        return if (start >= 0 && end >= 0 && start != end) {
            minOf(start, end) to maxOf(start, end)
        } else null
    }

    private fun showColorPicker(highlight: Boolean) {
        if (highlight && screen == Screen.READER) {
            currentReaderSelection()?.let { readerSelection = it }
            if (readerSelection == null) {
                Toast.makeText(this, "Сначала выдели фрагмент текста", Toast.LENGTH_SHORT).show()
                return
            }
        }
        if (highlight && screen == Screen.VERSION) {
            currentVersionSelection()?.let { versionSelection = it }
            if (versionSelection == null) {
                Toast.makeText(this, "Сначала выдели фрагмент текста", Toast.LENGTH_SHORT).show()
                return
            }
        }
        val originalColors = listOf(
            NamedColor("Жёлтый", Color.rgb(255, 255, 0)),
            NamedColor("Оранжевый", Color.rgb(255, 190, 120)),
            NamedColor("Розовый", Color.rgb(255, 180, 195)),
            NamedColor("Зелёный", Color.rgb(190, 230, 170)),
            NamedColor("Голубой", Color.rgb(170, 220, 245)),
            NamedColor("Сиреневый", Color.rgb(215, 190, 245)),
            NamedColor("Красный", Color.rgb(244, 140, 140)),
            NamedColor("Серый", Color.rgb(220, 220, 220))
        )
        // Pastel colours remain available for soft highlighting. The additional
        // saturated dark colours are deliberately shared by marker and text palettes.
        val saturatedColors = listOf(
            NamedColor("Насыщенный красный", Color.rgb(183, 28, 28)),
            NamedColor("Синий", Color.rgb(21, 101, 192)),
            NamedColor("Изумрудный", Color.rgb(0, 105, 55)),
            NamedColor("Фиолетовый", Color.rgb(106, 27, 154)),
            NamedColor("Бордовый", Color.rgb(136, 14, 79)),
            NamedColor("Тёмная бирюза", Color.rgb(0, 96, 100)),
            NamedColor("Тёмно-оранжевый", Color.rgb(191, 54, 12)),
            NamedColor("Индиго", Color.rgb(40, 53, 147))
        )
        val presets = originalColors + saturatedColors
        val dialogContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(8))
            setBackgroundColor(colors.surface)
        }
        val dialog = dialogBuilder()
            .setTitle(if (highlight) "Цвет выделения" else "Цвет текста")
            .setView(dialogContent)
            .setNegativeButton("Закрыть", null)
            .create()

        fun addColorRow(label: String, color: Int?, reset: Boolean = false, custom: Boolean = false) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(7), dp(8), dp(7))
                isClickable = true
                isFocusable = true
                background = roundedDrawable(colors.surface, dp(8))
            }
            val swatch = View(this).apply {
                background = if (reset) roundedDrawable(colors.surface, dp(3), colors.outline, dp(1))
                    else roundedDrawable(color ?: colors.outline, dp(3), colors.outline, dp(1))
            }
            row.addView(swatch, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(12) })
            row.addView(text(label, 15f, colors.text), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.setOnClickListener {
                dialog.dismiss()
                when {
                    reset -> applyChosenColor(null, highlight)
                    custom -> showCustomColorDialog(highlight)
                    color != null -> applyChosenColor(color, highlight)
                }
            }
            dialogContent.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)))
        }

        addColorRow(if (highlight) "Без выделения" else "Обычный цвет текста", null, reset = true)
        presets.forEach { addColorRow(it.name, it.value) }
        addColorRow("Свой цвет…", colors.secondary, custom = true)
        dialog.show()
    }

    private fun showCustomColorDialog(highlight: Boolean) {
        val input = EditText(this).apply {
            hint = "Например, #FFD700"
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
            setTextColor(colors.text)
            setHintTextColor(colors.secondary)
            backgroundTintList = ColorStateList.valueOf(colors.accent)
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(6), dp(22), 0)
            addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))
        }
        dialogBuilder()
            .setTitle("Свой цвет")
            .setView(container)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Применить") { _, _ ->
                val color = RichText.parseHexColor(input.text.toString())
                if (color == null) Toast.makeText(this, "Введи цвет в формате #RRGGBB", Toast.LENGTH_SHORT).show()
                else applyChosenColor(color, highlight)
            }
            .show()
    }

    private fun applyChosenColor(color: Int?, highlight: Boolean) {
        val editor = bodyField
        val reading = readerContent
        val versionText = versionContent
        val editable: Editable? = when {
            editor != null -> editor.text
            reading != null -> reading
            versionText != null -> versionText
            else -> null
        }
        if (editable == null) return

        val selectedRange = when (screen) {
            Screen.EDITOR -> editor?.let { editorSelectionRange(it) } ?: (0 to 0)
            Screen.READER -> readerSelection ?: (0 to 0)
            Screen.VERSION -> versionSelection ?: (0 to 0)
            else -> 0 to 0
        }
        val selectionStart = selectedRange.first
        val selectionEnd = selectedRange.second

        if (selectionStart == selectionEnd) {
            if (screen == Screen.READER || screen == Screen.VERSION) {
                Toast.makeText(this, "Сначала выдели фрагмент текста", Toast.LENGTH_SHORT).show()
                return
            }
            if (highlight) pendingHighlight = color else pendingForeground = color
            Toast.makeText(this, if (color == null) "Цвет по умолчанию для нового текста" else "Цвет применится к новому тексту", Toast.LENGTH_SHORT).show()
        } else {
            if (screen == Screen.EDITOR && editor != null) pushUndoSnapshot(editor)
            withoutSearchOverlay(editable) {
                if (highlight) {
                    if (color == null) RichText.clearHighlight(editable, selectionStart, selectionEnd)
                    else RichText.setHighlight(editable, selectionStart, selectionEnd, color)
                } else {
                    if (screen != Screen.EDITOR) return
                    if (color == null) RichText.clearForeground(editable, selectionStart, selectionEnd)
                    else RichText.setForeground(editable, selectionStart, selectionEnd, color)
                }
            }
            when (screen) {
                Screen.READER -> {
                    readerTextView?.setText(reading, TextView.BufferType.SPANNABLE)
                    readerTextView?.invalidate()
                    readerSelection = selectedRange
                    saveCurrentNote()
                }
                Screen.VERSION -> {
                    val version = currentNote()?.history?.firstOrNull { it.id == currentVersionId }
                    if (version != null && versionText != null) {
                        version.html = htmlWithoutSearchMarks(versionText)
                        versionTextView?.setText(versionText, TextView.BufferType.SPANNABLE)
                        versionTextView?.invalidate()
                        versionSelection = selectedRange
                        saveLibrary()
                    }
                }
                Screen.EDITOR -> {
                    if (editor != null) restoreEditorSelection(editor, selectedRange)
                    saveCurrentNote()
                }
                else -> Unit
            }
        }
    }

    /**
     * Preserve the visible document position while changing selection or paragraph spans.
     * EditText normally asks its parent ScrollView to reveal the active selection end;
     * that is precisely the jump users reported. The editor's ScrollView temporarily
     * treats these requests as handled, then the previous viewport is restored after
     * the synchronous and deferred cursor-visibility passes have completed.
     */
    private fun preserveEditorViewport(body: EditText, action: () -> Unit) {
        val scroll = body.parent as? ViewportLockedScrollView
        val scrollX = scroll?.scrollX ?: 0
        val scrollY = scroll?.scrollY ?: 0
        val bodyScrollX = body.scrollX
        val bodyScrollY = body.scrollY
        scroll?.holdViewport(180L)

        action()

        fun restoreViewport() {
            if (scroll != null && !scroll.isHoldingViewport) return
            body.scrollTo(bodyScrollX, bodyScrollY)
            scroll?.scrollTo(scrollX, scrollY)
        }

        // Selection changes can schedule more than one ensureCursorVisible pass.
        body.post { restoreViewport() }
        body.postDelayed({ restoreViewport() }, 24L)
        body.postDelayed({ restoreViewport() }, 64L)
        body.postDelayed({ restoreViewport() }, 120L)
    }

    private fun applyAlignment(alignment: Layout.Alignment) {
        val body = bodyField ?: return
        preserveEditorViewport(body) {
            val range = editorSelectionRange(body)
            pushUndoSnapshot(body)
            RichText.applyAlignment(body.text, range.first, range.second, alignment)
            currentNote()?.justified = false
            body.justificationMode = Layout.JUSTIFICATION_MODE_NONE
            restoreEditorSelection(body, range)
            saveCurrentNote()
        }
    }

    private fun paragraphAlignmentAt(text: Spanned, paragraphStart: Int): Layout.Alignment? {
        if (text.isEmpty() || paragraphStart !in 0 until text.length) return null
        return text.getSpans(
            paragraphStart,
            (paragraphStart + 1).coerceAtMost(text.length),
            AlignmentSpan.Standard::class.java
        ).firstOrNull { span ->
            text.getSpanStart(span) == paragraphStart && text.getSpanEnd(span) > paragraphStart
        }?.alignment
    }

    private fun isIndentCharacter(character: Char): Boolean =
        character == ' ' || character == '\t' || character == '\u00A0' ||
            character == '\u2007' || character == '\u202F' || character == '\u205F' ||
            character == '\u3000' || character in '\u2000'..'\u200A'

    private fun leadingIndentEnd(value: CharSequence, start: Int): Int {
        var position = start.coerceIn(0, value.length)
        while (position < value.length && isIndentCharacter(value[position])) position++
        return position
    }

    /**
     * Normalizes every non-empty paragraph to exactly eight ordinary spaces.
     * It deliberately replaces existing spaces, tabs and HTML non-breaking spaces
     * instead of adding to them, so repeated presses are idempotent.
     */
    private fun applyTabToAllParagraphs() {
        val body = bodyField ?: return
        val editable = body.text
        val alignmentSnapshot = RichText.captureParagraphAlignments(editable)
        if (editable.isEmpty()) {
            Toast.makeText(this, "В заметке пока нет текста", Toast.LENGTH_SHORT).show()
            return
        }

        val prefixes = mutableListOf<Pair<Int, Int>>()
        var paragraphStart = 0
        while (paragraphStart < editable.length) {
            val newline = editable.toString().indexOf('\n', paragraphStart)
            val paragraphEnd = if (newline < 0) editable.length else newline
            val indentEnd = leadingIndentEnd(editable, paragraphStart)
            val paragraphText = editable.subSequence(paragraphStart, paragraphEnd).toString().trim()
            val paragraphAlignment = editable.getSpans(
                paragraphStart,
                (paragraphEnd.coerceAtLeast(paragraphStart + 1)).coerceAtMost(editable.length),
                AlignmentSpan.Standard::class.java
            ).firstOrNull { span ->
                editable.getSpanStart(span) == paragraphStart && editable.getSpanEnd(span) > paragraphStart
            }?.alignment
            val isCenteredOrRight = paragraphAlignment == Layout.Alignment.ALIGN_CENTER ||
                paragraphAlignment == Layout.Alignment.ALIGN_OPPOSITE
            val paragraphStartsWithListMarker = editable.subSequence(paragraphStart, paragraphEnd)
                .let { it.startsWith(BULLET_PREFIX) || it.startsWith(CHECKBOX_PREFIX) || it.startsWith(CHECKED_CHECKBOX_PREFIX) }
            if (indentEnd < paragraphEnd && paragraphText != "***" && !isCenteredOrRight && !paragraphStartsWithListMarker) {
                prefixes.add(paragraphStart to indentEnd)
            }
            if (newline < 0) break
            paragraphStart = newline + 1
        }

        val selection = editorSelectionRange(body)
        val oldSelectionStart = selection.first
        val oldSelectionEnd = selection.second
        fun mapPosition(original: Int): Int {
            var shift = 0
            for ((prefixStart, prefixEnd) in prefixes) {
                val delta = PARAGRAPH_INDENT.length - (prefixEnd - prefixStart)
                when {
                    original >= prefixEnd -> shift += delta
                    original >= prefixStart -> return prefixStart + shift + PARAGRAPH_INDENT.length
                    else -> break
                }
            }
            return (original + shift).coerceIn(0, editable.length + shift)
        }

        val mappedStart = mapPosition(oldSelectionStart)
        val mappedEnd = mapPosition(oldSelectionEnd)
        var changedCount = 0
        beginUndoGroup(body)
        replacingParagraphIndent = true
        prefixes.asReversed().forEach { (prefixStart, prefixEnd) ->
            val currentPrefix = editable.subSequence(prefixStart, prefixEnd).toString()
            if (currentPrefix != PARAGRAPH_INDENT) {
                editable.replace(prefixStart, prefixEnd, PARAGRAPH_INDENT)
                changedCount++
            }
        }
        RichText.restoreParagraphAlignmentsByContent(editable, alignmentSnapshot)
        replacingParagraphIndent = false
        endUndoGroup()
        body.setSelection(
            mappedStart.coerceIn(0, editable.length),
            mappedEnd.coerceIn(0, editable.length)
        )
        rememberedEditorSelection = if (mappedStart != mappedEnd) mappedStart to mappedEnd else null
        saveCurrentNote()
        Toast.makeText(
            this,
            if (changedCount == 0) "У всех абзацев уже единый отступ" else "Единый отступ установлен: $changedCount абз.",
            Toast.LENGTH_SHORT
        ).show()
    }

    /** Remove leading indentation only from the selected paragraphs (or the caret paragraph). */
    private fun removeTabFromSelectedParagraphs() {
        val body = bodyField ?: return
        val editable = body.text
        if (editable.isEmpty()) return
        val alignmentSnapshot = RichText.captureParagraphAlignments(editable)

        val selection = editorSelectionRange(body)
        val low = minOf(selection.first, selection.second).coerceIn(0, editable.length)
        val high = maxOf(selection.first, selection.second).coerceIn(0, editable.length)
        val ranges = mutableListOf<Pair<Int, Int>>()
        var lineStart = 0
        val raw = editable.toString()
        while (lineStart < raw.length) {
            val newline = raw.indexOf('\n', lineStart)
            val lineEnd = if (newline < 0) raw.length else newline
            val selected = if (low == high) {
                low >= lineStart && (low < lineEnd || (newline < 0 && low == lineEnd))
            } else {
                lineEnd >= low && lineStart < high
            }
            if (selected) {
                val indentEnd = leadingIndentEnd(editable, lineStart)
                if (indentEnd > lineStart) ranges.add(lineStart to indentEnd)
            }
            if (newline < 0) break
            lineStart = newline + 1
        }

        if (ranges.isEmpty()) {
            Toast.makeText(this, "В выбранных абзацах нет табуляции", Toast.LENGTH_SHORT).show()
            return
        }

        fun mapPosition(position: Int): Int {
            var removedBefore = 0
            for ((start, end) in ranges) {
                when {
                    position >= end -> removedBefore += end - start
                    position > start -> return start - removedBefore
                    else -> break
                }
            }
            return (position - removedBefore).coerceIn(0, editable.length)
        }

        val mappedStart = mapPosition(selection.first)
        val mappedEnd = mapPosition(selection.second)
        preserveEditorViewport(body) {
            beginUndoGroup(body)
            replacingParagraphIndent = true
            ranges.asReversed().forEach { (start, end) -> editable.delete(start, end) }
            RichText.restoreParagraphAlignmentsByContent(editable, alignmentSnapshot)
            replacingParagraphIndent = false
            endUndoGroup()
            body.setSelection(mappedStart.coerceIn(0, editable.length), mappedEnd.coerceIn(0, editable.length))
            rememberedEditorSelection = if (mappedStart != mappedEnd) mappedStart to mappedEnd else null
            saveCurrentNote()
        }
        Toast.makeText(this, "Табуляция удалена: ${ranges.size} абз.", Toast.LENGTH_SHORT).show()
    }

    /** Insert a centred *** divider on the selected empty line or the next available line. */
    private fun insertCenteredDivider() {
        val body = bodyField ?: return
        val editable = body.text
        val alignmentSnapshot = RichText.captureParagraphAlignments(editable)
        val source = editable.toString()
        val caret = editorSelectionRange(body).first.coerceIn(0, editable.length)
        beginUndoGroup(body)
        val currentStart = source.lastIndexOf('\n', (caret - 1).coerceAtLeast(-1)) + 1
        val currentBreak = source.indexOf('\n', currentStart)
        val currentEnd = if (currentBreak < 0) source.length else currentBreak
        val currentLine = source.substring(currentStart, currentEnd)

        var dividerStart: Int
        if (currentLine.all { isIndentCharacter(it) }) {
            editable.replace(currentStart, currentEnd, "***")
            dividerStart = currentStart
        } else {
            val nextStart = if (currentBreak < 0) source.length else currentBreak + 1
            val nextBreak = source.indexOf('\n', nextStart)
            val nextEnd = if (nextBreak < 0) source.length else nextBreak
            val nextLine = if (nextStart <= source.length) source.substring(nextStart, nextEnd) else ""
            if (nextStart < source.length && nextLine.all { isIndentCharacter(it) }) {
                editable.replace(nextStart, nextEnd, "***")
                dividerStart = nextStart
            } else if (currentBreak < 0) {
                editable.insert(editable.length, "\n***")
                dividerStart = editable.length - 3
            } else {
                // Insert before the existing paragraph separator, not at the next
                // paragraph's first character: an inclusive alignment span must not
                // absorb this new divider.
                editable.insert(currentBreak, "\n***")
                dividerStart = currentBreak + 1
            }
        }
        RichText.restoreParagraphAlignmentsByContent(editable, alignmentSnapshot)
        val dividerEnd = (dividerStart + 3).coerceAtMost(editable.length)
        val paragraphEnd = if (dividerEnd < editable.length && editable[dividerEnd] == '\n') dividerEnd + 1 else dividerEnd
        RichText.applyAlignment(editable, dividerStart, paragraphEnd, Layout.Alignment.ALIGN_CENTER)
        body.setSelection(dividerEnd)
        endUndoGroup()
        rememberedEditorSelection = null
        saveCurrentNote()
        Toast.makeText(this, "Разделитель добавлен по центру", Toast.LENGTH_SHORT).show()
    }

    /** Ensure exactly one empty line between adjacent non-empty paragraphs; repeated use is idempotent. */
    private fun addBlankLinesBetweenParagraphs() {
        val body = bodyField ?: return
        val editable = body.text
        val alignmentSnapshot = RichText.captureParagraphAlignments(editable)
        val value = editable.toString()
        if (value.isBlank()) return
        val insertions = mutableListOf<Int>()
        var lineStart = 0
        for (i in value.indices) {
            if (value[i] != '\n') continue
            val nextStart = i + 1
            if (nextStart >= value.length || value[nextStart] == '\n') {
                lineStart = nextStart
                continue
            }
            val currentHasText = value.substring(lineStart, i).any { !isIndentCharacter(it) }
            val nextBreak = value.indexOf('\n', nextStart).let { if (it < 0) value.length else it }
            val nextHasText = value.substring(nextStart, nextBreak).any { !isIndentCharacter(it) }
            if (currentHasText && nextHasText) insertions.add(i)
            lineStart = nextStart
        }
        if (insertions.isEmpty()) {
            Toast.makeText(this, "Пустые строки уже расставлены", Toast.LENGTH_SHORT).show()
            return
        }
        beginUndoGroup(body)
        val oldRange = editorSelectionRange(body)
        val oldStart = oldRange.first.coerceAtLeast(0)
        val oldEnd = oldRange.second.coerceAtLeast(0)
        insertions.asReversed().forEach { editable.insert(it, "\n") }
        RichText.restoreParagraphAlignmentsByContent(editable, alignmentSnapshot)
        fun mapped(position: Int): Int = (position + insertions.count { it <= position }).coerceIn(0, editable.length)
        val mappedStart = mapped(oldStart)
        val mappedEnd = mapped(oldEnd)
        body.setSelection(mappedStart, mappedEnd)
        endUndoGroup()
        rememberedEditorSelection = if (mappedStart != mappedEnd) mappedStart to mappedEnd else null
        saveCurrentNote()
        Toast.makeText(this, "Добавлены пустые строки: ${insertions.size}", Toast.LENGTH_SHORT).show()
    }

    /** Remove every whitespace-only line, including leading and trailing empty lines. */
    private fun removeBlankLines() {
        val body = bodyField ?: return
        val editable = body.text
        if (editable.isEmpty()) return
        val alignmentSnapshot = RichText.captureParagraphAlignments(editable)
        var removed = 0
        val selection = editorSelectionRange(body)
        var selectionStart = selection.first.coerceAtLeast(0)
        var selectionEnd = selection.second.coerceAtLeast(0)
        beginUndoGroup(body)
        while (true) {
            val value = editable.toString()
            val lines = mutableListOf<Triple<Int, Int, Int>>() // start, content end, newline index (-1 for final line)
            var start = 0
            while (start <= value.length) {
                val newline = value.indexOf('\n', start)
                val end = if (newline < 0) value.length else newline
                lines.add(Triple(start, end, newline))
                if (newline < 0) break
                start = newline + 1
            }
            val blank = lines.lastOrNull { (lineStart, lineEnd, _) ->
                (lineStart until lineEnd).all { isIndentCharacter(value[it]) }
            } ?: break
            val (lineStart, _, newline) = blank
            val deleteStart: Int
            val deleteEnd: Int
            if (newline >= 0) {
                deleteStart = lineStart
                deleteEnd = newline + 1
            } else if (lineStart > 0) {
                deleteStart = lineStart - 1
                deleteEnd = value.length
            } else {
                deleteStart = 0
                deleteEnd = value.length
            }
            if (deleteEnd <= deleteStart) break
            editable.delete(deleteStart, deleteEnd)
            val amount = deleteEnd - deleteStart
            fun adjust(position: Int): Int = when {
                position <= deleteStart -> position
                position >= deleteEnd -> position - amount
                else -> deleteStart
            }
            selectionStart = adjust(selectionStart)
            selectionEnd = adjust(selectionEnd)
            removed++
        }
        RichText.restoreParagraphAlignmentsByContent(editable, alignmentSnapshot)
        endUndoGroup()
        body.setSelection(selectionStart.coerceIn(0, editable.length), selectionEnd.coerceIn(0, editable.length))
        rememberedEditorSelection = if (selectionStart != selectionEnd) selectionStart to selectionEnd else null
        saveCurrentNote()
        Toast.makeText(this, if (removed == 0) "Пустых строк нет" else "Удалено пустых строк: $removed", Toast.LENGTH_SHORT).show()
    }

    private fun startList(checklist: Boolean) {
        val body = bodyField ?: return
        val editable = body.text
        val alignmentSnapshot = RichText.captureParagraphAlignments(editable)
        val value = editable.toString()
        val caret = editorSelectionRange(body).first.coerceIn(0, editable.length)
        val lineStart = value.lastIndexOf('\n', (caret - 1).coerceAtLeast(-1)) + 1
        val currentBreak = value.indexOf('\n', lineStart)
        val lineEnd = if (currentBreak < 0) value.length else currentBreak
        val currentLine = value.substring(lineStart, lineEnd)
        val prefix = if (checklist) CHECKBOX_PREFIX else BULLET_PREFIX
        var markerStart: Int

        beginUndoGroup(body)
        if (currentLine.all { it.isWhitespace() }) {
            editable.replace(lineStart, lineEnd, prefix)
            markerStart = lineStart
        } else {
            val nextStart = if (currentBreak < 0) value.length else currentBreak + 1
            val nextBreak = value.indexOf('\n', nextStart)
            val nextEnd = if (nextBreak < 0) value.length else nextBreak
            val nextLine = value.substring(nextStart, nextEnd)
            if (nextLine.all { it.isWhitespace() }) {
                editable.replace(nextStart, nextEnd, prefix)
                markerStart = nextStart
            } else if (currentBreak < 0) {
                editable.insert(lineEnd, "\n$prefix")
                markerStart = lineEnd + 1
            } else {
                editable.insert(currentBreak, "\n$prefix")
                markerStart = currentBreak + 1
            }
        }
        RichText.restoreParagraphAlignmentsByContent(editable, alignmentSnapshot)
        endUndoGroup()
        body.setSelection((markerStart + prefix.length).coerceIn(0, editable.length))
        rememberedEditorSelection = null
        saveCurrentNote()
    }

    private fun findChecklistMarkerAt(body: EditText, event: MotionEvent): Int? {
        val layout = body.layout ?: return null
        val vertical = (event.y + body.scrollY - body.totalPaddingTop).toInt().coerceAtLeast(0)
        val line = layout.getLineForVertical(vertical)
        val lineStart = layout.getLineStart(line).coerceIn(0, body.text.length)
        val hasMarker = body.text.startsWith(CHECKBOX_PREFIX, lineStart) ||
            body.text.startsWith(CHECKED_CHECKBOX_PREFIX, lineStart)
        if (!hasMarker) return null
        val offset = layout.getOffsetForHorizontal(line, event.x - body.totalPaddingLeft)
        return if (offset in lineStart..(lineStart + 2)) lineStart else null
    }

    private fun toggleChecklistItem(body: EditText, lineStart: Int) {
        val editable = body.text
        if (lineStart < 0 || lineStart + 1 >= editable.length) return
        val current = editable.substring(lineStart, lineStart + 2)
        val replacement = when (current) {
            CHECKBOX_PREFIX -> CHECKED_CHECKBOX_PREFIX
            CHECKED_CHECKBOX_PREFIX -> CHECKBOX_PREFIX
            else -> return
        }
        editable.replace(lineStart, lineStart + 1, replacement.substring(0, 1))
        RichText.applyChecklistVisuals(editable, colors.secondary)
        body.setSelection((lineStart + 2).coerceIn(0, editable.length))
        rememberedEditorSelection = null
        saveCurrentNote()
    }

    // Creates an unambiguous comparison key for the note's saved state.
    // Length prefixes prevent collisions when title or HTML contain separators.
    private fun noteSnapshotKey(title: String, html: String, justified: Boolean): String {
        return buildString {
            append(title.length)
            append(':')
            append(title)
            append(html.length)
            append(':')
            append(html)
            append(if (justified) '1' else '0')
        }
    }

    private fun saveCurrentNote(debounce: Boolean = false) {
        if (!::storage.isInitialized) return
        val note = currentNote() ?: return
        val newTitle = titleField?.text?.toString()?.ifBlank { "Без названия" } ?: note.title
        val newHtml = when {
            bodyField != null -> htmlWithoutSearchMarks(bodyField!!.text)
            readerContent != null -> htmlWithoutSearchMarks(readerContent!!)
            else -> note.html
        }
        val oldKey = noteSnapshotKey(note.title, note.html, note.justified)
        val newKey = noteSnapshotKey(newTitle, newHtml, note.justified)

        if (newKey != oldKey) note.lastEditedAt = System.currentTimeMillis()
        note.title = newTitle
        note.html = newHtml

        if (debounce) {
            saveHandler.removeCallbacks(delayedSave)
            saveHandler.postDelayed(delayedSave, 900)
        } else {
            saveLibrary()
        }
    }

    private fun saveManualVersion(note: Note) {
        saveCurrentNote()
        val versionNumber = note.history.size + 1
        note.history.add(
            NoteVersion(
                title = "Версия $versionNumber",
                noteTitle = note.title,
                html = note.html,
                justified = note.justified,
                createdAt = System.currentTimeMillis()
            )
        )
        saveLibrary()
        Toast.makeText(this, "Сохранена Версия $versionNumber", Toast.LENGTH_SHORT).show()
    }

    private fun formatTimestamp(value: Long): String {
        if (value <= 0L) return "дата не сохранена"
        return SimpleDateFormat("dd.MM.yyyy, HH:mm", Locale.getDefault()).format(Date(value))
    }

    private fun showHistoryDialog(note: Note) {
        if (note.history.isEmpty()) {
            dialogBuilder()
                .setTitle("История изменений")
                .setMessage("История пока пуста. Нажми «Сохранить версию», чтобы вручную добавить сюда текущий текст.")
                .setPositiveButton("Понятно", null)
                .show()
            return
        }
        val items = note.history.map { "${it.title} · ${formatTimestamp(it.createdAt)}" }.toTypedArray()
        dialogBuilder()
            .setTitle("История изменений · ${note.history.size}")
            .setItems(items) { _, which -> openVersionPage(note.history[which]) }
            .setNeutralButton("Очистить историю") { _, _ ->
                dialogBuilder()
                    .setTitle("Очистить историю?")
                    .setMessage("Все сохранённые версии этой заметки будут удалены. Текущий текст останется без изменений.")
                    .setNegativeButton("Отмена", null)
                    .setPositiveButton("Очистить") { _, _ ->
                        val noteSnapshot = copyNote(note).apply { history.clear() }
                        val folder = currentFolder()
                        val folderId = folder?.id.orEmpty()
                        val folderName = folder?.name.orEmpty()
                        note.history.toList().forEach { version ->
                            library.trash.add(0, TrashEntry(
                                kind = "version",
                                folderId = folderId,
                                folderName = folderName,
                                note = copyNote(noteSnapshot),
                                version = copyVersion(version)
                            ))
                        }
                        note.history.clear()
                        saveLibrary()
                        Toast.makeText(this, "Версии перемещены в корзину", Toast.LENGTH_SHORT).show()
                    }
                    .show()
            }
            .setPositiveButton("Закрыть", null)
            .show()
    }

    private fun openVersionPage(version: NoteVersion) {
        versionReturnScreen = screen
        currentVersionId = version.id
        renderVersionPage()
    }

    private fun renderVersionPage() {
        clearTextSearch()
        val note = currentNote() ?: run { renderFolder(); return }
        val version = note.history.firstOrNull { it.id == currentVersionId }
            ?: run { showHistoryDialog(note); return }
        screen = Screen.VERSION
        versionTitleField = null
        titleField = null
        bodyField = null
        readerTextView = null
        readerContent = null
        readerSelection = null
        versionSelection = null

        val root = newRoot()
        var versionSearchPanel: LinearLayout? = null
        root.addView(buildTopBar(
            "Просмотр версии",
            back = true,
            actions = listOf(
                "Удалить" to {
                    dialogBuilder().setTitle("Удалить версию?")
                        .setMessage("Сохранённая версия «${version.title}» будет удалена. Текущая заметка не изменится.")
                        .setNegativeButton("Отмена", null)
                        .setPositiveButton("Удалить") { _, _ ->
                            note.history.removeAll { it.id == version.id }
                            addToTrash(TrashEntry(
                                kind = "version",
                                folderId = currentFolderId.orEmpty(),
                                folderName = currentFolder()?.name.orEmpty(),
                                note = copyNote(note),
                                version = copyVersion(version)
                            ))
                            versionTitleField = null
                            currentVersionId = null
                            val returnTo = versionReturnScreen ?: Screen.READER
                            versionReturnScreen = null
                            if (returnTo == Screen.EDITOR) renderEditor() else renderReader()
                        }.show()
                },
                "Экспорт" to {
                    val chapterName = version.noteTitle.ifBlank { note.title }.ifBlank { "Без названия" }
                    val exportTitle = "$chapterName — ${version.title}"
                    showExportDialog(
                        "$chapterName ${version.title}",
                        listOf(ExportChapter(exportTitle, version.html, version.justified)),
                        PortableLibraryCodec.encodeNote(Note(
                            title = exportTitle,
                            html = version.html,
                            justified = version.justified
                        ))
                    )
                }
            )
        ))

        val versionTitle = EditText(this).apply {
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setText(version.title)
            textSize = 17f
            setTextColor(colors.text)
            hint = "Название версии"
            setHintTextColor(colors.secondary)
            includeFontPadding = false
            setPadding(dp(14), dp(3), dp(14), dp(3))
            background = roundedDrawable(colors.surface, dp(10), colors.outline, dp(1))
        }
        root.addView(versionTitle, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(44)
        ).apply { setMargins(dp(12), dp(3), dp(12), dp(7)) })
        versionTitleField = versionTitle
        versionTitle.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                version.title = s?.toString().orEmpty()
                saveLibrary()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        root.addView(text(
            "Глава: ${version.noteTitle.ifBlank { note.title }} · Сохранено: ${formatTimestamp(version.createdAt)}",
            12f, colors.secondary
        ).apply { setPadding(dp(16), 0, dp(16), dp(7)) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(2), dp(12), dp(6))
        }
        val copyButton = clickableText("Копировать текст", {
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText(
                version.noteTitle.ifBlank { version.title },
                RichText.plainText(version.html)
            ))
            Toast.makeText(this, "Текст версии скопирован", Toast.LENGTH_SHORT).show()
        }, 14f, colors.text, true).apply {
            background = roundedDrawable(colors.surface, dp(9), colors.outline, dp(1))
            minHeight = dp(42)
        }
        actionRow.addView(copyButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(42)).apply {
            marginEnd = dp(8)
        })
        val markerRowButton = markerButtonView("Маркер", {
            currentVersionSelection()?.let { versionSelection = it }
        }) { showColorPicker(true) }
        actionRow.addView(markerRowButton, LinearLayout.LayoutParams(dp(42), dp(42)))
        val versionSearchButton = headerIconButton(HeaderActionIcon.SEARCH, "Поиск по версии") {
            toggleSearchPanel(versionSearchPanel)
        }
        actionRow.addView(versionSearchButton, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginStart = dp(7) })
        versionSearchPanel = buildTextSearchPanel { versionTextView }
        if (!storage.isToolbarAtBottom()) {
            root.addView(actionRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50)))
            root.addView(versionSearchPanel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        val frame = FrameLayout(this).apply { setBackgroundColor(colors.editor) }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            setBackgroundColor(colors.editor)
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        val content = RichText.fromHtml(version.html)
        RichText.applyChecklistVisuals(content, colors.secondary)
        versionContent = content
        val preview = TextView(this).apply {
            setTextIsSelectable(true)
            setText(content, TextView.BufferType.SPANNABLE)
            textSize = 17f
            setTextColor(colors.text)
            setPadding(dp(16), dp(14), dp(16), dp(24))
            setBackgroundColor(colors.editor)
            setLineSpacing(dp(3).toFloat(), 1f)
            gravity = Gravity.TOP or Gravity.START
            justificationMode = if (version.justified) Layout.JUSTIFICATION_MODE_INTER_WORD else Layout.JUSTIFICATION_MODE_NONE
        }
        versionTextView = preview
        scroll.addView(preview, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        frame.addView(scroll, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        installFadingScrollIndicator(scroll, frame)
        root.addView(frame, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        if (storage.isToolbarAtBottom()) {
            root.addView(actionRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50)))
            root.addView(versionSearchPanel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val plain = content.toString()
        val words = countMeaningfulWords(plain)
        val characters = plain.codePointCount(0, plain.length)
        root.addView(text("Слова: $words · Символы: $characters", 12f, colors.secondary).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(2), dp(16), dp(4))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(28)))
    }

    private fun saveLibrary() {
        if (::storage.isInitialized) {
            saveHandler.removeCallbacks(delayedSave)
            storage.save(library)
        }
    }

    private fun showNameDialog(
        title: String,
        hint: String,
        initial: String = "",
        onSave: (String) -> Unit
    ) {
        val input = EditText(this).apply {
            this.hint = hint
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setText(initial)
            setSelection(text.length)
            setTextColor(colors.text)
            setHintTextColor(colors.secondary)
            backgroundTintList = ColorStateList.valueOf(colors.accent)
        }
        val container = LinearLayout(this).apply {
            setPadding(dp(22), dp(6), dp(22), 0)
            addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))
        }
        dialogBuilder()
            .setTitle(title)
            .setView(container)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Сохранить") { _, _ -> onSave(input.text.toString()) }
            .show()
        input.requestFocus()
    }

    private fun showExportDialog(baseName: String, chapters: List<ExportChapter>, portableJson: String? = null) {
        if (chapters.isEmpty() && portableJson == null) {
            Toast.makeText(this, "В папке пока нет заметок для экспорта", Toast.LENGTH_SHORT).show()
            return
        }
        pendingExportChapters = chapters
        pendingExportBaseName = baseName.ifBlank { "f-album" }
        pendingPortableJson = portableJson
        val labels = arrayOf(
            "Текстовый файл (.txt)",
            "Документ Word (.docx)",
            "PDF-документ (.pdf)",
            "Родной формат f-album с форматированием (.falbum.json)"
        )
        dialogBuilder()
            .setTitle("Экспортировать")
            .setItems(labels) { _, which ->
                pendingExportFormat = ExportFormat.values()[which]
                launchCreateDocument()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun launchCreateDocument() {
        val safeName = pendingExportBaseName
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .trim()
            .ifBlank { "f-album" }
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = pendingExportFormat.mimeType
            putExtra(Intent.EXTRA_TITLE, "$safeName.${pendingExportFormat.extension}")
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQUEST_EXPORT)
    }

    private fun launchImportDocument() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf(
                "application/json",
                "application/octet-stream",
                "text/plain",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            ))
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQUEST_IMPORT)
    }

    private fun importDocument(uri: android.net.Uri) {
        try {
            val displayName = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            } ?: "Импортированная заметка"
            val extension = displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IllegalStateException("Не удалось открыть выбранный файл")

            val nativeContent = if (extension == "falbum" || extension == "json") {
                PortableLibraryCodec.decodePortable(bytes.toString(Charsets.UTF_8))
            } else null

            when {
                nativeContent is PortableLibraryCodec.ImportedContent.FolderContent -> {
                    library.folders.add(nativeContent.folder)
                    saveLibrary()
                    renderHome()
                    Toast.makeText(this, "Папка «${nativeContent.folder.name}» импортирована", Toast.LENGTH_LONG).show()
                }
                nativeContent is PortableLibraryCodec.ImportedContent.LibraryContent -> {
                    library.folders.addAll(nativeContent.folders)
                    saveLibrary()
                    renderHome()
                    Toast.makeText(this, "Импортировано папок: ${nativeContent.folders.size}", Toast.LENGTH_LONG).show()
                }
                nativeContent is PortableLibraryCodec.ImportedContent.NoteContent -> {
                    addImportedNote(nativeContent.note)
                }
                extension == "txt" -> {
                    addImportedNote(PortableLibraryCodec.importText(bytes, displayName.substringBeforeLast('.', displayName)))
                }
                extension == "docx" -> {
                    addImportedNote(PortableLibraryCodec.importDocx(bytes, displayName.substringBeforeLast('.', displayName)))
                }
                extension == "falbum" || extension == "json" -> {
                    throw IllegalArgumentException("Это не файл библиотеки f-album или его формат не поддерживается")
                }
                else -> throw IllegalArgumentException("Поддерживаются файлы .falbum.json, .falbum, .docx и .txt. PDF пока не поддерживается для импорта.")
            }
        } catch (exception: Exception) {
            dialogBuilder()
                .setTitle("Не удалось импортировать файл")
                .setMessage(exception.localizedMessage ?: "Проверь формат выбранного файла.")
                .setPositiveButton("ОК", null)
                .show()
        }
    }

    private fun addImportedNote(note: Note) {
        val folder = currentFolder()
        if (screen == Screen.FOLDER && folder != null) {
            folder.notes.add(note)
            saveLibrary()
            renderFolder()
            Toast.makeText(this, "Заметка импортирована в «${folder.name}»", Toast.LENGTH_LONG).show()
        } else {
            var number = 1
            while (library.folders.any { it.name == "Импорт $number" }) number++
            val importedFolder = Folder(name = "Импорт $number", notes = mutableListOf(note))
            library.folders.add(importedFolder)
            saveLibrary()
            renderHome()
            Toast.makeText(this, "Создана папка «${importedFolder.name}»", Toast.LENGTH_LONG).show()
        }
    }

    @Deprecated("Deprecated in Android SDK; used for the native document picker")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        if (requestCode == REQUEST_IMPORT) {
            importDocument(uri)
            return
        }
        if (requestCode != REQUEST_EXPORT) return
        try {
            val output = contentResolver.openOutputStream(uri)
                ?: throw IllegalStateException("Не удалось открыть выбранный файл")
            output.use {
                when (pendingExportFormat) {
                    ExportFormat.TXT -> DocumentExporter.writeTxt(pendingExportChapters, it)
                    ExportFormat.DOCX -> DocumentExporter.writeDocx(pendingExportChapters, it)
                    ExportFormat.PDF -> DocumentExporter.writePdf(pendingExportChapters, it)
                    ExportFormat.FALBUM -> {
                        val portable = pendingPortableJson ?: throw IllegalStateException("Для этого объекта нет данных f-album")
                        it.write(portable.toByteArray(Charsets.UTF_8))
                    }
                }
            }
            Toast.makeText(this, "Файл сохранён", Toast.LENGTH_LONG).show()
        } catch (exception: Exception) {
            dialogBuilder()
                .setTitle("Не удалось сохранить файл")
                .setMessage(exception.localizedMessage ?: "Попробуй выбрать другое место.")
                .setPositiveButton("ОК", null)
                .show()
        }
    }

    private fun currentFolder(): Folder? = library.folders.firstOrNull { it.id == currentFolderId }

    private fun currentNote(): Note? = currentFolder()?.notes?.firstOrNull { it.id == currentNoteId }

    private fun rememberEditorSelection(body: EditText) {
        val start = body.selectionStart
        val end = body.selectionEnd
        if (start >= 0 && end >= 0 && start != end) {
            rememberedEditorSelection = minOf(start, end) to maxOf(start, end)
        }
    }

    private fun editorSelectionRange(body: EditText): Pair<Int, Int> {
        val start = body.selectionStart.coerceAtLeast(0)
        val end = body.selectionEnd.coerceAtLeast(0)
        if (start != end) {
            val range = minOf(start, end) to maxOf(start, end)
            rememberedEditorSelection = range
            return range
        }
        val remembered = rememberedEditorSelection
        if (remembered != null && remembered.first >= 0 && remembered.second <= body.text.length && remembered.first < remembered.second) {
            return remembered
        }
        return start to end
    }

    private fun restoreEditorSelection(body: EditText, range: Pair<Int, Int>) {
        val start = range.first.coerceIn(0, body.text.length)
        val end = range.second.coerceIn(0, body.text.length)
        if (start != end) {
            body.setSelection(start, end)
            rememberedEditorSelection = start to end
        } else {
            body.setSelection(start)
            rememberedEditorSelection = null
        }
    }

    private fun pushUndoSnapshot(
        body: EditText,
        content: CharSequence = body.text,
        selectionStart: Int = body.selectionStart,
        selectionEnd: Int = body.selectionEnd,
        mergeTyping: Boolean = false
    ) {
        if (suppressUndoTracking || undoGroupDepth > 0) return
        val now = System.currentTimeMillis()
        if (mergeTyping && lastUndoWasTyping && now - lastTypingUndoAt <= TYPING_UNDO_GROUP_MS) {
            lastTypingUndoAt = now
            return
        }
        var snapshotStart = selectionStart.coerceIn(0, content.length)
        var snapshotEnd = selectionEnd.coerceIn(0, content.length)
        if (snapshotStart == snapshotEnd) {
            val cached = rememberedEditorSelection
            if (cached != null && cached.first >= 0 && cached.second <= content.length && cached.first < cached.second) {
                snapshotStart = cached.first
                snapshotEnd = cached.second
            }
        }
        redoSnapshots.clear()
        undoSnapshots.addLast(
            EditorSnapshot(
                SpannableStringBuilder(content),
                snapshotStart,
                snapshotEnd
            )
        )
        while (undoSnapshots.size > MAX_UNDO_SNAPSHOTS) undoSnapshots.removeFirst()
        lastUndoWasTyping = mergeTyping
        lastTypingUndoAt = now
    }

    private fun beginUndoGroup(body: EditText) {
        if (undoGroupDepth == 0) pushUndoSnapshot(body)
        undoGroupDepth++
    }

    private fun endUndoGroup() {
        if (undoGroupDepth > 0) undoGroupDepth--
    }

    private fun undoLastAction() {
        val body = bodyField ?: return
        if (undoSnapshots.isEmpty()) {
            Toast.makeText(this, "Пока нечего отменять", Toast.LENGTH_SHORT).show()
            return
        }
        redoSnapshots.addLast(EditorSnapshot(
            SpannableStringBuilder(body.text),
            body.selectionStart.coerceAtLeast(0),
            body.selectionEnd.coerceAtLeast(0)
        ))
        val snapshot = undoSnapshots.removeLast()
        restoreEditorSnapshot(body, snapshot)
        lastUndoWasTyping = false
        lastTypingUndoAt = 0L
        saveCurrentNote()
        Toast.makeText(this, "Последнее действие отменено", Toast.LENGTH_SHORT).show()
    }

    private fun redoLastAction() {
        val body = bodyField ?: return
        if (redoSnapshots.isEmpty()) {
            Toast.makeText(this, "Пока нечего повторять", Toast.LENGTH_SHORT).show()
            return
        }
        undoSnapshots.addLast(EditorSnapshot(
            SpannableStringBuilder(body.text),
            body.selectionStart.coerceAtLeast(0),
            body.selectionEnd.coerceAtLeast(0)
        ))
        val snapshot = redoSnapshots.removeLast()
        restoreEditorSnapshot(body, snapshot)
        lastUndoWasTyping = false
        lastTypingUndoAt = 0L
        saveCurrentNote()
        Toast.makeText(this, "Действие повторено", Toast.LENGTH_SHORT).show()
    }

    private fun restoreEditorSnapshot(body: EditText, snapshot: EditorSnapshot) {
        suppressUndoTracking = true
        try {
            body.setText(snapshot.content, TextView.BufferType.EDITABLE)
            body.setSelection(
                snapshot.selectionStart.coerceIn(0, body.text.length),
                snapshot.selectionEnd.coerceIn(0, body.text.length)
            )
            RichText.applyChecklistVisuals(body.text, colors.secondary)
        } finally {
            suppressUndoTracking = false
        }
        rememberedEditorSelection = if (snapshot.selectionStart != snapshot.selectionEnd) {
            snapshot.selectionStart to snapshot.selectionEnd
        } else null
    }

    private fun copyAllEditorText() {
        val value = bodyField?.text?.toString() ?: return
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Текст заметки", value))
        Toast.makeText(this, "Весь текст скопирован", Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val REQUEST_EXPORT = 4107
        private const val REQUEST_IMPORT = 4108
        private const val PARAGRAPH_INDENT = "        "
        private const val BULLET_PREFIX = "• "
        private const val CHECKBOX_PREFIX = "☐ "
        private const val CHECKED_CHECKBOX_PREFIX = "☑ "
        private const val MAX_UNDO_SNAPSHOTS = 80
        private const val TYPING_UNDO_GROUP_MS = 850L
        private const val TRASH_RETENTION_MS = 30L * 24L * 60L * 60L * 1000L
    }
}
