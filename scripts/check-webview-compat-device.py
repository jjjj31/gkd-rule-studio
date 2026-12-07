# -*- coding: utf-8 -*-
"""
Android WebView 74 兼容真机 / 模拟器验证入口（ADR-0003）。

用法：
  python -X utf8 scripts/check-webview-compat-device.py --preflight
  python -X utf8 scripts/check-webview-compat-device.py --install
  python -X utf8 scripts/check-webview-compat-device.py --serial emulator-5554 --out-dir .scratch/webview87

说明：
- `--preflight` 只检测本机 Android SDK emulator、已连接 adb 设备及当前 WebView 版本，不修改设备；
  缺少模拟器或在线设备时给出可执行的初始化命令。
- 正常模式要求至少 1 台在线设备或已启动的 Android 模拟器（建议 Android 11 / API 30 Google APIs
  镜像，或安装 Chromium 74+ WebView），依次完成：
  1. 读取 `dumpsys webviewupdate` 的当前 WebView 包名与主版本；
  2. 启动 `com.gkdrulebuilder.android/.MainActivity` 并连接 WebView DevTools；
  3. 检查首页、`设置` 页与 `主题外观` 抽屉是否无运行时异常且正常挂载，并保存三张实机截图。
"""
from __future__ import annotations

import argparse
import json
import os
import re
import socket
import subprocess
import sys
import time
import urllib.request
from pathlib import Path
from typing import Any

sys.stdout.reconfigure(encoding="utf-8")
sys.stderr.reconfigure(encoding="utf-8")

REPO_ROOT = Path(__file__).resolve().parents[1]
PACKAGE = "com.gkdrulebuilder.android"
ACTIVITY = f"{PACKAGE}/.MainActivity"
APK_PATH = REPO_ROOT / "android" / "app" / "build" / "outputs" / "apk" / "debug" / "app-debug.apk"
MIN_CHROMIUM_MAJOR = 74


def resolve_android_sdk() -> Path | None:
    local_props = REPO_ROOT / "android" / "local.properties"
    if local_props.exists():
        for line in local_props.read_text(encoding="utf-8", errors="ignore").splitlines():
            if line.startswith("sdk.dir="):
                raw = line[len("sdk.dir="):].strip().replace("\\:", ":").replace("\\\\", "\\")
                candidate = Path(raw)
                if candidate.exists():
                    return candidate
    for env_key in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        val = os.environ.get(env_key, "").strip()
        if val and Path(val).exists():
            return Path(val)
    fallback = Path.home() / "AppData" / "Local" / "Android" / "Sdk"
    return fallback if fallback.exists() else None


def find_exe(sdk: Path | None, rel_candidates: tuple[str, ...], fallback_name: str) -> str | None:
    if sdk is not None:
        for rel in rel_candidates:
            candidate = sdk / rel
            if candidate.exists():
                return str(candidate)
    return fallback_name if shutil_which(fallback_name) else None


def shutil_which(name: str) -> str | None:
    import shutil

    return shutil.which(name)


def run_cmd(cmd: list[str], timeout: float = 20) -> tuple[int, str, str]:
    proc = subprocess.run(
        cmd,
        cwd=REPO_ROOT,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        timeout=timeout,
        creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0),
    )
    return proc.returncode, proc.stdout.strip(), proc.stderr.strip()


def list_devices(adb_exe: str) -> list[dict[str, str]]:
    code, out, _ = run_cmd([adb_exe, "devices", "-l"])
    if code != 0:
        return []
    devices: list[dict[str, str]] = []
    for line in out.splitlines()[1:]:
        parts = line.strip().split()
        if len(parts) >= 2 and parts[1] == "device":
            devices.append({"serial": parts[0], "detail": " ".join(parts[2:])})
    return devices


def list_avds(emulator_exe: str | None) -> list[str]:
    if not emulator_exe:
        return []
    code, out, _ = run_cmd([emulator_exe, "-list-avds"])
    if code != 0:
        return []
    return [line.strip() for line in out.splitlines() if line.strip()]


def parse_webview_update(raw: str) -> dict[str, Any]:
    pkg_match = re.search(r"Current WebView package\s*\(name,\s*version\):\s*\(([^,)]+),\s*([^)]+)\)", raw)
    if not pkg_match:
        pkg_match = re.search(r"Current WebView package\s*\(([^,)]+),\s*([^)]+)\)", raw)
    if not pkg_match:
        pkg_match = re.search(r"Current WebView package:\s*([^\s(]+)\s*\(([^)]+)\)", raw)
    package_name = pkg_match.group(1).strip() if pkg_match else ""
    version_name = pkg_match.group(2).strip() if pkg_match else ""
    major_match = re.match(r"^(\d{1,4})\.", version_name)
    chromium_major = int(major_match.group(1)) if major_match else -1
    return {
        "packageName": package_name,
        "versionName": version_name,
        "chromiumMajor": chromium_major,
        "meetsMinimum": chromium_major >= MIN_CHROMIUM_MAJOR if chromium_major > 0 else None,
    }


def is_keyguard_locked(raw_policy: str) -> bool:
    """根据 `dumpsys window policy` 输出判断设备是否处于锁屏或息屏状态。"""
    if re.search(r"\b(?:mShowingLockscreen|isStatusBarKeyguard)\s*=\s*true\b", raw_policy, re.I):
        return True
    if re.search(r"(?im)^\s*showing\s*=\s*true\b", raw_policy):
        return True
    if re.search(r"\bscreenState\s*=\s*SCREEN_STATE_OFF\b", raw_policy):
        return True
    return False


def adb_cmd(adb_exe: str, serial: str, *args: str, timeout: float = 30) -> str:
    code, out, err = run_cmd([adb_exe, "-s", serial, *args], timeout=timeout)
    if code != 0:
        raise RuntimeError(f"adb -s {serial} {' '.join(args)} failed: {err or out}")
    return out


def adb_screencap(adb_exe: str, serial: str, dest: Path) -> None:
    proc = subprocess.run(
        [adb_exe, "-s", serial, "exec-out", "screencap", "-p"],
        cwd=REPO_ROOT,
        capture_output=True,
        timeout=20,
        creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0),
    )
    if proc.returncode != 0 or not proc.stdout.startswith(b"\x89PNG"):
        raise RuntimeError("screencap failed or returned non-PNG bytes")
    dest.parent.mkdir(parents=True, exist_ok=True)
    dest.write_bytes(proc.stdout)


def pick_free_port() -> int:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        s.bind(("127.0.0.1", 0))
        return int(s.getsockname()[1])


def cdp_eval(ws: Any, req_id: int, expression: str) -> Any:
    ws.send(
        json.dumps(
            {
                "id": req_id,
                "method": "Runtime.evaluate",
                "params": {"expression": expression, "returnByValue": True, "awaitPromise": True},
            }
        )
    )
    while True:
        msg = json.loads(ws.recv())
        if msg.get("id") == req_id:
            if "error" in msg:
                raise RuntimeError(f"CDP error: {msg['error']}")
            result = msg.get("result", {}).get("result", {})
            if "exceptionDetails" in msg.get("result", {}):
                raise RuntimeError(f"JS exception: {msg['result']['exceptionDetails']}")
            return result.get("value")


def print_emulator_setup_hint() -> None:
    print(
        "\n提示：未检测到可用 Android 模拟器或在线设备。可在具备图形/虚拟化环境执行：\n"
        '  sdkmanager "emulator" "system-images;android-30;google_apis;x86_64"\n'
        '  avdmanager create avd -n gkd-api30-wv74 -k "system-images;android-30;google_apis;x86_64"\n'
        "  emulator -avd gkd-api30-wv74 -no-snapshot-load\n"
        "设备/模拟器上线后重跑：\n"
        "  python -X utf8 scripts/check-webview-compat-device.py --install",
    )


def main() -> int:
    parser = argparse.ArgumentParser(description="Android WebView 74 兼容真机/模拟器验证")
    parser.add_argument("--preflight", action="store_true", help="仅检测 SDK/emulator/设备/WebView 版本")
    parser.add_argument("--serial", default="", help="指定 adb 设备序列号")
    parser.add_argument("--install", action="store_true", help="先覆盖安装本地 app-debug.apk")
    parser.add_argument(
        "--out-dir",
        default=".scratch/webview-device-check",
        help="截图与诊断报告输出目录（相对仓库根目录）",
    )
    args = parser.parse_args()

    sdk = resolve_android_sdk()
    adb_exe = find_exe(sdk, ("platform-tools/adb.exe", "platform-tools/adb"), "adb")
    emulator_exe = find_exe(sdk, ("emulator/emulator.exe", "emulator/emulator"), "emulator")

    devices = list_devices(adb_exe) if adb_exe else []
    avds = list_avds(emulator_exe)

    preflight_info: dict[str, Any] = {
        "sdkDir": str(sdk) if sdk else None,
        "adbAvailable": bool(adb_exe),
        "emulatorInstalled": bool(emulator_exe),
        "avds": avds,
        "devices": devices,
        "debugApkExists": APK_PATH.exists(),
    }

    if args.preflight:
        for dev in devices:
            try:
                raw_wv = adb_cmd(adb_exe or "adb", dev["serial"], "shell", "dumpsys", "webviewupdate")
                dev["webView"] = parse_webview_update(raw_wv)
            except Exception as exc:
                dev["webViewError"] = str(exc)
        print(json.dumps(preflight_info, ensure_ascii=False, indent=2))
        if not devices:
            print_emulator_setup_hint()
        return 0

    if not adb_exe:
        print("✗ 未找到 adb，请先安装 Android platform-tools。")
        return 1

    if not devices:
        print("✗ 当前无在线 Android 设备或模拟器。")
        print(json.dumps(preflight_info, ensure_ascii=False, indent=2))
        print_emulator_setup_hint()
        return 2

    serial = args.serial.strip() or devices[0]["serial"]
    out_dir = (REPO_ROOT / args.out_dir).resolve()
    out_dir.mkdir(parents=True, exist_ok=True)

    raw_wv = adb_cmd(adb_exe, serial, "shell", "dumpsys", "webviewupdate")
    wv_info = parse_webview_update(raw_wv)
    print(f"设备 {serial} WebView: {json.dumps(wv_info, ensure_ascii=False)}")

    raw_policy = adb_cmd(adb_exe, serial, "shell", "dumpsys", "window", "policy")
    if is_keyguard_locked(raw_policy):
        print("✗ 设备当前处于息屏或锁屏状态，请先解锁并保持亮屏后重跑（已拦截截图，避免保存黑屏/锁屏图片）。")
        return 3

    if args.install:
        if not APK_PATH.exists():
            print(f"✗ 未找到调试包: {APK_PATH}，请先运行 .\\scripts\\windows-pnpm.ps1 run package:full")
            return 1
        adb_cmd(adb_exe, serial, "install", "-r", str(APK_PATH), timeout=90)

    adb_cmd(adb_exe, serial, "shell", "am", "force-stop", PACKAGE)
    adb_cmd(adb_exe, serial, "shell", "am", "start", "-W", "-n", ACTIVITY)
    time.sleep(2.5)

    adb_screencap(adb_exe, serial, out_dir / "home.png")

    pid = adb_cmd(adb_exe, serial, "shell", "pidof", PACKAGE).splitlines()[0].strip()
    if not pid:
        print("✗ 应用进程未运行")
        return 1

    port = pick_free_port()
    try:
        import websocket  # type: ignore
    except ImportError:
        print("✗ 缺少 Python websocket-client 依赖（pip install websocket-client），已跳过 CDP 交互，仅完成启动截图。")
        return 1

    adb_cmd(adb_exe, serial, "forward", f"tcp:{port}", f"localabstract:webview_devtools_remote_{pid}")
    try:
        targets = json.loads(urllib.request.urlopen(f"http://127.0.0.1:{port}/json", timeout=5).read().decode("utf-8"))
        if not targets:
            raise RuntimeError("未发现 WebView DevTools 调试页面（确认设备未停留在低版本拦截对话框）")
        ws = websocket.create_connection(targets[0]["webSocketDebuggerUrl"], timeout=10, suppress_origin=True)
        try:
            mounted = cdp_eval(ws, 1, "Boolean(window.__GkdAppMounted)")
            fallback_shown = cdp_eval(ws, 2, "Boolean(document.getElementById('gkd-boot-fallback'))")
            ua = cdp_eval(ws, 3, "navigator.userAgent")
            cdp_eval(
                ws,
                4,
                "document.querySelectorAll('nav button').forEach(b => { if (b.textContent.includes('设置')) b.click(); });",
            )
            time.sleep(0.6)
            adb_screencap(adb_exe, serial, out_dir / "settings.png")
            cdp_eval(
                ws,
                5,
                "document.querySelectorAll('button').forEach(b => { if (b.textContent.includes('主题外观')) b.click(); });",
            )
            time.sleep(0.6)
            adb_screencap(adb_exe, serial, out_dir / "appearance.png")
            report = {
                "serial": serial,
                "webView": wv_info,
                "mounted": mounted,
                "fallbackShown": fallback_shown,
                "userAgent": ua,
                "screenshots": ["home.png", "settings.png", "appearance.png"],
            }
            (out_dir / "report.json").write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
            print(json.dumps(report, ensure_ascii=False, indent=2))
            return 0 if mounted and not fallback_shown else 1
        finally:
            ws.close()
    finally:
        run_cmd([adb_exe, "-s", serial, "forward", "--remove", f"tcp:{port}"])


if __name__ == "__main__":
    raise SystemExit(main())
