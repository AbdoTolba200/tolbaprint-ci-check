package com.mtolba.printerhubpro.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mtolba.printerhubpro.printing.PrintFlowController
import com.mtolba.printerhubpro.printing.PreviewKind
import com.mtolba.printerhubpro.util.PrintDocumentHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

// Survives back-navigation so revisiting the preview does not re-render pages.
private object PreviewThumbCache {
    private const val MAX_BYTES = 32 * 1024 * 1024
    private val cache = object : LruCache<String, Bitmap>(MAX_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun get(key: String): Bitmap? = cache.get(key)
    fun put(key: String, bitmap: Bitmap) = cache.put(key, bitmap)
    fun key(uri: Uri, page: Int) = "$uri#$page"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PreviewScreen(
    sharedUris: List<Uri>,
    controller: PrintFlowController,
    onClearUris: () -> Unit,
    onNavigateNext: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val state = controller.state
    val preview = state.documentPreview
    val selection = state.pageSelection
    val primaryUri = sharedUris.firstOrNull()

    var pageThumbnails by remember(primaryUri) { mutableStateOf<Map<Int, ImageBitmap>>(emptyMap()) }
    var renderingThumbnails by remember(primaryUri) { mutableStateOf(false) }
    var imagePreview by remember(primaryUri) { mutableStateOf<ImageBitmap?>(null) }
    var loadingImage by remember(primaryUri) { mutableStateOf(false) }

    // Progressive page-thumbnail rendering: pages appear one by one, off the UI
    // thread, cancellable by leaving the screen or changing the document.
    LaunchedEffect(primaryUri, preview.kind, preview.totalPages) {
        if (primaryUri == null || preview.kind != PreviewKind.PDF_SINGLE) return@LaunchedEffect
        val total = preview.totalPages
        if (total <= 0) return@LaunchedEffect
        renderingThumbnails = true
        try {
            for (page in 1..total) {
                if (!isActive) break
                if (pageThumbnails.containsKey(page)) continue
                val key = PreviewThumbCache.key(primaryUri, page)
                val cached = PreviewThumbCache.get(key)
                val bitmap = cached ?: withContext(Dispatchers.IO) {
                    runCatching {
                        PrintDocumentHelper.renderPdfThumbnail(context, primaryUri, page, maxWidthPx = 160)
                    }.getOrNull()
                }?.also { PreviewThumbCache.put(key, it) }
                if (bitmap != null) {
                    pageThumbnails = pageThumbnails + (page to bitmap.asImageBitmap())
                }
            }
        } finally {
            renderingThumbnails = false
        }
    }

    LaunchedEffect(primaryUri, preview.kind) {
        if (primaryUri == null || preview.kind != PreviewKind.FILE_SUMMARY) return@LaunchedEffect
        val isImage = preview.fileNames.firstOrNull()?.let {
            it.lowercase().matches(Regex(".*\\.(png|jpg|jpeg|webp)$"))
        } == true || looksLikeImageUri(primaryUri)
        if (!isImage) return@LaunchedEffect
        loadingImage = true
        val bitmap = withContext(Dispatchers.IO) {
            runCatching { decodeSampledImage(context, primaryUri, 720) }.getOrNull()
        }
        imagePreview = bitmap?.asImageBitmap()
        loadingImage = false
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("معاينة الملف") },
                navigationIcon = {
                    IconButton(onClick = {
                        onClearUris()
                        onBack()
                    }) {
                        Icon(Icons.Rounded.ArrowBack, contentDescription = "رجوع")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 8.dp
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    FloatingActionButton(
                        onClick = onNavigateNext,
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ) {
                        Icon(Icons.Rounded.ArrowForward, contentDescription = "التالي")
                    }
                }
            }
        }
    ) { padding ->
        when {
            preview.loading -> Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                CircularProgressIndicator()
                Spacer(modifier = Modifier.height(16.dp))
                Text(preview.message, style = MaterialTheme.typography.bodyMedium)
            }

            primaryUri == null || preview.kind == PreviewKind.NONE -> Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text("لا يوجد ملف محدد.", style = MaterialTheme.typography.titleMedium)
            }

            preview.kind == PreviewKind.PDF_SINGLE -> Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            preview.fileNames.firstOrNull() ?: "مستند",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "${preview.totalPages} صفحة — محددة ${selection.selectedPages.size}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (renderingThumbnails) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = controller::selectAllPages) {
                        Text("تحديد الكل")
                    }
                    OutlinedButton(onClick = controller::clearPageSelection) {
                        Text("إلغاء الكل")
                    }
                }

                OutlinedTextField(
                    value = selection.pageRangeText,
                    onValueChange = controller::setPageRange,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("نطاق الصفحات (مثال: 1-3,5)") },
                    isError = selection.error != null,
                    supportingText = selection.error?.let { { Text(it) } }
                )

                selection.error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }

                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().weight(1f)
                ) {
                    items((1..preview.totalPages).toList()) { page ->
                        val selected = page in selection.selectedPages
                        val thumbnail = pageThumbnails[page]
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.clickable { controller.togglePage(page) }
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1f / 1.414f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .border(
                                        width = if (selected) 2.dp else 1.dp,
                                        color = if (selected) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.outlineVariant,
                                        shape = RoundedCornerShape(8.dp)
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                if (thumbnail != null) {
                                    Image(
                                        bitmap = thumbnail,
                                        contentDescription = "صفحة $page",
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Fit
                                    )
                                    if (selected) {
                                        Icon(
                                            Icons.Rounded.CheckCircle,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(20.dp)
                                        )
                                    }
                                } else {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp
                                    )
                                }
                            }
                            Text(
                                "$page",
                                fontSize = 11.sp,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                Text(
                    "الصفحات المحددة هنا هي نفسها التي ستُرسل للطابعة.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            else -> Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                val isImageView = imagePreview != null
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    val shown = imagePreview
                    if (shown != null) {
                        Image(
                            bitmap = shown,
                            contentDescription = "معاينة الصورة",
                            modifier = Modifier.fillMaxWidth(),
                            contentScale = ContentScale.FillWidth
                        )
                    } else {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                            modifier = Modifier.padding(24.dp)
                        ) {
                            if (loadingImage) {
                                CircularProgressIndicator()
                            } else {
                                Icon(
                                    imageVector = if (isImageView) Icons.Rounded.Image else Icons.Rounded.Description,
                                    contentDescription = null,
                                    modifier = Modifier.size(80.dp),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                preview.fileNames.forEach { name ->
                    Text(
                        text = name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = preview.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                if (preview.kind == PreviewKind.UNSUPPORTED) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Icon(
                        Icons.Rounded.Refresh,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.outline
                    )
                }
            }
        }
    }
}

private fun looksLikeImageUri(uri: Uri): Boolean {
    val text = uri.toString().lowercase()
    return text.contains("image") || text.endsWith(".jpg") || text.endsWith(".jpeg") || text.endsWith(".png") || text.endsWith(".webp")
}

private fun decodeSampledImage(context: Context, uri: Uri, targetWidthPx: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= targetWidthPx) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    return context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, options)
    }
}
