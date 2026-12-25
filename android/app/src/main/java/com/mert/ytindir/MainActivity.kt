package com.mert.ytindir

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

private val Obsidian = Color(0xFF090D16)
private val CardBg = Color(0xFF111827)
private val CardBorder = Color(0xFF1F2937)
private val AccentCoral = Color(0xFFF43F5E)
private val AccentCoralSoft = Color(0xFFFB7185)
private val EmeraldOk = Color(0xFF10B981)
private val TextPrimary = Color(0xFFF8FAFC)
private val TextMuted = Color(0xFF94A3B8)
private val CardShape = RoundedCornerShape(16.dp)

private val YtDarkColors = darkColorScheme(
    primary = AccentCoral,
    secondary = AccentCoralSoft,
    background = Obsidian,
    surface = CardBg,
    onPrimary = Color.White,
    onBackground = TextPrimary,
    onSurface = TextPrimary
)

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingIntent(intent)

        setContent {
            MaterialTheme(colorScheme = YtDarkColors) {
                val state by viewModel.state.collectAsState()
                YtIndirScreen(
                    state = state,
                    onUrlChange = viewModel::updateUrl,
                    onClearUrl = viewModel::clearUrl,
                    onSelectFormat = viewModel::selectFormat,
                    onSelectQuality = viewModel::selectQuality,
                    onAnalyze = viewModel::analyze,
                    onDownload = viewModel::startDownload,
                    onCancel = viewModel::cancelDownload,
                    onUpdateEngine = viewModel::updateEngine,
                    onDismissBanner = viewModel::dismissBanner,
                    onDeleteHistory = viewModel::removeHistoryItem
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val shared = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!shared.isNullOrBlank()) {
                viewModel.onSharedText(shared)
            }
        }
    }
}

@Composable
private fun YtIndirScreen(
    state: UiState,
    onUrlChange: (String) -> Unit,
    onClearUrl: () -> Unit,
    onSelectFormat: (DownloadFormat) -> Unit,
    onSelectQuality: (VideoQuality) -> Unit,
    onAnalyze: () -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onUpdateEngine: () -> Unit,
    onDismissBanner: () -> Unit,
    onDeleteHistory: (String) -> Unit
) {
    val context = LocalContext.current

    fun pasteFromClipboard(): Boolean {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clip: ClipData? = cm?.primaryClip
        val text = clip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
        if (text.isNotEmpty()) {
            onUrlChange(extractFirstUrl(text) ?: text)
            return true
        }
        Toast.makeText(context, "Pano boş", Toast.LENGTH_SHORT).show()
        return false
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Obsidian)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
        ) {
            // Üst Başlık Çubuğu
            TopHeaderBar(
                engineReady = state.engineReady,
                engineStatus = state.engineStatus,
                updating = state.updatingEngine,
                onUpdateEngine = onUpdateEngine
            )

            // Kaydırılabilir Ana İçerik
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // URL Giriş Kartı
                item {
                    UrlInputCard(
                        url = state.urlInput,
                        enabled = !state.isDownloading,
                        onUrlChange = onUrlChange,
                        onClear = onClearUrl,
                        onPaste = { pasteFromClipboard() }
                    )
                }

                // Hata / Bilgi Mesajı
                item {
                    AnimatedVisibility(visible = state.errorMessage != null || state.infoBanner != null) {
                        val isError = state.errorMessage != null
                        val msg = state.errorMessage ?: state.infoBanner.orEmpty()
                        StatusBanner(
                            message = msg,
                            isError = isError,
                            onDismiss = onDismissBanner
                        )
                    }
                }

                // Analiz Sürüyor Göstergesi
                item {
                    AnimatedVisibility(visible = state.analyzing) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = CardShape,
                            color = CardBg,
                            border = BorderStroke(1.dp, CardBorder)
                        ) {
                            Row(
                                modifier = Modifier.padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    color = AccentCoral,
                                    strokeWidth = 2.5.dp
                                )
                                Text(
                                    text = "Video bilgileri ve tahmini boyut alınıyor...",
                                    color = TextPrimary,
                                    fontSize = 14.sp
                                )
                            }
                        }
                    }
                }

                // Önizleme Kartı
                state.preview?.let { preview ->
                    item {
                        PreviewCard(
                            preview = preview,
                            selectedFormat = state.selectedFormat,
                            selectedQuality = state.selectedQuality
                        )
                    }
                }

                // Format ve Kalite Seçim Kartı
                item {
                    FormatCard(
                        selectedFormat = state.selectedFormat,
                        selectedQuality = state.selectedQuality,
                        preview = state.preview,
                        enabled = !state.isDownloading,
                        onSelectFormat = onSelectFormat,
                        onSelectQuality = onSelectQuality
                    )
                }

                // Aktif İndirme İlerleme Kartı
                item {
                    AnimatedVisibility(visible = state.isDownloading) {
                        ActiveDownloadCard(
                            progress = state.downloadProgress,
                            statusLine = state.downloadLine,
                            etaSeconds = state.etaSeconds
                        )
                    }
                }

                // Son İndirilenler Başlığı
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Son İndirilenler",
                            color = TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "İndirilenler / YT-Indir",
                            color = TextMuted,
                            fontSize = 12.sp
                        )
                    }
                }

                if (state.savedItems.isEmpty()) {
                    item {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = CardShape,
                            color = CardBg.copy(alpha = 0.7f),
                            border = BorderStroke(1.dp, CardBorder)
                        ) {
                            Text(
                                text = "Henüz indirilen dosya yok. YouTube, Instagram, X veya TikTok bağlantısını yapıştırıp İNDİR'e basabilir ya da doğrudan uygulamadan YT İndir'e paylaşabilirsin.",
                                color = TextMuted,
                                fontSize = 13.sp,
                                lineHeight = 19.sp,
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                    }
                } else {
                    items(state.savedItems, key = { it.id }) { item ->
                        SavedItemCard(
                            item = item,
                            onOpen = { openMediaUri(context, item) },
                            onShare = { shareMediaUri(context, item) },
                            onDelete = { onDeleteHistory(item.id) }
                        )
                    }
                }

                item { Spacer(modifier = Modifier.height(6.dp)) }
            }

            // Alt Sabit Aksiyon Çubuğu — Karşı Köşelerde (Sol Alt / Sağ Alt)
            BottomActionBar(
                urlBlank = state.urlInput.isBlank(),
                analyzing = state.analyzing,
                isDownloading = state.isDownloading,
                engineReady = state.engineReady,
                onLeftAction = {
                    if (state.urlInput.isBlank()) {
                        if (pasteFromClipboard()) onAnalyze()
                    } else {
                        onAnalyze()
                    }
                },
                onRightAction = {
                    if (state.isDownloading) onCancel() else onDownload()
                }
            )
        }
    }
}

@Composable
private fun TopHeaderBar(
    engineReady: Boolean,
    engineStatus: String,
    updating: Boolean,
    onUpdateEngine: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Brush.linearGradient(listOf(AccentCoral, AccentCoralSoft))),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.ArrowDownward,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(22.dp)
                )
            }
            Column {
                Text(
                    text = "YT İndir",
                    color = TextPrimary,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(if (engineReady) EmeraldOk else AccentCoralSoft)
                    )
                    Text(
                        text = engineStatus,
                        color = TextMuted,
                        fontSize = 12.sp
                    )
                }
            }
        }

        PressScaleChip(
            label = if (updating) "Güncelleniyor" else "Güncelle",
            selected = false,
            enabled = engineReady && !updating,
            leadingIcon = Icons.Rounded.Refresh,
            onClick = onUpdateEngine
        )
    }
}

@Composable
private fun UrlInputCard(
    url: String,
    enabled: Boolean,
    onUrlChange: (String) -> Unit,
    onClear: () -> Unit,
    onPaste: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = CardShape,
        color = CardBg,
        border = BorderStroke(1.dp, CardBorder)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Video veya Ses Bağlantısı",
                color = TextMuted,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
            OutlinedTextField(
                value = url,
                onValueChange = onUrlChange,
                enabled = enabled,
                singleLine = true,
                placeholder = {
                    Text(
                        text = "https://youtube.com/... veya Instagram / X / TikTok",
                        color = TextMuted.copy(alpha = 0.65f),
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                trailingIcon = {
                    val icon = if (url.isNotEmpty()) Icons.Rounded.Close else Icons.Rounded.ContentPaste
                    val desc = if (url.isNotEmpty()) "Temizle" else "Yapıştır"
                    val interaction = remember { MutableInteractionSource() }
                    val pressed by interaction.collectIsPressedAsState()
                    val scale by animateFloatAsState(
                        targetValue = if (pressed) 0.88f else 1f,
                        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                        label = "urlIconScale"
                    )
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .graphicsLayer { scaleX = scale; scaleY = scale }
                            .clip(CircleShape)
                            .clickable(
                                enabled = enabled,
                                interactionSource = interaction,
                                indication = null
                            ) { if (url.isNotEmpty()) onClear() else onPaste() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(icon, contentDescription = desc, tint = TextMuted)
                    }
                },
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = AccentCoral,
                    unfocusedBorderColor = CardBorder,
                    focusedContainerColor = Obsidian,
                    unfocusedContainerColor = Obsidian,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary,
                    cursorColor = AccentCoral
                ),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun StatusBanner(
    message: String,
    isError: Boolean,
    onDismiss: () -> Unit
) {
    val bg = if (isError) AccentCoral.copy(alpha = 0.14f) else EmeraldOk.copy(alpha = 0.14f)
    val border = if (isError) AccentCoral.copy(alpha = 0.45f) else EmeraldOk.copy(alpha = 0.45f)
    val fg = if (isError) Color(0xFFFECDD3) else Color(0xFFA7F3D0)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = CardShape,
        color = bg,
        border = BorderStroke(1.dp, border)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = message,
                color = fg,
                fontSize = 13.sp,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "Kapat",
                tint = fg,
                modifier = Modifier
                    .size(18.dp)
                    .clickable { onDismiss() }
            )
        }
    }
}

@Composable
private fun PreviewCard(
    preview: VideoPreviewInfo,
    selectedFormat: DownloadFormat,
    selectedQuality: VideoQuality
) {
    val key = estimateKey(selectedFormat, selectedQuality)
    val estBytes = preview.estimatedBytes[key] ?: preview.estimatedBytes[selectedFormat.id] ?: 0L

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = CardShape,
        color = CardBg,
        border = BorderStroke(1.dp, CardBorder)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AsyncImage(
                model = preview.thumbnailUrl,
                contentDescription = preview.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(width = 112.dp, height = 74.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Obsidian)
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = preview.title,
                    color = TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                val meta = listOfNotNull(
                    preview.uploader.takeIf { it.isNotBlank() },
                    preview.durationText.takeIf { it.isNotBlank() }
                ).joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Text(
                        text = meta,
                        color = TextMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(AccentCoral.copy(alpha = 0.16f))
                        .border(1.dp, AccentCoral.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = "Tahmini boyut: ${formatBytes(estBytes)}",
                        color = AccentCoralSoft,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }
}

@Composable
private fun FormatCard(
    selectedFormat: DownloadFormat,
    selectedQuality: VideoQuality,
    preview: VideoPreviewInfo?,
    enabled: Boolean,
    onSelectFormat: (DownloadFormat) -> Unit,
    onSelectQuality: (VideoQuality) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = CardShape,
        color = CardBg,
        border = BorderStroke(1.dp, CardBorder)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Format",
                color = TextMuted,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(DownloadFormat.entries) { fmt ->
                    PressScaleChip(
                        label = fmt.shortLabel,
                        selected = selectedFormat == fmt,
                        enabled = enabled,
                        onClick = { onSelectFormat(fmt) }
                    )
                }
            }
            Text(
                text = "${selectedFormat.description} · ${selectedFormat.compatBadge}",
                color = TextMuted,
                fontSize = 12.sp,
                lineHeight = 17.sp
            )

            AnimatedVisibility(visible = !selectedFormat.isAudio) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Kalite",
                        color = TextMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(VideoQuality.entries) { q ->
                            val bytes = preview?.estimatedBytes?.get(estimateKey(selectedFormat, q)) ?: 0L
                            val chipText = if (bytes > 0L) "${q.label} · ${formatBytes(bytes)}" else q.label
                            PressScaleChip(
                                label = chipText,
                                selected = selectedQuality == q,
                                enabled = enabled,
                                onClick = { onSelectQuality(q) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActiveDownloadCard(
    progress: Float,
    statusLine: String,
    etaSeconds: Long
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = CardShape,
        color = CardBg,
        border = BorderStroke(1.dp, AccentCoral.copy(alpha = 0.5f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "İndiriliyor · %${(progress * 100).toInt()}",
                    color = TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                val eta = formatEta(etaSeconds)
                if (eta.isNotEmpty()) {
                    Text(text = eta, color = AccentCoralSoft, fontSize = 12.sp)
                }
            }
            LinearProgressIndicator(
                progress = { progress },
                color = AccentCoral,
                trackColor = CardBorder,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(99.dp))
            )
            if (statusLine.isNotEmpty()) {
                Text(
                    text = statusLine,
                    color = TextMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun SavedItemCard(
    item: SavedMediaItem,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = CardShape,
        color = CardBg,
        border = BorderStroke(1.dp, CardBorder)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = item.title,
                    color = TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${item.formatLabel} · ${formatBytes(item.sizeBytes)}",
                    color = TextMuted,
                    fontSize = 12.sp
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PressScaleChip(
                        label = "Aç",
                        selected = true,
                        leadingIcon = Icons.Rounded.PlayArrow,
                        onClick = onOpen
                    )
                    PressScaleChip(
                        label = "Paylaş",
                        selected = false,
                        leadingIcon = Icons.Rounded.Share,
                        onClick = onShare
                    )
                }
                PressScaleChip(
                    label = "Sil",
                    selected = false,
                    leadingIcon = Icons.Rounded.DeleteOutline,
                    onClick = onDelete
                )
            }
        }
    }
}

@Composable
private fun BottomActionBar(
    urlBlank: Boolean,
    analyzing: Boolean,
    isDownloading: Boolean,
    engineReady: Boolean,
    onLeftAction: () -> Unit,
    onRightAction: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = Obsidian.copy(alpha = 0.96f),
        border = BorderStroke(1.dp, CardBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // SOL ALT: Yapıştır / Analiz Et
            val leftInteraction = remember { MutableInteractionSource() }
            val leftPressed by leftInteraction.collectIsPressedAsState()
            val leftScale by animateFloatAsState(
                targetValue = if (leftPressed) 0.94f else 1f,
                animationSpec = spring(stiffness = Spring.StiffnessMedium),
                label = "leftBtnScale"
            )
            OutlinedButton(
                onClick = onLeftAction,
                enabled = engineReady && !analyzing && !isDownloading,
                interactionSource = leftInteraction,
                shape = CardShape,
                border = BorderStroke(1.dp, CardBorder),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = CardBg,
                    contentColor = TextPrimary
                ),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
                modifier = Modifier.graphicsLayer { scaleX = leftScale; scaleY = leftScale }
            ) {
                Icon(
                    imageVector = if (urlBlank) Icons.Rounded.ContentPaste else Icons.Rounded.Search,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = when {
                        analyzing -> "BAKILIYOR"
                        urlBlank -> "YAPIŞTIR"
                        else -> "ANALİZ ET"
                    },
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp
                )
            }

            // SAĞ ALT: İndir / İptal
            val rightInteraction = remember { MutableInteractionSource() }
            val rightPressed by rightInteraction.collectIsPressedAsState()
            val rightScale by animateFloatAsState(
                targetValue = if (rightPressed) 0.94f else 1f,
                animationSpec = spring(stiffness = Spring.StiffnessMedium),
                label = "rightBtnScale"
            )
            Button(
                onClick = onRightAction,
                enabled = isDownloading || (engineReady && !analyzing),
                interactionSource = rightInteraction,
                shape = CardShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isDownloading) Color(0xFF991B1B) else AccentCoral,
                    contentColor = Color.White,
                    disabledContainerColor = CardBorder,
                    disabledContentColor = TextMuted
                ),
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp),
                modifier = Modifier.graphicsLayer { scaleX = rightScale; scaleY = rightScale }
            ) {
                Icon(
                    imageVector = if (isDownloading) Icons.Rounded.Close else Icons.Rounded.Download,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isDownloading) "İPTAL" else "İNDİR",
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )
            }
        }
    }
}

@Composable
private fun PressScaleChip(
    label: String,
    selected: Boolean,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.93f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "chipScale"
    )
    val bg = when {
        selected -> AccentCoral.copy(alpha = 0.22f)
        else -> Obsidian
    }
    val border = when {
        selected -> AccentCoral
        else -> CardBorder
    }
    val fg = when {
        !enabled -> TextMuted.copy(alpha = 0.5f)
        selected -> AccentCoralSoft
        else -> TextPrimary
    }

    Row(
        modifier = Modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(12.dp))
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(15.dp)
            )
        }
        Text(
            text = label,
            color = fg,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1
        )
    }
}

private fun openMediaUri(context: Context, item: SavedMediaItem) {
    try {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(item.uriString), item.mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
    } catch (_: Exception) {
        Toast.makeText(context, "Dosyayı açacak uygulama bulunamadı", Toast.LENGTH_SHORT).show()
    }
}

private fun shareMediaUri(context: Context, item: SavedMediaItem) {
    try {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = item.mimeType
            putExtra(Intent.EXTRA_STREAM, Uri.parse(item.uriString))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Medyayı Paylaş"))
    } catch (_: Exception) {
        Toast.makeText(context, "Paylaşılamadı", Toast.LENGTH_SHORT).show()
    }
}
