#!/usr/bin/env python3
"""Windows GUI başlatıcı: konsol açmadan yerel sunucuyu çalıştırır ve tarayıcıyı açar."""
import ctypes
import socket
import threading
import time
import webbrowser
from http.server import ThreadingHTTPServer

import yt_gui


def _msgbox(title, text, flags=0x40):
    try:
        ctypes.windll.user32.MessageBoxW(0, text, title, flags)
    except Exception:
        pass


def main():
    # Tek-örnek kontrolü (mevcut 8765 portu dinleniyorsa sadece tarayıcı aç)
    port = yt_gui.PORT
    with socket.socket() as s:
        if s.connect_ex(("127.0.0.1", port)) == 0:
            webbrowser.open(f"http://127.0.0.1:{port}")
            return

    server = ThreadingHTTPServer(("127.0.0.1", port), yt_gui.Handler)
    url = f"http://127.0.0.1:{port}"
    threading.Thread(target=lambda: (time.sleep(0.5), webbrowser.open(url)), daemon=True).start()
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()


if __name__ == "__main__":
    main()
