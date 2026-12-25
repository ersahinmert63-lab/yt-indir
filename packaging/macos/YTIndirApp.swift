import Cocoa
import WebKit
import Darwin

class AppDelegate: NSObject, NSApplicationDelegate, WKNavigationDelegate, WKUIDelegate {
    var window: NSWindow!
    var webView: WKWebView!
    var serverProcess: Process?
    var activePort: Int = 8765

    func isPortInUse(_ port: Int) -> Bool {
        let fd = socket(AF_INET, SOCK_STREAM, 0)
        if fd < 0 { return false }
        defer { close(fd) }
        var addr = sockaddr_in()
        addr.sin_family = sa_family_t(AF_INET)
        addr.sin_port = UInt16(port).bigEndian
        addr.sin_addr.s_addr = inet_addr("127.0.0.1")
        let result = withUnsafePointer(to: &addr) {
            $0.withMemoryRebound(to: sockaddr.self, capacity: 1) {
                connect(fd, $0, socklen_t(MemoryLayout<sockaddr_in>.size))
            }
        }
        return result == 0
    }

    func pickPort() -> Int {
        for p in 8765...8795 {
            if !isPortInUse(p) { return p }
        }
        return 8799
    }

    func startBackend() {
        let resURL = Bundle.main.resourceURL!
        let serverURL = resURL.appendingPathComponent("server/yt-indir-server")
        let binURL = resURL.appendingPathComponent("bin")
        let appSupport = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first!
        let dataURL = appSupport.appendingPathComponent("YT Indir")
        try? FileManager.default.createDirectory(at: dataURL, withIntermediateDirectories: true)

        activePort = pickPort()

        let proc = Process()
        proc.executableURL = serverURL
        proc.arguments = ["--no-browser", "--port", String(activePort)]

        var env = ProcessInfo.processInfo.environment
        env["YT_INDIR_BIN_DIR"] = binURL.path
        env["YT_INDIR_DATA_DIR"] = dataURL.path
        env["PYTHONUTF8"] = "1"
        let oldPath = env["PATH"] ?? "/usr/bin:/bin"
        env["PATH"] = "\(binURL.path):\(oldPath)"
        proc.environment = env

        let pipe = Pipe()
        proc.standardOutput = pipe
        proc.standardError = pipe

        do {
            try proc.run()
            serverProcess = proc
        } catch {
            NSLog("YT İndir sunucusu başlatılamadı: \(error)")
        }
    }

    func waitForServerThenLoad(attemptsLeft: Int) {
        let url = URL(string: "http://127.0.0.1:\(activePort)/api/health")!
        var req = URLRequest(url: url)
        req.timeoutInterval = 0.6

        URLSession.shared.dataTask(with: req) { [weak self] _, resp, _ in
            guard let self = self else { return }
            if let http = resp as? HTTPURLResponse, http.statusCode == 200 {
                DispatchQueue.main.async {
                    let appURL = URL(string: "http://127.0.0.1:\(self.activePort)/")!
                    self.webView.load(URLRequest(url: appURL))
                }
            } else if attemptsLeft > 0 {
                DispatchQueue.global().asyncAfter(deadline: .now() + 0.18) {
                    self.waitForServerThenLoad(attemptsLeft: attemptsLeft - 1)
                }
            } else {
                DispatchQueue.main.async {
                    let alert = NSAlert()
                    alert.messageText = "YT İndir Başlatılamadı"
                    alert.informativeText = "Yerel indirme motoru zamanında yanıt vermedi. Uygulamayı kapatıp tekrar deneyin."
                    alert.alertStyle = .critical
                    alert.runModal()
                }
            }
        }.resume()
    }

    func setupMenus() {
        let mainMenu = NSMenu()

        // App menu
        let appItem = NSMenuItem()
        let appMenu = NSMenu()
        appMenu.addItem(withTitle: "YT İndir Hakkında", action: #selector(NSApplication.orderFrontStandardAboutPanel(_:)), keyEquivalent: "")
        appMenu.addItem(NSMenuItem.separator())
        appMenu.addItem(withTitle: "YT İndir'i Gizle", action: #selector(NSApplication.hide(_:)), keyEquivalent: "h")
        appMenu.addItem(NSMenuItem.separator())
        appMenu.addItem(withTitle: "YT İndir'den Çık", action: #selector(NSApplication.terminate(_:)), keyEquivalent: "q")
        appItem.submenu = appMenu
        mainMenu.addItem(appItem)

        // Edit menu (essential for Cmd+C / Cmd+V URL pasting!)
        let editItem = NSMenuItem()
        let editMenu = NSMenu(title: "Düzenle")
        editMenu.addItem(withTitle: "Geri Al", action: Selector(("undo:")), keyEquivalent: "z")
        editMenu.addItem(withTitle: "Yinele", action: Selector(("redo:")), keyEquivalent: "Z")
        editMenu.addItem(NSMenuItem.separator())
        editMenu.addItem(withTitle: "Kes", action: #selector(NSText.cut(_:)), keyEquivalent: "x")
        editMenu.addItem(withTitle: "Kopyala", action: #selector(NSText.copy(_:)), keyEquivalent: "c")
        editMenu.addItem(withTitle: "Yapıştır", action: #selector(NSText.paste(_:)), keyEquivalent: "v")
        editMenu.addItem(withTitle: "Tümünü Seç", action: #selector(NSText.selectAll(_:)), keyEquivalent: "a")
        editItem.submenu = editMenu
        mainMenu.addItem(editItem)

        // View menu
        let viewItem = NSMenuItem()
        let viewMenu = NSMenu(title: "Görünüm")
        viewMenu.addItem(withTitle: "Yenile", action: #selector(reloadPage), keyEquivalent: "r")
        viewMenu.addItem(withTitle: "Tarayıcıda Aç", action: #selector(openInBrowser), keyEquivalent: "o")
        viewItem.submenu = viewMenu
        mainMenu.addItem(viewItem)

        NSApplication.shared.mainMenu = mainMenu
    }

    @objc func reloadPage() {
        webView?.reload()
    }

    @objc func openInBrowser() {
        if let url = URL(string: "http://127.0.0.1:\(activePort)/") {
            NSWorkspace.shared.open(url)
        }
    }

    func applicationDidFinishLaunching(_ notification: Notification) {
        setupMenus()
        startBackend()

        let frame = NSRect(x: 0, y: 0, width: 1160, height: 820)
        window = NSWindow(
            contentRect: frame,
            styleMask: [.titled, .closable, .miniaturizable, .resizable],
            backing: .buffered,
            defer: false
        )
        window.title = "YT İndir"
        window.minSize = NSSize(width: 760, height: 600)
        window.backgroundColor = NSColor(srgbRed: 0.035, green: 0.051, blue: 0.086, alpha: 1.0)
        window.center()

        let config = WKWebViewConfiguration()
        config.preferences.setValue(true, forKey: "developerExtrasEnabled")
        webView = WKWebView(frame: frame, configuration: config)
        webView.autoresizingMask = [.width, .height]
        webView.navigationDelegate = self
        webView.uiDelegate = self
        webView.setValue(false, forKey: "drawsBackground")

        let splashHTML = """
        <!doctype html>
        <html lang="tr"><head><meta charset="utf-8"><style>
        body{margin:0;height:100vh;display:flex;align-items:center;justify-content:center;flex-direction:column;
        background:#090d16;color:#f1f5f9;font-family:-apple-system,BlinkMacSystemFont,sans-serif;}
        .ring{width:38px;height:38px;border:3px solid rgba(251,113,133,.22);border-top-color:#f43f5e;
        border-radius:50%;animation:s .8s linear infinite;margin-bottom:16px;}
        @keyframes s{to{transform:rotate(360deg)}}
        p{font-size:14px;color:#94a3b8;margin:0;}
        </style></head><body><div class="ring"></div><p>YT İndir başlatılıyor...</p></body></html>
        """
        webView.loadHTMLString(splashHTML, baseURL: nil)

        window.contentView = webView
        window.makeKeyAndOrderFront(nil)
        NSApplication.shared.activate(ignoringOtherApps: true)

        waitForServerThenLoad(attemptsLeft: 55)
    }

    func webView(_ webView: WKWebView, decidePolicyFor navigationAction: WKNavigationAction, decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
        if let url = navigationAction.request.url,
           let host = url.host,
           host != "127.0.0.1" && host != "localhost",
           url.scheme == "http" || url.scheme == "https" {
            NSWorkspace.shared.open(url)
            decisionHandler(.cancel)
            return
        }
        decisionHandler(.allow)
    }

    func applicationShouldTerminateAfterLastWindowClosed(_ sender: NSApplication) -> Bool {
        return true
    }

    func applicationWillTerminate(_ notification: Notification) {
        if let proc = serverProcess, proc.isRunning {
            proc.terminate()
            proc.waitUntilExit()
        }
    }
}

let app = NSApplication.shared
let delegate = AppDelegate()
app.setActivationPolicy(.regular)
app.delegate = delegate
app.run()
