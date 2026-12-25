package com.mert.ytindir

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val historyStore = HistoryStore(application.applicationContext)
    private val _state = MutableStateFlow(UiState(savedItems = historyStore.load()))
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var activeProcessId: String? = null
    private var downloadJob: Job? = null

    init {
        initializeEngine()
    }

    private fun initializeEngine() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                DownloadEngine.init(getApplication())
                _state.update {
                    it.copy(
                        engineReady = true,
                        engineStatus = "Hazır",
                        errorMessage = null
                    )
                }
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        engineReady = false,
                        engineStatus = "Motor hatası",
                        errorMessage = "İndirme motoru başlatılamadı: ${e.message ?: "bilinmeyen hata"}"
                    )
                }
            }
        }
    }

    fun updateUrl(newUrl: String) {
        _state.update { it.copy(urlInput = newUrl, errorMessage = null) }
    }

    fun clearUrl() {
        _state.update { it.copy(urlInput = "", preview = null, errorMessage = null, infoBanner = null) }
    }

    fun selectFormat(format: DownloadFormat) {
        _state.update { it.copy(selectedFormat = format) }
    }

    fun selectQuality(quality: VideoQuality) {
        _state.update { it.copy(selectedQuality = quality) }
    }

    fun dismissBanner() {
        _state.update { it.copy(infoBanner = null, errorMessage = null) }
    }

    fun onSharedText(raw: String) {
        val url = extractFirstUrl(raw) ?: return
        _state.update { it.copy(urlInput = url, errorMessage = null, infoBanner = "Bağlantı paylaşımdan alındı.") }
        if (_state.value.engineReady && !_state.value.analyzing) {
            analyze()
        }
    }

    fun updateEngine() {
        val current = _state.value
        if (!current.engineReady || current.updatingEngine || current.isDownloading) return
        _state.update { it.copy(updatingEngine = true, errorMessage = null, infoBanner = "Motor güncelleniyor...") }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val msg = DownloadEngine.updateEngine(getApplication())
                _state.update { it.copy(updatingEngine = false, infoBanner = msg) }
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        updatingEngine = false,
                        errorMessage = "Güncelleme başarısız: ${e.message ?: "bağlantı hatası"}"
                    )
                }
            }
        }
    }

    fun analyze() {
        val url = extractFirstUrl(_state.value.urlInput.trim())
        if (url == null) {
            _state.update { it.copy(errorMessage = "Geçerli bir http/https video bağlantısı girin.") }
            return
        }
        if (!_state.value.engineReady) {
            _state.update { it.copy(errorMessage = "İndirme motoru henüz hazır değil, lütfen birkaç saniye bekleyin.") }
            return
        }
        if (_state.value.analyzing) return

        _state.update {
            it.copy(
                urlInput = url,
                analyzing = true,
                preview = null,
                errorMessage = null,
                infoBanner = null
            )
        }

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val info = DownloadEngine.analyzeUrl(url)
                _state.update { it.copy(analyzing = false, preview = info) }
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        analyzing = false,
                        errorMessage = "Bilgi alınamadı: ${e.message?.take(180) ?: "desteklenmeyen bağlantı"}"
                    )
                }
            }
        }
    }

    fun startDownload() {
        val current = _state.value
        if (current.isDownloading) return
        val url = extractFirstUrl(current.urlInput.trim())
        if (url == null) {
            _state.update { it.copy(errorMessage = "İndirmek için geçerli bir bağlantı girin.") }
            return
        }
        if (!current.engineReady) {
            _state.update { it.copy(errorMessage = "İndirme motoru henüz hazır değil.") }
            return
        }

        val procId = UUID.randomUUID().toString()
        activeProcessId = procId
        val titleHint = current.preview?.takeIf { it.url == url }?.title ?: ""

        _state.update {
            it.copy(
                urlInput = url,
                isDownloading = true,
                downloadProgress = 0f,
                downloadLine = "Bağlantı hazırlanıyor...",
                etaSeconds = -1L,
                errorMessage = null,
                infoBanner = null
            )
        }

        downloadJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val saved = DownloadEngine.downloadAndSave(
                    appContext = getApplication(),
                    url = url,
                    titleHint = titleHint,
                    format = current.selectedFormat,
                    quality = current.selectedQuality,
                    processId = procId
                ) { progress, eta, line ->
                    val clamped = (progress / 100f).coerceIn(0f, 1f)
                    _state.update {
                        it.copy(
                            downloadProgress = if (progress >= 0f) clamped else it.downloadProgress,
                            etaSeconds = eta,
                            downloadLine = line.trim().take(120)
                        )
                    }
                }
                val updatedList = listOf(saved) + _state.value.savedItems.take(39)
                historyStore.save(updatedList)
                _state.update {
                    it.copy(
                        isDownloading = false,
                        downloadProgress = 1f,
                        downloadLine = "",
                        etaSeconds = -1L,
                        savedItems = updatedList,
                        infoBanner = "Kaydedildi: İndirilenler / YT-Indir / ${saved.fileName}"
                    )
                }
            } catch (_: CancellationException) {
                _state.update {
                    it.copy(
                        isDownloading = false,
                        downloadProgress = 0f,
                        downloadLine = "",
                        etaSeconds = -1L,
                        infoBanner = "İndirme iptal edildi."
                    )
                }
            } catch (e: Exception) {
                val msg = e.message?.take(200) ?: "İndirme başarısız oldu."
                _state.update {
                    it.copy(
                        isDownloading = false,
                        downloadProgress = 0f,
                        downloadLine = "",
                        etaSeconds = -1L,
                        errorMessage = if (msg.contains("destroy", ignoreCase = true)) {
                            "İndirme iptal edildi."
                        } else {
                            msg
                        }
                    )
                }
            } finally {
                activeProcessId = null
            }
        }
    }

    fun cancelDownload() {
        val pid = activeProcessId
        if (pid != null) {
            viewModelScope.launch(Dispatchers.IO) {
                DownloadEngine.cancel(pid)
            }
        }
        downloadJob?.cancel()
        activeProcessId = null
        _state.update {
            it.copy(
                isDownloading = false,
                downloadProgress = 0f,
                downloadLine = "",
                etaSeconds = -1L,
                infoBanner = "İndirme iptal edildi."
            )
        }
    }

    fun removeHistoryItem(id: String) {
        val updated = _state.value.savedItems.filterNot { it.id == id }
        historyStore.save(updated)
        _state.update { it.copy(savedItems = updated) }
    }
}
