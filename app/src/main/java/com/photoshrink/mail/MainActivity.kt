package com.photoshrink.mail

import android.Manifest
import android.content.ClipData
import android.content.ContentValues
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.Patterns
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.textfield.TextInputEditText
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private data class PhotoItem(val uri: Uri, val name: String, val size: Long)

    private data class Preset(val maxEdge: Int, val quality: Int)

    private val presets = listOf(
        Preset(1280, 65),   // 작게
        Preset(1600, 78),   // 중간 (기본)
        Preset(2048, 88)    // 선명하게
    )

    private val photos = mutableListOf<PhotoItem>()
    private val compressedFiles = mutableListOf<File>()
    private val compressedSizes = mutableMapOf<Int, Long>()
    private val savedAddresses = mutableListOf<String>()

    private var presetIndex = 1
    private var jobGeneration = 0
    private var isCompressing = false
    private var pendingGallerySave = false

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var prefs: SharedPreferences

    private lateinit var btnPick: MaterialButton
    private lateinit var btnPickFile: MaterialButton
    private lateinit var tvPhotoSummary: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var photoList: LinearLayout
    private lateinit var rgPreset: RadioGroup
    private lateinit var tvResult: TextView
    private lateinit var btnCompress: MaterialButton
    private lateinit var etTo: TextInputEditText
    private lateinit var btnSaveAddress: MaterialButton
    private lateinit var tvAddressHint: TextView
    private lateinit var chipGroup: ChipGroup
    private lateinit var etSubject: TextInputEditText
    private lateinit var etBody: TextInputEditText
    private lateinit var btnGmail: MaterialButton
    private lateinit var btnOther: MaterialButton
    private lateinit var btnGallery: MaterialButton

    private val pickMedia =
        registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_PICK)) { uris ->
            if (uris.isNotEmpty()) addPhotos(uris)
        }

    private val pickDocuments =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) addPhotos(uris)
        }

    private val requestStoragePermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val shouldSave = pendingGallerySave
            pendingGallerySave = false
            if (shouldSave && granted) {
                doSaveToGallery()
            } else if (shouldSave) {
                toast("저장 권한이 없으면 갤러리에 저장할 수 없어요.")
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)

        btnPick = findViewById(R.id.btnPick)
        btnPickFile = findViewById(R.id.btnPickFile)
        tvPhotoSummary = findViewById(R.id.tvPhotoSummary)
        progressBar = findViewById(R.id.progressBar)
        photoList = findViewById(R.id.photoList)
        rgPreset = findViewById(R.id.rgPreset)
        tvResult = findViewById(R.id.tvResult)
        btnCompress = findViewById(R.id.btnCompress)
        etTo = findViewById(R.id.etTo)
        btnSaveAddress = findViewById(R.id.btnSaveAddress)
        tvAddressHint = findViewById(R.id.tvAddressHint)
        chipGroup = findViewById(R.id.chipGroup)
        etSubject = findViewById(R.id.etSubject)
        etBody = findViewById(R.id.etBody)
        btnGmail = findViewById(R.id.btnGmail)
        btnOther = findViewById(R.id.btnOther)
        btnGallery = findViewById(R.id.btnGallery)

        setupListeners()
        loadSavedSettings()
        updateButtons()
    }

    override fun onDestroy() {
        jobGeneration++
        executor.shutdownNow()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- listeners

    private fun setupListeners() {
        btnPick.setOnClickListener {
            try {
                pickMedia.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            } catch (_: Exception) {
                pickDocuments.launch(arrayOf("image/*"))
            }
        }

        btnPickFile.setOnClickListener {
            pickDocuments.launch(arrayOf("image/*"))
        }

        rgPreset.setOnCheckedChangeListener { _, checkedId ->
            presetIndex = when (checkedId) {
                R.id.rbSmall -> 0
                R.id.rbHigh -> 2
                else -> 1
            }
            if (photos.isNotEmpty()) compressAll()
        }

        btnCompress.setOnClickListener {
            if (photos.isEmpty()) {
                toast("먼저 사진을 선택해 주세요.")
            } else {
                compressAll()
            }
        }

        btnSaveAddress.setOnClickListener { saveCurrentAddress() }
        btnGmail.setOnClickListener { sendToGmail() }
        btnOther.setOnClickListener { sendToOtherApps() }
        btnGallery.setOnClickListener { saveToGallery() }
    }

    // ------------------------------------------------------------- saved state

    private fun loadSavedSettings() {
        etSubject.setText(prefs.getString(KEY_SUBJECT, ""))
        etBody.setText(prefs.getString(KEY_BODY, ""))

        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                saveDraft()
            }
        }
        etSubject.addTextChangedListener(watcher)
        etBody.addTextChangedListener(watcher)

        loadAddresses()
    }

    private fun saveDraft() {
        prefs.edit()
            .putString(KEY_SUBJECT, etSubject.text?.toString() ?: "")
            .putString(KEY_BODY, etBody.text?.toString() ?: "")
            .apply()
    }

    private fun loadAddresses() {
        savedAddresses.clear()
        val raw = prefs.getString(KEY_ADDRESSES, "[]") ?: "[]"
        try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val address = array.optString(i, "").trim()
                if (address.isNotEmpty()) savedAddresses.add(address)
            }
        } catch (_: Exception) {
            // 저장된 목록이 손상된 경우 빈 목록으로 시작
        }
        rebuildChips()
    }

    private fun persistAddresses() {
        val array = JSONArray()
        savedAddresses.forEach { array.put(it) }
        prefs.edit().putString(KEY_ADDRESSES, array.toString()).apply()
    }

    private fun rebuildChips() {
        chipGroup.removeAllViews()
        tvAddressHint.visibility = if (savedAddresses.isEmpty()) View.GONE else View.VISIBLE

        for (address in savedAddresses) {
            val chip = Chip(this).apply {
                text = address
                isCloseIconVisible = true
                setCloseIconResource(R.drawable.ic_close)
            }
            chip.setOnClickListener {
                etTo.setText(address)
                etTo.setSelection(etTo.text?.length ?: 0)
            }
            chip.setOnCloseIconClickListener {
                savedAddresses.remove(address)
                persistAddresses()
                rebuildChips()
            }
            chipGroup.addView(chip)
        }
    }

    private fun saveCurrentAddress() {
        val raw = etTo.text?.toString() ?: ""
        val parts = raw.split(',', ';', '\n', ' ')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        if (parts.isEmpty()) {
            toast("받는 사람 이메일 주소를 입력해 주세요.")
            return
        }

        val valid = parts.filter { Patterns.EMAIL_ADDRESS.matcher(it).matches() }
        if (valid.isEmpty()) {
            toast("이메일 주소 형식을 확인해 주세요.")
            return
        }

        for (address in valid.reversed()) {
            savedAddresses.removeAll { it.equals(address, ignoreCase = true) }
            savedAddresses.add(0, address)
        }
        while (savedAddresses.size > MAX_SAVED_ADDRESSES) {
            savedAddresses.removeAt(savedAddresses.size - 1)
        }

        persistAddresses()
        rebuildChips()

        etTo.setText(valid.joinToString(", "))
        etTo.setSelection(etTo.text?.length ?: 0)

        val skipped = parts.size - valid.size
        if (skipped > 0) {
            toast("주소 ${valid.size}개를 저장했어요. 형식이 맞지 않는 ${skipped}개는 건너뛰었어요.")
        } else {
            toast("주소 ${valid.size}개를 저장했어요.")
        }
    }

    // ------------------------------------------------------------------ photos

    private fun addPhotos(uris: List<Uri>) {
        var added = 0
        for (uri in uris) {
            if (photos.any { it.uri == uri }) continue

            var name = "사진"
            var size = 0L
            try {
                contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (nameIndex >= 0 && !cursor.isNull(nameIndex)) {
                            name = cursor.getString(nameIndex) ?: name
                        }
                        val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                            size = cursor.getLong(sizeIndex)
                        }
                    }
                }
            } catch (_: Exception) {
                // 이름·크기를 못 읽어도 사진 추가는 계속
            }

            photos.add(PhotoItem(uri, name, maxOf(0L, size)))
            added++
        }

        if (added == 0) {
            toast("이미 선택한 사진이에요.")
            return
        }

        compressedSizes.clear()
        renderPhotoList()
        compressAll()
    }

    private fun removePhoto(index: Int) {
        if (index !in photos.indices) return
        photos.removeAt(index)
        compressedSizes.clear()
        renderPhotoList()
        compressAll()
    }

    private fun renderPhotoList() {
        photoList.removeAllViews()
        tvPhotoSummary.text = if (photos.isEmpty()) {
            "선택한 사진 없음"
        } else {
            "선택한 사진 ${photos.size}장 · 원본 합계 ${formatSize(photos.sumOf { it.size })}"
        }

        for ((index, item) in photos.withIndex()) {
            photoList.addView(buildPhotoRow(index, item))
        }
    }

    private fun buildPhotoRow(index: Int, item: PhotoItem): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }

        val thumb = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(52), dp(52))
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(
                resolveThemeColor(com.google.android.material.R.attr.colorSurfaceVariant)
            )
        }
        row.addView(thumb)
        loadThumbnail(item.uri, thumb)

        val textBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            ).apply { marginStart = dp(12) }
        }

        val nameView = TextView(this).apply {
            text = item.name
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.MIDDLE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(resolveThemeColor(com.google.android.material.R.attr.colorOnSurface))
        }
        textBox.addView(nameView)

        val infoView = TextView(this).apply {
            text = buildRowInfo(item, compressedSizes[index])
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(
                resolveThemeColor(com.google.android.material.R.attr.colorOnSurfaceVariant)
            )
        }
        textBox.addView(infoView)
        row.addView(textBox)

        val removeButton = ImageButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            setImageResource(R.drawable.ic_close)
            contentDescription = "사진 삭제"
            imageTintList = ColorStateList.valueOf(
                resolveThemeColor(com.google.android.material.R.attr.colorOnSurfaceVariant)
            )
            val out = TypedValue()
            theme.resolveAttribute(
                android.R.attr.selectableItemBackgroundBorderless,
                out,
                true
            )
            setBackgroundResource(out.resourceId)
            setOnClickListener { removePhoto(index) }
        }
        row.addView(removeButton)

        return row
    }

    private fun buildRowInfo(item: PhotoItem, compressed: Long?): String {
        if (item.size <= 0L) {
            return if (compressed != null) "압축 후 ${formatSize(compressed)}" else "원본 크기 알 수 없음"
        }
        if (compressed == null) return "원본 ${formatSize(item.size)}"
        val percent = ((item.size - compressed) * 100.0 / item.size).roundToInt()
        return if (percent >= 0) {
            "원본 ${formatSize(item.size)} → ${formatSize(compressed)} ($percent% 절감)"
        } else {
            "원본 ${formatSize(item.size)} → ${formatSize(compressed)} (${-percent}% 증가)"
        }
    }

    private fun loadThumbnail(uri: Uri, imageView: ImageView) {
        val targetPx = dp(52)
        Thread {
            val bitmap = try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, bounds)
                }
                val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
                var sample = 1
                if (maxDim > 0) {
                    while (maxDim / (sample * 2) >= targetPx) sample *= 2
                }
                val options = BitmapFactory.Options().apply { inSampleSize = sample }
                contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, options)
                }
            } catch (_: Throwable) {
                null
            }
            if (bitmap != null) {
                runOnUiThread { imageView.setImageBitmap(bitmap) }
            }
        }.start()
    }

    // ------------------------------------------------------------- compression

    private fun compressAll() {
        jobGeneration++
        val generation = jobGeneration
        val outDir = File(cacheDir, OUT_DIR_NAME)

        if (photos.isEmpty()) {
            isCompressing = false
            compressedFiles.clear()
            compressedSizes.clear()
            outDir.listFiles()?.forEach { it.delete() }
            progressBar.visibility = View.GONE
            tvResult.text = "사진을 선택하면 자동으로 압축해요."
            renderPhotoList()
            updateButtons()
            return
        }

        val preset = presets[presetIndex]
        val items = photos.toList()

        isCompressing = true
        compressedFiles.clear()
        compressedSizes.clear()
        progressBar.max = items.size
        progressBar.progress = 0
        progressBar.visibility = View.VISIBLE
        tvResult.text = "사진 압축 중… (0/${items.size})"
        updateButtons()

        executor.execute {
            outDir.listFiles()?.forEach { it.delete() }
            outDir.mkdirs()

            val resultFiles = ArrayList<File>()
            val resultSizes = HashMap<Int, Long>()
            var originalTotal = 0L
            var compressedTotal = 0L
            var failed = 0

            for ((index, item) in items.withIndex()) {
                if (generation != jobGeneration) {
                    resultFiles.forEach { it.delete() }
                    return@execute
                }

                try {
                    val outFile = File(outDir, "photo_${generation}_${index}.jpg")
                    compressOne(item.uri, outFile, preset)
                    resultFiles.add(outFile)
                    resultSizes[index] = outFile.length()
                    originalTotal += item.size
                    compressedTotal += outFile.length()
                } catch (_: Throwable) {
                    failed++
                }

                val done = index + 1
                mainHandler.post {
                    if (generation == jobGeneration) {
                        progressBar.progress = done
                        tvResult.text = "사진 압축 중… ($done/${items.size})"
                    }
                }
            }

            mainHandler.post {
                if (generation != jobGeneration) return@post
                isCompressing = false
                compressedFiles.clear()
                compressedFiles.addAll(resultFiles)
                compressedSizes.clear()
                compressedSizes.putAll(resultSizes)
                progressBar.visibility = View.GONE
                renderPhotoList()
                showResult(originalTotal, compressedTotal, failed)
                updateButtons()
            }
        }
    }

    @Throws(IOException::class)
    private fun compressOne(uri: Uri, outFile: File, preset: Preset) {
        val resolver = contentResolver

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val boundsStream = resolver.openInputStream(uri) ?: throw IOException("사진을 열 수 없어요")
        boundsStream.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw IOException("이미지 형식이 아니에요")
        }

        val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (maxDim / (sample * 2) >= preset.maxEdge) {
            sample *= 2
        }

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        var bitmap = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOptions)
        } ?: throw IOException("사진을 읽지 못했어요")

        val orientation = try {
            resolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }

        // 긴 변을 프리셋 크기 이하로 맞춘다
        val width = bitmap.width
        val height = bitmap.height
        val longest = maxOf(width, height)
        if (longest > preset.maxEdge) {
            val scale = preset.maxEdge.toFloat() / longest
            val newWidth = maxOf(1, (width * scale).roundToInt())
            val newHeight = maxOf(1, (height * scale).roundToInt())
            val scaled = Bitmap.createScaledBitmap(bitmap, newWidth, newHeight, true)
            if (scaled != bitmap) {
                bitmap.recycle()
                bitmap = scaled
            }
        }

        // EXIF 회전·반전 보정
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                matrix.setRotate(180f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
        }
        if (!matrix.isIdentity) {
            val rotated = Bitmap.createBitmap(
                bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true
            )
            if (rotated != bitmap) {
                bitmap.recycle()
                bitmap = rotated
            }
        }

        FileOutputStream(outFile).use { output ->
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, preset.quality, output)) {
                bitmap.recycle()
                throw IOException("JPEG로 저장하지 못했어요")
            }
        }
        bitmap.recycle()
    }

    private fun showResult(originalTotal: Long, compressedTotal: Long, failed: Int) {
        val failNote = if (failed > 0) "\n${failed}장은 처리하지 못했어요." else ""
        if (originalTotal <= 0L) {
            tvResult.text = "압축 완료 · 압축 후 ${formatSize(compressedTotal)}$failNote"
            return
        }
        val saved = ((originalTotal - compressedTotal) * 100.0 / originalTotal).roundToInt()
        tvResult.text = if (saved >= 0) {
            "총 원본 ${formatSize(originalTotal)} → 압축 후 ${formatSize(compressedTotal)} ($saved% 절감)$failNote"
        } else {
            "총 원본 ${formatSize(originalTotal)} → 압축 후 ${formatSize(compressedTotal)} (${-saved}% 증가)$failNote"
        }
    }

    private fun updateButtons() {
        val ready = !isCompressing && compressedFiles.isNotEmpty()
        btnGmail.isEnabled = ready
        btnOther.isEnabled = ready
        btnGallery.isEnabled = ready
        btnCompress.isEnabled = !isCompressing && photos.isNotEmpty()
        btnPick.isEnabled = !isCompressing
        btnPickFile.isEnabled = !isCompressing
    }

    // ------------------------------------------------------------------ sending

    private fun ensureReady(): Boolean {
        if (isCompressing) {
            toast("사진을 압축하는 중이에요. 잠시만 기다려 주세요.")
            return false
        }
        if (compressedFiles.isEmpty() || compressedFiles.any { !it.exists() }) {
            toast("먼저 사진을 선택해 주세요.")
            return false
        }
        return true
    }

    private fun buildShareUris(): ArrayList<Uri> {
        val uris = ArrayList<Uri>()
        for (file in compressedFiles) {
            uris.add(FileProvider.getUriForFile(this, "$packageName.fileprovider", file))
        }
        return uris
    }

    private fun buildSendIntent(uris: ArrayList<Uri>): Intent {
        val recipients = (etTo.text?.toString() ?: "")
            .split(',', ';', '\n', ' ')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toTypedArray()

        return Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "image/jpeg"
            putExtra(Intent.EXTRA_EMAIL, recipients)
            putExtra(Intent.EXTRA_SUBJECT, etSubject.text?.toString() ?: "")
            putExtra(Intent.EXTRA_TEXT, etBody.text?.toString() ?: "")
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            clipData = ClipData.newUri(contentResolver, "사진", uris.first()).also { clip ->
                for (i in 1 until uris.size) {
                    clip.addItem(ClipData.Item(uris[i]))
                }
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun sendToGmail() {
        if (!ensureReady()) return
        val uris = buildShareUris()
        if (uris.isEmpty()) return

        val baseIntent = buildSendIntent(uris)
        val gmailIntent = Intent(baseIntent).apply { setPackage(GMAIL_PACKAGE) }
        val gmailAvailable = packageManager.resolveActivity(gmailIntent, 0) != null

        if (gmailAvailable) {
            try {
                startActivity(gmailIntent)
                return
            } catch (_: Exception) {
                // Gmail 실행에 실패하면 아래의 선택 창으로 대체
            }
        }

        try {
            startActivity(Intent.createChooser(baseIntent, "메일 앱 선택"))
        } catch (_: Exception) {
            toast("이 기기에서 메일 앱을 찾지 못했어요.")
        }
    }

    private fun sendToOtherApps() {
        if (!ensureReady()) return
        val uris = buildShareUris()
        if (uris.isEmpty()) return

        try {
            startActivity(Intent.createChooser(buildSendIntent(uris), "보낼 앱 선택"))
        } catch (_: Exception) {
            toast("보낼 수 있는 앱을 찾지 못했어요.")
        }
    }

    // ------------------------------------------------------------------ gallery

    private fun saveToGallery() {
        if (!ensureReady()) return

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
            != PackageManager.PERMISSION_GRANTED
        ) {
            pendingGallerySave = true
            requestStoragePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }

        doSaveToGallery()
    }

    private fun doSaveToGallery() {
        if (compressedFiles.isEmpty()) return
        val files = compressedFiles.toList()
        toast("갤러리에 저장 중…")

        executor.execute {
            var saved = 0
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            for ((index, file) in files.withIndex()) {
                try {
                    val values = ContentValues().apply {
                        put(
                            MediaStore.Images.Media.DISPLAY_NAME,
                            "PhotoShrinkMail_${stamp}_${index + 1}.jpg"
                        )
                        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            put(
                                MediaStore.Images.Media.RELATIVE_PATH,
                                Environment.DIRECTORY_PICTURES + "/PhotoShrinkMail"
                            )
                            put(MediaStore.Images.Media.IS_PENDING, 1)
                        }
                    }

                    val itemUri = contentResolver.insert(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        values
                    ) ?: continue

                    contentResolver.openOutputStream(itemUri)?.use { output ->
                        file.inputStream().use { input -> input.copyTo(output) }
                    }

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val done = ContentValues().apply {
                            put(MediaStore.Images.Media.IS_PENDING, 0)
                        }
                        contentResolver.update(itemUri, done, null, null)
                    }
                    saved++
                } catch (_: Exception) {
                    // 한 장 실패해도 나머지는 계속 저장
                }
            }

            val count = saved
            mainHandler.post {
                if (count > 0) {
                    toast("갤러리에 ${count}장을 저장했어요. (Pictures/PhotoShrinkMail)")
                } else {
                    toast("갤러리에 저장하지 못했어요.")
                }
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    private fun resolveThemeColor(attr: Int): Int {
        val value = TypedValue()
        theme.resolveAttribute(attr, value, true)
        return if (value.resourceId != 0) {
            ContextCompat.getColor(this, value.resourceId)
        } else {
            value.data
        }
    }

    private fun formatSize(bytes: Long): String {
        if (bytes < 1024) return "${bytes} B"
        val kb = bytes / 1024.0
        if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
        return String.format(Locale.US, "%.2f GB", mb / 1024.0)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val PREFS_NAME = "photo_shrink_mail_prefs"
        private const val KEY_ADDRESSES = "saved_addresses"
        private const val KEY_SUBJECT = "mail_subject"
        private const val KEY_BODY = "mail_body"
        private const val OUT_DIR_NAME = "compressed"
        private const val GMAIL_PACKAGE = "com.google.android.gm"
        private const val MAX_PICK = 30
        private const val MAX_SAVED_ADDRESSES = 20
    }
}
