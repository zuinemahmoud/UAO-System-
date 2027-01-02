package com.example.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.ai.AiUiState
import com.example.core.autopilot.ContextualAutoEngine
import com.example.core.autopilot.ContextualAutoSuggestion
import com.example.core.cover.*
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.ModuleType
import com.example.core.runtime.UaoErrorLogStore
import com.example.core.security.PathSecurity
import com.example.core.storage.UaoStorageManager
import com.example.ui.components.ModuleInterconnectStrip
import com.example.ui.components.StudioModuleAction
import com.example.ui.components.StudioTopHeader
import com.example.ui.components.UaoAiAssistantCard
import com.example.ui.theme.NominalGreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Cover Studio V2 (Mission 3):
 * - SAF persistent Fonds & Stickers folders with <=256px alpha-preserving thumbnail cache
 * - 6 procedural vector Canvas patterns + palettes + full transform controls
 * - Multi-sticker layer composition, Undo/Redo history, Coherent Random, & Smart Cover
 * - Non-destructive JSON project save/load in UAO-DATA/PROJECTS/covers/ & atomic 1080px PNG export
 */
@Composable
fun CoverStudioScreen(
    track: AudioTrackItem?,
    analysis: AnalysisResult? = null,
    aiState: AiUiState = AiUiState.Idle,
    storage: UaoStorageManager,
    onBack: () -> Unit,
    onAskAi: (String) -> Unit = {},
    onClearAi: () -> Unit = {},
    onMessage: (String) -> Unit,
    defaultProfile: com.example.core.models.ArtistProfile? = null,
    onOpenNextModule: (ModuleType) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val bitmapLock = remember { Any() }
    val undoStack = remember { CoverUndoStack() }
    var autoSuggestion by remember(track?.id) { mutableStateOf<ContextualAutoSuggestion?>(null) }

    var project by remember(track?.id) {
        mutableStateOf(
            CoverProjectState(
                title = track?.displayName?.substringBeforeLast('.') ?: "My Track",
                artist = track?.artist?.ifBlank { defaultProfile?.artistName.orEmpty() }
                    ?: defaultProfile?.artistName.orEmpty(),
                subtitle = track?.album.orEmpty(),
                projectName = "Cover_${track?.displayName?.substringBeforeLast('.') ?: "Studio"}"
            )
        )
    }

    fun mutateProject(transform: (CoverProjectState) -> CoverProjectState) {
        undoStack.pushState(project)
        project = transform(project)
    }

    var sourceBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var stickerHiResBitmaps by remember { mutableStateOf<Map<String, Bitmap>>(emptyMap()) }
    var safBackgrounds by remember { mutableStateOf<List<CoverSafAssetEntry>>(emptyList()) }
    var safStickers by remember { mutableStateOf<List<CoverSafAssetEntry>>(emptyList()) }
    var thumbMap by remember { mutableStateOf<Map<String, Bitmap>>(emptyMap()) }
    var selectedStickerId by remember { mutableStateOf<String?>(null) }
    var showProjectsDialog by remember { mutableStateOf(false) }
    var savedProjects by remember { mutableStateOf<List<Pair<File, CoverProjectState>>>(emptyList()) }
    var lastExported by remember { mutableStateOf<File?>(null) }
    var exporting by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            safBackgrounds = CoverSafAssetCache.listAssetsInFolder(context, CoverFolderKind.BACKGROUNDS)
            safStickers = CoverSafAssetCache.listAssetsInFolder(context, CoverFolderKind.STICKERS)
            val loadedThumbs = mutableMapOf<String, Bitmap>()
            (safBackgrounds + safStickers).take(24).forEach { entry ->
                CoverSafAssetCache.loadThumbnail(context, storage, entry.uriString)?.let { bmp ->
                    loadedThumbs[entry.uriString] = bmp
                }
            }
            thumbMap = loadedThumbs
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            synchronized(bitmapLock) {
                sourceBitmap?.takeIf { !it.isRecycled }?.recycle()
                sourceBitmap = null
                previewBitmap?.takeIf { !it.isRecycled }?.recycle()
                previewBitmap = null
                stickerHiResBitmaps.values.forEach { if (!it.isRecycled) it.recycle() }
                stickerHiResBitmaps = emptyMap()
            }
        }
    }

    LaunchedEffect(project.backgroundUri) {
        val uriStr = project.backgroundUri
        if (uriStr.isBlank()) {
            synchronized(bitmapLock) {
                sourceBitmap?.takeIf { !it.isRecycled }?.recycle()
                sourceBitmap = null
            }
        } else {
            val bmp = withContext(Dispatchers.IO) {
                decodeSafeSampledExifBitmap(context, Uri.parse(uriStr), maxDimensionPx = 1600)
            }
            if (bmp != null) {
                synchronized(bitmapLock) {
                    val old = sourceBitmap
                    sourceBitmap = bmp
                    if (old != null && old !== bmp && !old.isRecycled) old.recycle()
                }
            }
        }
    }

    LaunchedEffect(project.stickers.map { it.uriString }.distinct()) {
        val neededUris = project.stickers.map { it.uriString }.distinct()
        val loaded = withContext(Dispatchers.IO) {
            neededUris.mapNotNull { u ->
                val uri = runCatching { Uri.parse(u) }.getOrNull() ?: return@mapNotNull null
                val bmp = CoverSafAssetCache.decodeSampledBitmapAlpha(context, uri, 512)
                if (bmp != null) u to bmp else null
            }.toMap()
        }
        synchronized(bitmapLock) {
            val old = stickerHiResBitmaps
            stickerHiResBitmaps = loaded
            old.forEach { (k, b) -> if (loaded[k] !== b && !b.isRecycled) b.recycle() }
        }
    }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            mutateProject { it.copy(backgroundUri = uri.toString(), panX = 0f, panY = 0f) }
            onMessage("Image de fond sélectionnée")
        }
    }

    val stickerPhotoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            val id = "st_${System.currentTimeMillis()}"
            mutateProject {
                it.copy(
                    stickers = it.stickers + CoverStickerLayer(
                        id = id,
                        label = uri.lastPathSegment?.substringAfterLast('/') ?: "Sticker",
                        uriString = uri.toString()
                    )
                )
            }
            selectedStickerId = id
        }
    }

    val safBackgroundTreePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            scope.launch {
                withContext(Dispatchers.IO) {
                    CoverSafAssetCache.saveFolderUri(context, CoverFolderKind.BACKGROUNDS, uri)
                    safBackgrounds = CoverSafAssetCache.listAssetsInFolder(context, CoverFolderKind.BACKGROUNDS)
                    val nextThumbs = thumbMap.toMutableMap()
                    safBackgrounds.take(16).forEach { e ->
                        CoverSafAssetCache.loadThumbnail(context, storage, e.uriString)?.let { nextThumbs[e.uriString] = it }
                    }
                    thumbMap = nextThumbs
                }
                onMessage("Dossier SAF Fonds lié (${safBackgrounds.size} image(s))")
            }
        }
    }

    val safStickerTreePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            scope.launch {
                withContext(Dispatchers.IO) {
                    CoverSafAssetCache.saveFolderUri(context, CoverFolderKind.STICKERS, uri)
                    safStickers = CoverSafAssetCache.listAssetsInFolder(context, CoverFolderKind.STICKERS)
                    val nextThumbs = thumbMap.toMutableMap()
                    safStickers.take(16).forEach { e ->
                        CoverSafAssetCache.loadThumbnail(context, storage, e.uriString)?.let { nextThumbs[e.uriString] = it }
                    }
                    thumbMap = nextThumbs
                }
                onMessage("Dossier SAF Stickers lié (${safStickers.size} sticker(s))")
            }
        }
    }

    LaunchedEffect(project, sourceBitmap, stickerHiResBitmaps) {
        val next = withContext(Dispatchers.Default) {
            synchronized(bitmapLock) {
                val src = sourceBitmap?.takeIf { !it.isRecycled }
                CoverPatternRenderer.renderFullProject(project, 512, src, stickerHiResBitmaps)
            }
        }
        val old = previewBitmap
        previewBitmap = next
        if (old != null && old !== next && !old.isRecycled) old.recycle()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(
            title = "25 · Cover Studio",
            subtitle = "FOND SAF · 6 MOTIFS · STICKERS · UNDO/REDO · PROJET JSON · EXPORT 1080PX",
            onBack = onBack,
            moduleActions = listOf(
                StudioModuleAction(
                    id = "cover_undo",
                    label = "Annuler Cover",
                    icon = Icons.AutoMirrored.Filled.Undo,
                    onClick = { project = undoStack.undo(project) },
                    enabled = undoStack.canUndo,
                    collapseOnClick = false,
                    testTag = "cover_undo_button"
                ),
                StudioModuleAction(
                    id = "cover_redo",
                    label = "Rétablir Cover",
                    icon = Icons.AutoMirrored.Filled.Redo,
                    onClick = { project = undoStack.redo(project) },
                    enabled = undoStack.canRedo,
                    collapseOnClick = false,
                    testTag = "cover_redo_button"
                )
            )
        )

        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 820.dp)
                    .padding(horizontal = 16.dp),
                contentPadding = PaddingValues(top = 10.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
            // Preview canvas
            item {
                val bmp = previewBitmap?.takeIf { !it.isRecycled }
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Cover art preview",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                    )
                }
            }

            // Primary creative toolbar (Random, Smart Cover, Save/Load Project, Export)
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { mutateProject { CoverPatternRenderer.generateCoherentRandom(it) } },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("cover_random_button")
                    ) {
                        Icon(Icons.Default.Casino, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Aléatoire", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                    }
                    FilledTonalButton(
                        onClick = {
                            mutateProject {
                                CoverPatternRenderer.suggestSmartCover(it, track, safBackgrounds, safStickers)
                            }
                            onMessage("Smart Cover appliqué (couches modifiables)")
                        },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("cover_smart_button")
                    ) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Smart Cover", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            item {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val f = withContext(Dispatchers.IO) { CoverProjectStore.saveProject(storage, project) }
                                onMessage("Projet sauvegardé : ${f.name}")
                            }
                        },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("cover_save_project_button")
                    ) {
                        Icon(Icons.Default.FolderCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Sauver JSON", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                    }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                savedProjects = withContext(Dispatchers.IO) { CoverProjectStore.listProjects(storage) }
                                showProjectsDialog = true
                            }
                        },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("cover_load_project_button")
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Projets", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                    }
                    Button(
                        onClick = {
                            if (exporting) return@Button
                            exporting = true
                            scope.launch {
                                try {
                                    val saved = withContext(Dispatchers.IO) {
                                        val hiRes = synchronized(bitmapLock) {
                                            val src = sourceBitmap?.takeIf { !it.isRecycled }
                                            CoverPatternRenderer.renderFullProject(project, 1080, src, stickerHiResBitmaps)
                                        }
                                        val out = storage.createUniqueOutputFile("cover_${PathSecurity.sanitizeBaseName(project.title)}.png")
                                        val tmp = storage.createTempFile("cover_tmp", "png")
                                        try {
                                            FileOutputStream(tmp).use { fos ->
                                                hiRes.compress(Bitmap.CompressFormat.PNG, 95, fos)
                                                fos.flush()
                                            }
                                            PathSecurity.atomicCommit(tmp, out, storage.dataRoot)
                                            out
                                        } finally {
                                            tmp.delete()
                                            if (!hiRes.isRecycled) hiRes.recycle()
                                        }
                                    }
                                    lastExported = saved
                                    onMessage("Exporté PNG 1080px → ${saved.name}")
                                } catch (e: Exception) {
                                    UaoErrorLogStore.log(context, "COVER_STUDIO", "Export PNG Cover échoué : ${e.message ?: "Erreur"}", e)
                                    onMessage("Échec export Cover : ${e.message ?: "Erreur"}")
                                } finally {
                                    exporting = false
                                }
                            }
                        },
                        enabled = !exporting,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("cover_export_png_button")
                    ) {
                        Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (exporting) "…" else "Export PNG", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            // SAF Fonds & Stickers folder pickers + Photo Picker
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("cover_pick_image_button")
                        ) {
                            Icon(Icons.Default.Image, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Photo Fond", maxLines = 1, style = MaterialTheme.typography.labelSmall)
                        }
                        OutlinedButton(
                            onClick = { safBackgroundTreePicker.launch(null) },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("cover_saf_fonds_button")
                        ) {
                            Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("SAF Fonds (${safBackgrounds.size})", maxLines = 1, style = MaterialTheme.typography.labelSmall)
                        }
                        OutlinedButton(
                            onClick = { safStickerTreePicker.launch(null) },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("cover_saf_stickers_button")
                        ) {
                            Icon(Icons.Default.Layers, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("SAF Stickers (${safStickers.size})", maxLines = 1, style = MaterialTheme.typography.labelSmall)
                        }
                    }

                    if (safBackgrounds.isNotEmpty()) {
                        Text("Fonds SAF (cache ≤256px) :", style = MaterialTheme.typography.labelSmall)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            item {
                                FilterChip(
                                    selected = project.backgroundUri.isBlank(),
                                    onClick = { mutateProject { it.copy(backgroundUri = "") } },
                                    label = { Text("Aucun fond") },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                )
                            }
                            items(safBackgrounds, key = { it.uriString }) { asset ->
                                val tBmp = thumbMap[asset.uriString]
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier
                                        .width(64.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .border(
                                            if (project.backgroundUri == asset.uriString) 2.dp else 1.dp,
                                            if (project.backgroundUri == asset.uriString) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                            RoundedCornerShape(8.dp)
                                        )
                                        .clickable { mutateProject { it.copy(backgroundUri = asset.uriString) } }
                                        .padding(4.dp)
                                ) {
                                    if (tBmp != null && !tBmp.isRecycled) {
                                        Image(
                                            bitmap = tBmp.asImageBitmap(),
                                            contentDescription = asset.displayName,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.size(48.dp).clip(RoundedCornerShape(6.dp))
                                        )
                                    } else {
                                        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                                            Icon(Icons.Default.Image, contentDescription = null)
                                        }
                                    }
                                    Text(asset.displayName, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }

            // 6 Procedural Patterns + Palettes
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("MOTIFS PROCÉDURAUX & PALETTES", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(CoverPatternType.entries, key = { it.name }) { pat ->
                            FilterChip(
                                selected = project.patternType == pat,
                                onClick = { mutateProject { it.copy(patternType = pat) } },
                                label = { Text(pat.label, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                        }
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(CoverProjectStore.curatedPalettes, key = { it.id }) { pal ->
                            FilterChip(
                                selected = project.primaryColorArgb == pal.primaryArgb && project.accentColorArgb == pal.accentArgb,
                                onClick = {
                                    mutateProject {
                                        it.copy(
                                            primaryColorArgb = pal.primaryArgb,
                                            secondaryColorArgb = pal.secondaryArgb,
                                            accentColorArgb = pal.accentArgb,
                                            textColorArgb = pal.textArgb
                                        )
                                    }
                                },
                                leadingIcon = {
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(ComposeColor(pal.accentArgb))
                                    )
                                },
                                label = { Text(pal.label, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                        }
                    }
                    Text("Opacité motif: ${(project.patternOpacity * 100).toInt()}% · Échelle: ${"%.2f".format(project.patternScale)}× · Rot: ${project.patternRotationDeg.toInt()}° · Tuiles: ${project.patternTileCount}", style = MaterialTheme.typography.labelSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Slider(value = project.patternOpacity, onValueChange = { project = project.copy(patternOpacity = it) }, valueRange = 0f..1f, modifier = Modifier.weight(1f))
                        Slider(value = project.patternScale, onValueChange = { project = project.copy(patternScale = it) }, valueRange = 0.5f..2.2f, modifier = Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Slider(value = project.patternRotationDeg, onValueChange = { project = project.copy(patternRotationDeg = it) }, valueRange = -180f..180f, modifier = Modifier.weight(1f))
                        Slider(value = project.patternTileCount.toFloat(), onValueChange = { project = project.copy(patternTileCount = it.toInt().coerceIn(2, 16)) }, valueRange = 2f..16f, modifier = Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Slider(value = project.patternOffsetX, onValueChange = { project = project.copy(patternOffsetX = it) }, valueRange = -0.6f..0.6f, modifier = Modifier.weight(1f))
                        Slider(value = project.patternOffsetY, onValueChange = { project = project.copy(patternOffsetY = it) }, valueRange = -0.6f..0.6f, modifier = Modifier.weight(1f))
                    }
                }
            }

            // Stickers layer manager
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("STICKERS / COUCHES (${project.stickers.size})", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        TextButton(onClick = {
                            stickerPhotoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Importer Sticker")
                        }
                    }
                    if (safStickers.isNotEmpty()) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(safStickers, key = { it.uriString }) { asset ->
                                val tBmp = thumbMap[asset.uriString]
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier
                                        .width(60.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                                        .clickable {
                                            val newId = "st_${System.currentTimeMillis()}"
                                            mutateProject {
                                                it.copy(
                                                    stickers = it.stickers + CoverStickerLayer(
                                                        id = newId,
                                                        label = asset.displayName,
                                                        uriString = asset.uriString
                                                    )
                                                )
                                            }
                                            selectedStickerId = newId
                                        }
                                        .padding(4.dp)
                                ) {
                                    if (tBmp != null && !tBmp.isRecycled) {
                                        Image(bitmap = tBmp.asImageBitmap(), contentDescription = asset.displayName, modifier = Modifier.size(44.dp))
                                    } else {
                                        Icon(Icons.Default.Star, contentDescription = null, modifier = Modifier.size(44.dp))
                                    }
                                    Text(asset.displayName, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                    project.stickers.forEach { st ->
                        val active = selectedStickerId == st.id
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .border(1.dp, if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                                .clickable { selectedStickerId = st.id }
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(st.label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            IconButton(onClick = {
                                mutateProject { cur -> cur.copy(stickers = cur.stickers.filterNot { it.id == st.id }) }
                                if (selectedStickerId == st.id) selectedStickerId = null
                            }) {
                                Icon(Icons.Default.DeleteOutline, contentDescription = "Supprimer sticker", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                    val activeSticker = project.stickers.firstOrNull { it.id == selectedStickerId } ?: project.stickers.lastOrNull()
                    if (activeSticker != null) {
                        Text(
                            "Sticker « ${activeSticker.label} » · Taille ${(activeSticker.scale * 100).toInt()}% · Rot ${activeSticker.rotationDeg.toInt()}° · Opacité ${(activeSticker.alpha * 100).toInt()}%",
                            style = MaterialTheme.typography.labelSmall
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Slider(
                                value = activeSticker.offsetX,
                                onValueChange = { v -> project = project.copy(stickers = project.stickers.map { if (it.id == activeSticker.id) it.copy(offsetX = v) else it }) },
                                valueRange = -0.5f..0.5f,
                                modifier = Modifier.weight(1f)
                            )
                            Slider(
                                value = activeSticker.offsetY,
                                onValueChange = { v -> project = project.copy(stickers = project.stickers.map { if (it.id == activeSticker.id) it.copy(offsetY = v) else it }) },
                                valueRange = -0.5f..0.5f,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Slider(
                                value = activeSticker.scale,
                                onValueChange = { v -> project = project.copy(stickers = project.stickers.map { if (it.id == activeSticker.id) it.copy(scale = v) else it }) },
                                valueRange = 0.1f..1.2f,
                                modifier = Modifier.weight(1f)
                            )
                            Slider(
                                value = activeSticker.rotationDeg,
                                onValueChange = { v -> project = project.copy(stickers = project.stickers.map { if (it.id == activeSticker.id) it.copy(rotationDeg = v) else it }) },
                                valueRange = -180f..180f,
                                modifier = Modifier.weight(1f)
                            )
                            Slider(
                                value = activeSticker.alpha,
                                onValueChange = { v -> project = project.copy(stickers = project.stickers.map { if (it.id == activeSticker.id) it.copy(alpha = v) else it }) },
                                valueRange = 0.1f..1f,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            item {
                ContextualAutoModuleCard(
                    moduleTitle = "Cover Studio IA",
                    suggestion = autoSuggestion,
                    onRunAuto = {
                        val (t, a, s) = ContextualAutoEngine.suggestCoverFields(
                            track, project.title, project.artist, defaultProfile
                        )
                        val styleSug = ContextualAutoEngine.suggestForCoverStyle(track, analysis)
                        autoSuggestion = styleSug
                        val pal = CoverProjectStore.curatedPalettes.firstOrNull { it.id == styleSug.coverSuggestedPaletteId }
                        mutateProject { cur ->
                            cur.copy(
                                title = t,
                                artist = a,
                                subtitle = s,
                                patternType = styleSug.coverSuggestedPattern ?: cur.patternType,
                                primaryColorArgb = pal?.primaryArgb ?: cur.primaryColorArgb,
                                secondaryColorArgb = pal?.secondaryArgb ?: cur.secondaryColorArgb,
                                accentColorArgb = pal?.accentArgb ?: cur.accentColorArgb,
                                textColorArgb = pal?.textArgb ?: cur.textColorArgb
                            )
                        }
                        onMessage(styleSug.title)
                    }
                )
            }

            item {
                UaoAiAssistantCard(
                    module = ModuleType.COVER_STUDIO,
                    aiState = aiState,
                    quickPrompts = listOf(
                        "Palette & style adaptés à l'ambiance",
                        "Texte & sous-titre percutants",
                        "Vérifier contraste et lisibilité 1080px"
                    ),
                    onAsk = onAskAi,
                    onClear = onClearAi
                )
            }

            // Typography + Zoom/Pan controls
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Zoom / Recadrage photo : ${"%.2f".format(project.zoom)}×", style = MaterialTheme.typography.labelSmall)
                    Slider(value = project.zoom, onValueChange = { project = project.copy(zoom = it) }, valueRange = 1.0f..2.5f)
                    if (sourceBitmap != null && project.zoom > 1.01f) {
                        Text("Pan X / Y", style = MaterialTheme.typography.labelSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Slider(value = project.panX, onValueChange = { project = project.copy(panX = it) }, valueRange = -1f..1f, modifier = Modifier.weight(1f))
                            Slider(value = project.panY, onValueChange = { project = project.copy(panY = it) }, valueRange = -1f..1f, modifier = Modifier.weight(1f))
                        }
                    }
                    OutlinedTextField(value = project.projectName, onValueChange = { project = project.copy(projectName = it) }, label = { Text("Nom du projet JSON") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = project.title, onValueChange = { project = project.copy(title = it) }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = project.artist, onValueChange = { project = project.copy(artist = it) }, label = { Text("Artist") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = project.subtitle, onValueChange = { project = project.copy(subtitle = it) }, label = { Text("Subtitle") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = project.signature, onValueChange = { project = project.copy(signature = it) }, label = { Text("Signature / Footer") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            }

            lastExported?.let { f ->
                item {
                    Text("Saved: UAO-DATA/OUTPUT/${f.name}", style = MaterialTheme.typography.bodySmall, color = NominalGreen)
                }
            }
            item {
                ModuleInterconnectStrip(
                    targets = listOf(
                        ModuleType.METADATA to "Tags (06)",
                        ModuleType.EXPORT to "Export (09)",
                        ModuleType.PROJECT_MANAGER to "Projets (22)",
                        ModuleType.AI_CREATIVE to "Centre IA (17)",
                        ModuleType.SOUNDCLOUD to "SoundCloud (19)"
                    ),
                    onOpenModule = onOpenNextModule
                )
            }
            }
        }
    }

    if (showProjectsDialog) {
        BackHandler { showProjectsDialog = false }
        AlertDialog(
            onDismissRequest = { showProjectsDialog = false },
            title = { Text("Projets Cover (${savedProjects.size})") },
            text = {
                if (savedProjects.isEmpty()) {
                    Text("Aucun projet JSON enregistré dans UAO-DATA/PROJECTS/covers/.", style = MaterialTheme.typography.bodySmall)
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 260.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(savedProjects, key = { it.first.absolutePath }) { (file, state) ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        mutateProject { state }
                                        showProjectsDialog = false
                                        onMessage("Projet chargé : ${file.name}")
                                    }
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text(state.projectName, style = MaterialTheme.typography.titleSmall)
                                    Text("${state.title} · ${state.patternType.label} · ${state.stickers.size} sticker(s)", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showProjectsDialog = false }) { Text("Fermer") } }
        )
    }
}

/**
 * Pure helper exposed for unit/Robolectric testing: computes power-of-2 `inSampleSize`
 * so the decoded bitmap never blows up RAM on low-RAM devices.
 */
internal fun computeSafeSampleSize(srcWidth: Int, srcHeight: Int, maxDimensionPx: Int): Int {
    if (srcWidth <= 0 || srcHeight <= 0 || maxDimensionPx <= 0) return 1
    var sample = 1
    var w = srcWidth
    var h = srcHeight
    while (maxOf(w, h) / 2 >= maxDimensionPx) {
        sample *= 2
        w /= 2
        h /= 2
    }
    return sample
}

private fun decodeSafeSampledExifBitmap(context: Context, uri: Uri, maxDimensionPx: Int): Bitmap? {
    return try {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val orientation = runCatching {
            resolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = computeSafeSampleSize(bounds.outWidth, bounds.outHeight, maxDimensionPx)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: return null

        applyExifOrientation(raw, orientation, context)
    } catch (oom: OutOfMemoryError) {
        UaoErrorLogStore.log(context, "COVER_STUDIO", "Mémoire insuffisante lors du décodage image Cover", oom)
        null
    } catch (e: Exception) {
        UaoErrorLogStore.log(context, "COVER_STUDIO", "Échec décodage image Cover : ${e.message ?: "Erreur"}", e)
        null
    }
}

private fun applyExifOrientation(bitmap: Bitmap, orientation: Int, context: Context? = null): Bitmap {
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.postRotate(90f); matrix.postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.postRotate(270f); matrix.postScale(-1f, 1f) }
        else -> return bitmap
    }
    return try {
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated !== bitmap && !bitmap.isRecycled) bitmap.recycle()
        rotated
    } catch (oom: OutOfMemoryError) {
        context?.let { UaoErrorLogStore.log(it, "COVER_STUDIO", "Mémoire insuffisante rotation EXIF Cover", oom) }
        bitmap
    }
}

internal fun renderCoverBitmap(
    source: Bitmap?,
    sizePx: Int,
    title: String,
    artist: String,
    subtitle: String,
    signature: String,
    zoom: Float,
    panX: Float = 0f,
    panY: Float = 0f
): Bitmap {
    val fallbackState = CoverProjectState(
        title = title,
        artist = artist,
        subtitle = subtitle,
        signature = signature,
        zoom = zoom,
        panX = panX,
        panY = panY
    )
    return CoverPatternRenderer.renderFullProject(fallbackState, sizePx, source, emptyMap())
}
