# -*- coding: utf-8 -*-
import importlib.util
import json
import sys
import threading
import unittest
import urllib.request
from http.server import ThreadingHTTPServer
from pathlib import Path

SCRIPTS_DIR = Path(__file__).resolve().parent


def load_module(name: str, filename: str):
    spec = importlib.util.spec_from_file_location(name, SCRIPTS_DIR / filename)
    assert spec and spec.loader
    mod = importlib.util.module_from_spec(spec)
    sys.modules[name] = mod
    spec.loader.exec_module(mod)
    return mod


device_check = load_module("check_webview_compat_device", "check-webview-compat-device.py")
preview_ui = load_module("preview_ui", "preview-ui.py")


class CheckWebviewCompatDeviceTests(unittest.TestCase):
    def test_parse_webview_update_name_version_tuple(self):
        raw = "Current WebView package (name, version): (com.google.android.webview, 158.0.8127.92)"
        info = device_check.parse_webview_update(raw)
        self.assertEqual(info["packageName"], "com.google.android.webview")
        self.assertEqual(info["versionName"], "158.0.8127.92")
        self.assertEqual(info["chromiumMajor"], 158)
        self.assertTrue(info["meetsMinimum"])

    def test_parse_webview_update_minimum_and_legacy_formats(self):
        raw_legacy = "Current WebView package (com.android.webview, 74.0.3729.185)"
        info = device_check.parse_webview_update(raw_legacy)
        self.assertEqual(info["chromiumMajor"], 74)
        self.assertTrue(info["meetsMinimum"])

        raw_below = "Current WebView package: com.google.android.webview (73.0.3683.90)"
        info_below = device_check.parse_webview_update(raw_below)
        self.assertEqual(info_below["chromiumMajor"], 73)
        self.assertFalse(info_below["meetsMinimum"])

        missing = device_check.parse_webview_update("Preferred WebView package")
        self.assertEqual(missing["chromiumMajor"], -1)
        self.assertIsNone(missing["meetsMinimum"])

    def test_is_keyguard_locked_variants(self):
        unlocked = """
        mAwake=true screenState=SCREEN_STATE_ON
        KeyguardServiceDelegate
          showing=false
          mShowingLockscreen=false
        """
        self.assertFalse(device_check.is_keyguard_locked(unlocked))
        self.assertTrue(device_check.is_keyguard_locked("  mShowingLockscreen=true\n  showing=false"))
        self.assertTrue(device_check.is_keyguard_locked("KeyguardServiceDelegate\n  showing=true"))
        self.assertTrue(device_check.is_keyguard_locked("  screenState=SCREEN_STATE_OFF"))


class PreviewUiAiRoutesTests(unittest.TestCase):
    def test_preview_ai_models_and_chat_completions(self):
        server = ThreadingHTTPServer(("127.0.0.1", 0), preview_ui.FixtureHandler)
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            port = server.server_address[1]
            with urllib.request.urlopen(f"http://127.0.0.1:{port}/v1/models", timeout=3) as resp:
                self.assertEqual(resp.status, 200)
                self.assertEqual(resp.headers.get("access-control-allow-headers"), "*")
                payload = json.loads(resp.read().decode("utf-8"))
                self.assertGreaterEqual(len(payload.get("data", [])), 5)

            req = urllib.request.Request(
                f"http://127.0.0.1:{port}/v1/chat/completions",
                data=json.dumps({"model": "deepseek-chat", "messages": [{"role": "user", "content": "hi"}]}).encode("utf-8"),
                headers={"content-type": "application/json", "authorization": "Bearer demo"},
                method="POST",
            )
            with urllib.request.urlopen(req, timeout=3) as resp:
                self.assertEqual(resp.status, 200)
                body = json.loads(resp.read().decode("utf-8"))
                self.assertEqual(body["model"], "deepseek-chat")
                self.assertEqual(body["choices"][0]["message"]["content"], "ok")
        finally:
            server.shutdown()
            server.server_close()


if __name__ == "__main__":
    unittest.main()
