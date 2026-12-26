# yt-indir

**yt-indir**, **macOS**, **Windows** ve **Android** için kurulabilir arayüzlü, `yt-dlp` tabanlı video ve ses indirme aracıdır.

## Platformlar ve Bileşenler

| Platform | Konum | Açıklama |
| :--- | :--- | :--- |
| **Masaüstü Web Arayüzü (Python)** | `yt_gui.py`, `static/` | Yerel web arayüzü (port `8765`), `yt-dlp` ile video/ses indirme ve isteğe bağlı `adb` aktarımı |
| **macOS Uygulaması** | `packaging/macos/YTIndirApp.swift`, `Başlat.command` | Swift başlatıcı ve `.icns` uygulama simgesiyle kolay kullanım |
| **Windows Uygulaması** | `packaging/windows/`, `.github/workflows/build-windows.yml` | Python başlatıcı, Inno Setup kurulum betiği (`yt_indir.iss`) ve GitHub Actions derlemesi |
| **Android Uygulaması** | `android/`, `.github/workflows/build-android.yml` | Kotlin tabanlı mobil indirici ve GitHub Actions debug APK derlemesi |

## Hızlı Başlangıç

### Python Web Arayüzü (macOS / Linux / Windows)
```bash
# yt-dlp kurulu olduğundan emin olun, ardından:
python3 yt_gui.py
```
Varsayılan indirme klasörü: `~/Downloads` (macOS/Linux). macOS üzerinde `Başlat.command` dosyasına çift tıklayarak da başlatabilirsiniz.

### Android
```bash
cd android
./gradlew assembleDebug
```
GitHub Actions üzerindeki **Build Android APK** ve **Build Windows** iş akışlarıyla güncel çıktılar otomatik derlenir.

## Öneri ve Katkı

- Yeni fikir ve sorular için **Discussions** sekmesini kullanın.
- Özellik önerisi veya hata bildirimi için **Issues** sekmesindeki şablonları doldurun.
- Kod katkısı için `CONTRIBUTING.md` rehberine göz atın.

## Lisans

Bu proje [MIT License](LICENSE) ile lisanslanmıştır.
