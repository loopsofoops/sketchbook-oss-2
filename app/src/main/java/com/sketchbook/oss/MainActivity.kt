package com.sketchbook.oss

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.Window
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity(), SketchWorkspaceView.HostCallbacks {

    private lateinit var rootLayout: FrameLayout
    private lateinit var workspaceView: SketchWorkspaceView
    private lateinit var inlineEditText: EditText
    private var currentEditingField: InlineEditField = InlineEditField.NONE
    private var suppressWatcher: Boolean = false

    companion object {
        private const val REQ_IMPORT_IMAGE = 1001
        private const val REQ_IMPORT_LAYER = 1002
        private const val REQ_STORAGE_PERM = 1003
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching { RunLog.init(this) }
        supportRequestWindowFeature(Window.FEATURE_NO_TITLE)
        window.statusBarColor = Color.rgb(117, 117, 117)
        window.navigationBarColor = Color.rgb(127, 127, 127)

        rootLayout = FrameLayout(this)
        workspaceView = SketchWorkspaceView(this, this)
        rootLayout.addView(
            workspaceView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        inlineEditText = EditText(this).apply {
            visibility = View.GONE
            background = null
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_DONE
            setPadding(12, 0, 12, 0)

            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    if (!suppressWatcher && currentEditingField != InlineEditField.NONE) {
                        workspaceView.onInlineTextUpdatedLive(currentEditingField, s?.toString() ?: "")
                    }
                }
            })

            setOnEditorActionListener { _, actionId, event ->
                if (actionId == EditorInfo.IME_ACTION_DONE ||
                    actionId == EditorInfo.IME_ACTION_NEXT ||
                    (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER)
                ) {
                    workspaceView.closeInlineEditor()
                    true
                } else {
                    false
                }
            }
        }
        rootLayout.addView(inlineEditText, FrameLayout.LayoutParams(0, 0))

        setContentView(rootLayout)
        restoreLastSession()
        runCatching {
            recorder=FrameRecorder(window).also { it.start() }

        }.onFailure { RunLog.error("metrics",it) }
        runCatching { RunLog.launchChecks(this) }.onFailure { RunLog.error("selftest_setup",it) }
        // Ask for the fastest refresh mode at the current resolution, up to the T4x panel rate.
        // Android still controls power, thermal limits and the actual refresh rate.
        if (Build.VERSION.SDK_INT >= 30) runCatching {
            val panel = windowManager.defaultDisplay
            if (panel != null) {
                val active = panel.mode
                val hz = panel.supportedModes.filter {
                    it.physicalWidth == active.physicalWidth && it.physicalHeight == active.physicalHeight &&
                        it.refreshRate <= 121f
                }.maxOfOrNull { it.refreshRate } ?: 0f
                if(hz > 60.5f) window.attributes = window.attributes.apply { preferredRefreshRate=hz }
            }
        }.onFailure { RunLog.error("display_mode",it) }
        requestLegacyStoragePermissionsIfNeeded()
    }

    private var recorder:FrameRecorder?=null
    override fun onResume(){super.onResume();RunLog.visibility(true)}
    override fun onPause(){
        recorder?.snapshot()
        if(::workspaceView.isInitialized) SessionStore.saveAsync(workspaceView, force = false, waitMs = 1800L)
        RunLog.visibility(false)
        super.onPause()
    }
    override fun onStop(){
        if(::workspaceView.isInitialized) SessionStore.saveAsync(workspaceView, force = false, waitMs = 2000L)
        super.onStop()
    }
    override fun onDestroy(){recorder?.stop();super.onDestroy()}
    private fun restoreLastSession(){
        val ctx = applicationContext
        val view = workspaceView
        if (!SessionStore.hasSavedSession(ctx)) { SessionStore.restoreFinished = true; return }
        val known = view.modEngine.getInjectedModBrushes().mapNotNull { it.modParams["code"] }.toSet()
        val restored = SessionStore.load(ctx, known)
        if (restored != null) {
            view.project.releaseAll()
            view.project = restored.project
            view.brushAndColorModal.selectedSetIndex = restored.selectedSetIndex
            view.brushAndColorModal.selectedBrushIndex = restored.selectedBrushIndex
            view.brushAndColorModal.colorState.setFromColorInt(restored.brushColor, false)
            if (restored.colorHistory.isNotEmpty()) {
                view.brushAndColorModal.colorState.colorHistory.clear()
                view.brushAndColorModal.colorState.colorHistory.addAll(restored.colorHistory.take(9))
            }
            view.animExportDurationSec = restored.animDurationSec
            view.resetCanvasTransform()
            view.showBanner("Restored ${restored.project.name}")
        }
        SessionStore.restoreFinished = true
    }
    override fun onTrimMemory(level:Int) {
        super.onTrimMemory(level)
        RunLog.event("trimMemory level=$level")
        if(::workspaceView.isInitialized)workspaceView.dropRenderCaches()
    }
    internal fun snapshotFrames()=recorder?.snapshot()
    override fun onBeginInlineEdit(
        field: InlineEditField,
        bounds: RectF,
        initialText: String,
        numeric: Boolean,
        centered: Boolean,
        textSizePx: Float,
        textColor: Int,
        bgColor: Int
    ) {
        currentEditingField = field
        suppressWatcher = true

        val lp = FrameLayout.LayoutParams(
            bounds.width().roundToInt().coerceAtLeast(40),
            bounds.height().roundToInt().coerceAtLeast(30)
        ).apply {
            leftMargin = bounds.left.roundToInt()
            topMargin = bounds.top.roundToInt()
        }
        inlineEditText.layoutParams = lp
        inlineEditText.setBackgroundColor(Color.TRANSPARENT)
        inlineEditText.setTextColor(textColor)
        inlineEditText.setTextSize(TypedValue.COMPLEX_UNIT_PX, textSizePx)
        inlineEditText.gravity = if (centered) Gravity.CENTER else (Gravity.START or Gravity.CENTER_VERTICAL)
        inlineEditText.inputType = when {
            field == InlineEditField.ANIM_DURATION_BOX -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            numeric -> InputType.TYPE_CLASS_NUMBER
            else -> InputType.TYPE_CLASS_TEXT
        }
        inlineEditText.setText(initialText)
        inlineEditText.setSelection(inlineEditText.text.length)
        inlineEditText.visibility = View.VISIBLE
        inlineEditText.requestFocus()

        suppressWatcher = false

        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(inlineEditText, InputMethodManager.SHOW_IMPLICIT)
    }

    override fun onEndInlineEdit() {
        currentEditingField = InlineEditField.NONE
        inlineEditText.clearFocus()
        inlineEditText.visibility = View.GONE
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(inlineEditText.windowToken, 0)
    }

    private fun requestLegacyStoragePermissionsIfNeeded() {
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.READ_EXTERNAL_STORAGE),
                    REQ_STORAGE_PERM
                )
            }
        }
    }

    override fun onRequestImportImage()=showPicker(REQ_IMPORT_IMAGE)
    internal fun importLayer()=showPicker(REQ_IMPORT_LAYER)
    private fun showPicker(request:Int) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, request)
        } catch (err: Exception) {
            RunLog.error("picker",err)
            val fallback = Intent(Intent.ACTION_GET_CONTENT).apply {
                type = "*/*"
            }
            @Suppress("DEPRECATION")
            runCatching { startActivityForResult(Intent.createChooser(fallback, "Import image"), request) }
                .onFailure { RunLog.error("picker_fallback",it);workspaceView.showBanner("File picker unavailable") }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if ((requestCode == REQ_IMPORT_IMAGE || requestCode==REQ_IMPORT_LAYER) && resultCode == Activity.RESULT_OK) {
            val uri: Uri = data?.data ?: return
            val takeFlags = (data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
            if (takeFlags != 0) runCatching { contentResolver.takePersistableUriPermission(uri, takeFlags) }
            val view=workspaceView
            if(view.isSavingInProgress)return
            view.savingModalTitle="Importing…";view.savingModalSubtitle="Checking image"
            view.savingProgressFraction=-1f;view.isSavingInProgress=true;view.invalidate()
            val known=view.modEngine.getInjectedModBrushes().mapNotNull{it.modParams["code"]}.toSet()
            val at=RunLog.begin("import")
            Thread({
                val result=runCatching{
                    val name=queryFileName(uri).substringBeforeLast(".")
                    val loaded=ProjectReader.open(applicationContext,uri,known)
                    RunLog.event("import type=${loaded.status} ${loaded.bitmap.width}x${loaded.bitmap.height} tracks=${loaded.strokes.size}")
                    name to loaded
                }
                RunLog.end("import",at,result.exceptionOrNull())
                runOnUiThread {
                    view.isSavingInProgress=false;view.invalidate()
                    if(isFinishing || isDestroyed)result.getOrNull()?.second?.bitmap?.recycle()
                    else result.onSuccess{(name,data)->
                        if(requestCode==REQ_IMPORT_LAYER)view.studio.insertImage(data,name)
                        else {
                            val dispName = queryFileName(uri)
                            val mime = contentResolver.getType(uri) ?: ""
                            val looksTiff = data.isTiff || dispName.endsWith(".tif", true) || dispName.endsWith(".tiff", true) || mime.contains("tiff", true)
                            view.installImported(if (looksTiff) data.copy(isTiff = true) else data, name, uri.toString())
                        }
                    }
                        .onFailure{view.showBanner(if(it is OutOfMemoryError)"Insufficient memory to import" else "Invalid or unsupported image • see Preferences")}
                }
            },"ImageImport").start()
        }
    }

    private fun queryFileName(uri: Uri): String {
        var name = "Imported-Sketch"
        try {
            contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst()) {
                    name = cursor.getString(idx) ?: name
                }
            }
        } catch (_: Exception) {}
        return name
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (workspaceView.isSavingInProgress) return
        if (workspaceView.activeInlineField != InlineEditField.NONE) {
            workspaceView.closeInlineEditor()
            return
        }
        if (workspaceView.popupState != TopPopupState.NONE) {
            if ((workspaceView.popupState == TopPopupState.BRUSH_MENU || workspaceView.popupState == TopPopupState.COLOR_MENU) &&
                workspaceView.brushAndColorModal.subOverlay != BrushSubOverlay.NONE
            ) {
                workspaceView.brushAndColorModal.subOverlay = BrushSubOverlay.NONE
                workspaceView.invalidate()
                return
            }
            workspaceView.popupState = when (workspaceView.popupState) {
                TopPopupState.EDIT_PRESET -> TopPopupState.NEW_SKETCH
                TopPopupState.EXPORT_AS_MENU, TopPopupState.SHARE_AS_MENU -> TopPopupState.SHARE_EXPORT_MAIN
                TopPopupState.NEW_SKETCH, TopPopupState.SAVE_MENU,
                TopPopupState.SHARE_EXPORT_MAIN, TopPopupState.MOD_MENU -> TopPopupState.BUTTON1_MAIN
                TopPopupState.BUTTON1_MAIN, TopPopupState.BRUSH_MENU, TopPopupState.COLOR_MENU -> TopPopupState.NONE
                else -> TopPopupState.NONE
            }
            workspaceView.invalidate()
            return
        }
        if(workspaceView.fx.isActive){workspaceView.fx.closeAll(true);return}
        if(workspaceView.tools.transforming){workspaceView.tools.cancelTransform(true);return}
        if(workspaceView.tools.activeBar!=ActiveToolBar.NONE){workspaceView.tools.activeBar=ActiveToolBar.NONE;workspaceView.invalidate();return}
        if(workspaceView.studio.modalOpen){workspaceView.studio.modalOpen=false;workspaceView.invalidate();return}
        if(workspaceView.studio.open){workspaceView.studio.toggle();return}
        SessionStore.saveAsync(workspaceView, force = false, waitMs = 1500L)
        super.onBackPressed()
    }
}
