# -*- coding: utf-8 -*-
"""
多尺寸移动端布局回归体检脚本（Playwright + Edge/Chromium，is_mobile=True）：
覆盖 280 / 300 / 320 / 360 / 412 / 480 六档真实手机逻辑宽度（含大号显示缩放窄屏）× 标准/大号两档字号，
使用含长包名、长 Activity 类名、长 resource-id 与活跃测试记录的模拟 GKD 1.13.4 服务，
确定性断言：
1. 任意页面与抽屉下 layout viewport（window.innerWidth）和文档宽度绝不突破屏幕宽度（防止移动端横滑/抽屉变胖）；
2. 任意非横向滚动元素绝不超出屏幕左右边界；
3. 内嵌测试列表与候选抽屉列表绝不发生异常纵向塌陷截断（如 height=20px）；
4. 设置页等关键可见文本元素（如「主题外观」值、行标题、字号按钮）宽度必须 > 0，且不得被挤压或截断成只剩省略号。

用法：
  python -X utf8 scripts/check-android-layout.py
  python -X utf8 scripts/check-android-layout.py --only settings
  python -X utf8 scripts/check-android-layout.py --widths 280,360 --fonts large --only settings,home
  python -X utf8 scripts/check-android-layout.py --dir android/app/src/main/assets
"""
import argparse
import functools
import http.server
import io
import json
import socketserver
import sys
import threading
from pathlib import Path
from PIL import Image, ImageDraw
from playwright.sync_api import sync_playwright

sys.stdout.reconfigure(encoding="utf-8")
sys.stderr.reconfigure(encoding="utf-8")

REPO_ROOT = Path(__file__).resolve().parents[1]

VIEWPORT_HEIGHTS = {
    280: 640,
    300: 640,
    320: 640,
    360: 794,
    390: 844,
    412: 915,
    480: 960,
}


def make_mock_png() -> bytes:
    im = Image.new("RGB", (540, 1170), (255, 255, 255))
    d = ImageDraw.Draw(im)
    d.rounded_rectangle((360, 82, 514, 144), radius=26, fill=(24, 30, 42))
    d.rounded_rectangle((32, 176, 508, 620), radius=28, fill=(255, 241, 224), outline=(251, 191, 128), width=3)
    buf = io.BytesIO()
    im.save(buf, format="PNG")
    return buf.getvalue()


MOCK_PNG = make_mock_png()

SNAPSHOTS = [
    {
        "id": 1764680100000,
        "appId": "com.tencent.mm",
        "activityId": "com.tencent.mm.plugin.webview.ui.tools.SDKOAuthUI.LongSplashAdActivity",
        "screenWidth": 540,
        "screenHeight": 1170,
        "isLandscape": False,
        "appInfo": {"id": "com.tencent.mm", "name": "微信超长名称测试应用", "versionCode": 2700, "versionName": "8.0.50"},
    },
    {
        "id": 1764679000000,
        "appId": "com.ss.android.ugc.aweme",
        "activityId": "com.ss.android.ugc.aweme.splash.TransitSplashAdActivity",
        "screenWidth": 540,
        "screenHeight": 1170,
        "isLandscape": False,
        "appInfo": {"id": "com.ss.android.ugc.aweme", "name": "抖音", "versionCode": 3000, "versionName": "30.0.0"},
    },
]

FULL_SNAPSHOT = {
    **SNAPSHOTS[0],
    "device": {"device": "TestPhone", "model": "Android", "manufacturer": "Generic", "release": "15", "sdkInt": 35},
    "nodes": [
        {
            "id": 0, "pid": -1, "index": 0, "depth": 0,
            "attr": {
                "id": None, "vid": None, "name": "android.widget.FrameLayout",
                "text": None, "desc": None, "clickable": False, "visibleToUser": True,
                "left": 0, "top": 0, "right": 540, "bottom": 1170, "width": 540, "height": 1170, "childCount": 2,
            },
        },
        {
            "id": 1, "pid": 0, "index": 0, "depth": 1,
            "attr": {
                "id": "com.tencent.mm:id/splash_ad_container_layout_wrapper_very_long_name",
                "vid": "splash_ad_container_layout_wrapper_very_long_name",
                "name": "android.widget.LinearLayout",
                "text": None, "desc": None, "clickable": False, "visibleToUser": True,
                "left": 24, "top": 72, "right": 524, "bottom": 154, "width": 500, "height": 82, "childCount": 2,
            },
        },
        {
            "id": 2, "pid": 1, "index": 0, "depth": 2,
            "attr": {
                "id": "com.tencent.mm:id/tv_ad_badge_label", "vid": "tv_ad_badge_label",
                "name": "android.widget.TextView",
                "text": "广告推荐", "desc": None, "clickable": False, "visibleToUser": True,
                "left": 36, "top": 90, "right": 150, "bottom": 126, "width": 114, "height": 36, "childCount": 0,
            },
        },
        {
            "id": 3, "pid": 1, "index": 1, "depth": 2,
            "attr": {
                "id": "com.tencent.mm:id/tv_skip_countdown_button_container_extremely_long_identifier_without_spaces",
                "vid": "tv_skip_countdown_button_container_extremely_long_identifier_without_spaces",
                "name": "android.widget.TextView",
                "text": "跳过 4s", "desc": "点击跳过当前开屏推广内容", "clickable": True, "visibleToUser": True,
                "left": 360, "top": 82, "right": 514, "bottom": 144, "width": 154, "height": 62, "childCount": 0,
            },
        },
        {
            "id": 4, "pid": 0, "index": 1, "depth": 1,
            "attr": {
                "id": "com.tencent.mm:id/ad_card_content_root_wrapper_very_long_identifier_xyz",
                "vid": "ad_card_content_root_wrapper_very_long_identifier_xyz",
                "name": "android.widget.FrameLayout",
                "text": "限时活动立即参与领取新人专属福利大礼包", "desc": None, "clickable": True, "visibleToUser": True,
                "left": 32, "top": 176, "right": 508, "bottom": 620, "width": 476, "height": 444, "childCount": 0,
            },
        },
    ],
}


class MockGkdHandler(http.server.BaseHTTPRequestHandler):
    def log_message(self, *args):
        return

    def _cors(self):
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Access-Control-Allow-Headers", "*")
        self.send_header("Access-Control-Allow-Methods", "POST, GET, OPTIONS")

    def do_OPTIONS(self):
        self.send_response(204)
        self._cors()
        self.end_headers()

    def do_POST(self):
        length = int(self.headers.get("Content-Length", "0"))
        if length:
            self.rfile.read(length)
        path = self.path.rstrip("/")
        if path == "/api/getServerInfo":
            body = json.dumps({
                "device": {"device": "TestPhone", "model": "Android", "release": "15", "sdkInt": 35},
                "gkdAppInfo": {"id": "li.songe.gkd", "name": "GKD", "versionCode": 11304, "versionName": "1.13.4"},
            }).encode("utf-8")
        elif path == "/api/getSnapshots":
            body = json.dumps(SNAPSHOTS).encode("utf-8")
        elif path == "/api/getSnapshot":
            body = json.dumps(FULL_SNAPSHOT).encode("utf-8")
        elif path == "/api/getScreenshot":
            self.send_response(200)
            self._cors()
            self.send_header("Content-Type", "image/png")
            self.end_headers()
            self.wfile.write(MOCK_PNG)
            return
        elif path == "/api/getSubsItem":
            body = json.dumps({"id": -2, "name": "本地订阅", "version": 0, "apps": []}).encode("utf-8")
        else:
            body = b'{"message":"ok"}'
        self.send_response(200)
        self._cors()
        self.send_header("Content-Type", "application/json")
        self.end_headers()
        self.wfile.write(body)


class QuietStaticHandler(http.server.SimpleHTTPRequestHandler):
    def log_message(self, *args):
        return


def audit_view(page, target_w: int, label: str, failures: list[str]) -> bool:
    res = page.evaluate("""(targetW) => {
        const vw = window.innerWidth;
        const docSw = document.documentElement.scrollWidth;
        const bodySw = document.body.scrollWidth;
        const offenders = [];
        const vClips = [];
        const textSquashes = [];
        const hScrollOwners = new Set();
        for (const el of document.querySelectorAll('*')) {
            const st = getComputedStyle(el);
            if (st.display === 'none' || st.visibility === 'hidden') continue;
            if (st.overflowX === 'auto' || st.overflowX === 'scroll') {
                hScrollOwners.add(el);
            }
        }
        function insideHScroll(el) {
            let p = el.parentElement;
            while (p) {
                if (hScrollOwners.has(p)) return true;
                p = p.parentElement;
            }
            return false;
        }
        function isRenderedInLayout(el) {
            let cur = el;
            while (cur && cur.nodeType === 1) {
                const cs = getComputedStyle(cur);
                if (cs.display === 'none' || cs.visibility === 'hidden') return false;
                cur = cur.parentElement;
            }
            return true;
        }
        for (const el of document.querySelectorAll('*')) {
            const st = getComputedStyle(el);
            if (st.display === 'none' || st.visibility === 'hidden') continue;
            const r = el.getBoundingClientRect();
            if (
                el.matches(
                    '.gkd-settings-value, .gkd-settings-body > strong, .gkd-settings-pill, .gkd-font-segment button'
                ) &&
                isRenderedInLayout(el)
            ) {
                const text = (el.textContent || '').trim();
                if (text.length > 0) {
                    const zeroWidth = r.width <= 0.5 || r.height <= 0.5;
                    const ellipsisTruncated =
                        st.textOverflow === 'ellipsis' &&
                        (st.overflowX === 'hidden' || st.overflowX === 'clip') &&
                        el.scrollWidth > el.clientWidth + 1;
                    const clippedHorizontal =
                        (st.overflowX === 'hidden' || st.overflowX === 'clip') &&
                        el.scrollWidth > el.clientWidth + 2;
                    if (zeroWidth || ellipsisTruncated || clippedHorizontal) {
                        textSquashes.push({
                            cls: typeof el.className === 'string' ? el.className.slice(0, 70) : '',
                            tag: el.tagName.toLowerCase(),
                            w: Math.round(r.width),
                            h: Math.round(r.height),
                            cw: el.clientWidth,
                            sw: el.scrollWidth,
                            reason: zeroWidth ? 'zero-size' : (ellipsisTruncated ? 'ellipsis' : 'clipped'),
                            text: text.slice(0, 40),
                        });
                    }
                }
            }
            if (r.width === 0 && r.height === 0) continue;
            if ((r.right > targetW + 1.5 || r.left < -1.5) && !insideHScroll(el)) {
                offenders.push({
                    tag: el.tagName.toLowerCase(),
                    cls: typeof el.className === 'string' ? el.className.slice(0, 70) : '',
                    left: Math.round(r.left),
                    right: Math.round(r.right),
                    w: Math.round(r.width),
                    text: (el.innerText || '').trim().slice(0, 36).replace(/\\n/g, ' '),
                });
            }
            if (
                el.classList.contains('inline-test-list') ||
                el.classList.contains('android-test-manager-body') ||
                el.classList.contains('gkd-drawer-cand-list')
            ) {
                if (r.height < 120 && el.scrollHeight > el.clientHeight + 16) {
                    vClips.push({
                        cls: el.className,
                        h: Math.round(r.height),
                        ch: el.clientHeight,
                        sh: el.scrollHeight,
                        ovy: st.overflowY,
                    });
                }
            }
        }
        offenders.sort((a, b) => b.right - a.right);
        return {
            vw, docSw, bodySw,
            stretched: vw > targetW + 1 || docSw > targetW + 1 || bodySw > targetW + 1,
            offendersCount: offenders.length,
            topOffenders: offenders.slice(0, 5),
            vClips,
            textSquashes,
        };
    }""", target_w)
    bad = res["stretched"] or res["offendersCount"] > 0 or len(res["vClips"]) > 0 or len(res["textSquashes"]) > 0
    if bad:
        failures.append(label)
        print(f"  [FAIL] {label}: vw={res['vw']}/{target_w} docSw={res['docSw']} bodySw={res['bodySw']} offenders={res['offendersCount']} vClips={len(res['vClips'])} textSquashes={len(res['textSquashes'])}")
        for o in res["topOffenders"][:3]:
            print("    OFFENDER:", o)
        for v in res["vClips"]:
            print("    V_CLIP  :", v)
        for t in res["textSquashes"][:5]:
            print("    TEXT_SQ :", t)
    return not bad


def audit_ai_config_dialog(page, target_w: int, label: str, failures: list[str]) -> bool:
    """校验「内置 AI 模型配置」弹窗的表单控件可读宽度、标签不截断及选中配置芯片文字对比度。"""
    res = page.evaluate("""(targetW) => {
        const dialog = document.querySelector('.android-dialog');
        if (!dialog) return { missingDialog: true, controlIssues: [], contrastIssues: [] };

        const controlIssues = [];
        for (const el of dialog.querySelectorAll('.android-ai-config-form input.android-input, .android-ai-config-form select.android-select')) {
            const st = getComputedStyle(el);
            if (st.display === 'none' || st.visibility === 'hidden') continue;
            const r = el.getBoundingClientRect();
            const isSelect = el.tagName.toLowerCase() === 'select';
            const minWidth = isSelect ? Math.min(180, Math.max(96, targetW - 88)) : 60;
            if (r.width < minWidth) {
                controlIssues.push({ tag: el.tagName.toLowerCase(), w: Math.round(r.width), minWidth, reason: 'squashed-width' });
            }
            if (el.scrollWidth > el.clientWidth + 4 && isSelect) {
                controlIssues.push({ tag: 'select', cw: el.clientWidth, sw: el.scrollWidth, reason: 'select-overflow' });
            }
        }
        for (const span of dialog.querySelectorAll('.android-ai-config-form label > span')) {
            const st = getComputedStyle(span);
            if (st.display === 'none') continue;
            const r = span.getBoundingClientRect();
            if (r.width <= 1 || ((st.overflowX === 'hidden' || st.overflowX === 'clip') && span.scrollWidth > span.clientWidth + 2)) {
                controlIssues.push({ tag: 'label-span', w: Math.round(r.width), cw: span.clientWidth, sw: span.scrollWidth, text: (span.textContent || '').trim() });
            }
        }

        function parseRgba(str) {
            const m = /rgba?\\(([^)]+)\\)/.exec(str || '');
            if (!m) return null;
            const parts = m[1].split(',').map((s) => Number.parseFloat(s.trim()));
            return { r: parts[0] || 0, g: parts[1] || 0, b: parts[2] || 0, a: parts.length >= 4 && !Number.isNaN(parts[3]) ? parts[3] : 1 };
        }
        function compositeOver(fg, bg) {
            const a = fg.a;
            return {
                r: fg.r * a + bg.r * (1 - a),
                g: fg.g * a + bg.g * (1 - a),
                b: fg.b * a + bg.b * (1 - a),
                a: 1,
            };
        }
        function effectiveBg(el) {
            const stack = [];
            let cur = el;
            while (cur && cur.nodeType === 1) {
                const bg = parseRgba(getComputedStyle(cur).backgroundColor);
                if (bg && bg.a > 0) stack.push(bg);
                cur = cur.parentElement;
            }
            let acc = { r: 255, g: 255, b: 255, a: 1 };
            for (let i = stack.length - 1; i >= 0; i--) {
                acc = compositeOver(stack[i], acc);
            }
            return acc;
        }
        function relLum(c) {
            const ch = [c.r, c.g, c.b].map((v) => {
                const s = v / 255;
                return s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
            });
            return 0.2126 * ch[0] + 0.7152 * ch[1] + 0.0722 * ch[2];
        }
        function contrastRatio(c1, c2) {
            const l1 = relLum(c1);
            const l2 = relLum(c2);
            const hi = Math.max(l1, l2);
            const lo = Math.min(l1, l2);
            return (hi + 0.05) / (lo + 0.05);
        }

        const contrastIssues = [];
        const activeChip = dialog.querySelector('.android-ai-profile-active');
        if (activeChip) {
            const chipBg = effectiveBg(activeChip);
            for (const textEl of activeChip.querySelectorAll('strong, span')) {
                const fg = parseRgba(getComputedStyle(textEl).color);
                if (!fg) continue;
                const blendedFg = fg.a < 1 ? compositeOver(fg, chipBg) : fg;
                const ratio = contrastRatio(blendedFg, chipBg);
                if (ratio < 3.0) {
                    contrastIssues.push({
                        tag: textEl.tagName.toLowerCase(),
                        ratio: Math.round(ratio * 100) / 100,
                        fg: getComputedStyle(textEl).color,
                        bg: `rgb(${Math.round(chipBg.r)}, ${Math.round(chipBg.g)}, ${Math.round(chipBg.b)})`,
                    });
                }
            }
        }
        return { missingDialog: false, controlIssues, contrastIssues };
    }""", target_w)
    bad = res["missingDialog"] or len(res["controlIssues"]) > 0 or len(res["contrastIssues"]) > 0
    if bad:
        failures.append(label)
        print(f"  [FAIL] {label}: missingDialog={res['missingDialog']} controlIssues={res['controlIssues']} contrastIssues={res['contrastIssues']}")
    return not bad


def launch_browser(p):
    for channel in ("msedge", "chrome", None):
        try:
            return p.chromium.launch(channel=channel, headless=True) if channel else p.chromium.launch(headless=True)
        except Exception:
            continue
    raise RuntimeError("未找到可用的 Edge/Chrome/Chromium 浏览器")


def attempt(page, failures: list[str], label: str, action) -> bool:
    """执行一次浮层交互；失败时记录并以 Esc 兜底关闭，避免中断整轮回归。"""
    try:
        action()
        return True
    except Exception as exc:  # noqa: BLE001 - 需要把任何 Playwright 异常转成可汇总的失败项
        failures.append(label)
        print(f"  [FAIL] {label}: {type(exc).__name__}: {exc}")
        try:
            page.keyboard.press("Escape")
            page.wait_for_timeout(220)
        except Exception:  # noqa: BLE001 - 兜底关闭失败时不再掩盖原始失败
            pass
        return False


VALID_ONLY_GROUPS = ("home", "workspace", "library", "tests", "settings")


def parse_only_groups(raw: str) -> set[str]:
    tokens = [item.strip().lower() for item in raw.split(",") if item.strip()]
    if not tokens or "all" in tokens:
        return set(VALID_ONLY_GROUPS)
    unknown = [item for item in tokens if item not in VALID_ONLY_GROUPS]
    if unknown:
        raise ValueError(
            f"未知 --only 分组: {', '.join(unknown)}；可选值: all, {', '.join(VALID_ONLY_GROUPS)}"
        )
    return set(tokens)


def resolve_assets_dir(explicit: str | None) -> Path:
    if explicit:
        target = (REPO_ROOT / explicit).resolve() if not Path(explicit).is_absolute() else Path(explicit)
        if not (target / "index.html").exists():
            raise FileNotFoundError(f"未在指定目录找到 index.html: {target}")
        return target
    # 默认优先读取 dist（与 test:android 清空写入 android/app/src/main/assets 隔离），
    # 若尚未执行 pnpm run build 再回退 android/app/src/main/assets；发版链路显式传入 --dir。
    for candidate in (REPO_ROOT / "dist", REPO_ROOT / "android" / "app" / "src" / "main" / "assets"):
        if (candidate / "index.html").exists():
            return candidate
    raise FileNotFoundError("未找到已构建的前端产物，请先运行 pnpm run build 或 pnpm run build:android-assets")


def main():
    parser = argparse.ArgumentParser(description="多尺寸移动端布局回归体检")
    parser.add_argument("--dir", default=None, help="静态构建目录（默认优先 dist 以避免与 test:android 争用 assets，其次 android/app/src/main/assets）")
    parser.add_argument("--widths", default="280,300,320,360,412,480", help="逗号分隔的手机逻辑宽度（dp）")
    parser.add_argument("--fonts", default="standard,large", help="逗号分隔的字号档位")
    parser.add_argument(
        "--only",
        default="all",
        help="逗号分隔的页面分组（all 或 home,workspace,library,tests,settings）",
    )
    # pnpm v9 在 `pnpm run check:layout -- --dir dist` 下会原样透传前导 "--"，
    # 先剥离以免 argparse 将后续具名参数误判为位置参数。
    raw_argv = sys.argv[1:]
    while raw_argv and raw_argv[0] == "--":
        raw_argv = raw_argv[1:]
    args = parser.parse_args(raw_argv)

    try:
        only_groups = parse_only_groups(args.only)
    except ValueError as exc:
        parser.error(str(exc))

    assets_dir = resolve_assets_dir(args.dir)
    widths = [int(w.strip()) for w in args.widths.split(",") if w.strip()]
    fonts = [f.strip() for f in args.fonts.split(",") if f.strip()]

    static_srv = socketserver.TCPServer(("127.0.0.1", 0), functools.partial(QuietStaticHandler, directory=str(assets_dir)))
    gkd_srv = socketserver.TCPServer(("127.0.0.1", 0), MockGkdHandler)
    threading.Thread(target=static_srv.serve_forever, daemon=True).start()
    threading.Thread(target=gkd_srv.serve_forever, daemon=True).start()
    app_url = f"http://127.0.0.1:{static_srv.server_address[1]}/index.html#android"
    gkd_url = f"http://127.0.0.1:{gkd_srv.server_address[1]}"

    total_checks = 0
    failures: list[str] = []

    try:
        with sync_playwright() as p:
            browser = launch_browser(p)
            for w in widths:
                h = VIEWPORT_HEIGHTS.get(w, 844)
                for font in fonts:
                    prefix = f"{w}x{h}:{font}"
                    ctx = browser.new_context(
                        viewport={"width": w, "height": h},
                        device_scale_factor=2,
                        is_mobile=True,
                        has_touch=True,
                    )
                    page = ctx.new_page()
                    page.route("**/announcement*", lambda r: r.abort())
                    page.route("**/update.json*", lambda r: r.abort())
                    page.route("https://**", lambda r: r.abort())
                    page.add_init_script(f"localStorage.setItem('gkd_appearance_font', '{font}');")
                    page.goto(app_url, wait_until="domcontentloaded")
                    page.wait_for_timeout(320)

                    def step(name):
                        nonlocal total_checks
                        total_checks += 1
                        audit_view(page, w, f"{prefix}:{name}", failures)

                    need_home = "home" in only_groups
                    need_workspace = "workspace" in only_groups

                    if need_home:
                        step("home-disconnected")

                    if need_home or need_workspace:
                        page.locator(".android-device-form input.android-input").first.fill(gkd_url)
                        page.locator(".android-device-form button.android-button-primary").first.click()
                        page.wait_for_timeout(420)
                        if need_home:
                            step("home-connected")

                        page.locator("input[type='checkbox']").first.check()
                        page.wait_for_timeout(150)
                        if need_home:
                            step("home-selected")

                    if need_home:
                        def open_delete_confirm():
                            page.locator("button[aria-label='删除选中快照']").first.click(timeout=5000)
                            page.locator("#delete-snapshots-title").wait_for(state="visible", timeout=5000)
                            page.wait_for_timeout(150)

                        def close_delete_confirm():
                            page.locator(".snapshot-delete-actions button", has_text="取消").first.click(timeout=5000)
                            page.locator("#delete-snapshots-title").wait_for(state="detached", timeout=5000)
                            page.wait_for_timeout(150)

                        if attempt(page, failures, f"{prefix}:delete-confirm-dialog", open_delete_confirm):
                            step("delete-confirm-dialog")
                            attempt(page, failures, f"{prefix}:delete-confirm-close", close_delete_confirm)

                        def open_redact_dialog():
                            page.locator("button[aria-label='编辑截图打码']").first.click(timeout=5000)
                            page.locator(".redact-dialog").wait_for(state="visible", timeout=8000)
                            # 等快照与截图都加载完，画布拿到 natural 尺寸后再断言布局。
                            page.wait_for_function(
                                """() => {
                                    const canvas = document.querySelector('.redact-canvas');
                                    return !!canvas && !canvas.hidden && canvas.width > 0 && canvas.height > 0;
                                }""",
                                timeout=8000,
                            )
                            page.wait_for_timeout(150)

                        def close_redact_dialog():
                            page.locator("button[aria-label='关闭截图编辑']").first.click(timeout=5000)
                            page.locator(".redact-dialog").wait_for(state="detached", timeout=5000)
                            page.wait_for_timeout(150)

                        if attempt(page, failures, f"{prefix}:redact-dialog", open_redact_dialog):
                            step("redact-dialog")
                            attempt(page, failures, f"{prefix}:redact-dialog-close", close_redact_dialog)

                    if need_workspace:
                        page.locator(".gkd-selection-open-btn").click()
                        page.wait_for_timeout(450)
                        step("workspace-initial")

                        stage = page.locator(".screenshot-stage").first
                        box = stage.bounding_box()
                        if box:
                            page.mouse.click(box["x"] + box["width"] * 0.5, box["y"] + box["height"] * 0.35)
                            page.wait_for_timeout(350)

                        page.locator(".android-workspace-tabs button", has_text="场景").first.click()
                        page.wait_for_timeout(200)
                        step("workspace-scene")

                        def open_sheet_select():
                            page.locator("select.android-select:visible").first.click(timeout=5000)
                            page.locator(".sheet-select-sheet").wait_for(state="visible", timeout=5000)
                            page.wait_for_timeout(180)

                        def close_sheet_select():
                            page.keyboard.press("Escape")
                            page.wait_for_timeout(280)
                            page.locator(".sheet-select-sheet").wait_for(state="detached", timeout=2000)

                        if attempt(page, failures, f"{prefix}:sheet-select-open", open_sheet_select):
                            step("sheet-select-open")
                            attempt(page, failures, f"{prefix}:sheet-select-close", close_sheet_select)

                        page.locator(".android-workspace-tabs button", has_text="候选").first.click()
                        page.wait_for_timeout(250)
                        step("workspace-candidates")

                        tbtn = page.locator(".android-candidate-actions button", has_text="测试").first
                        if tbtn.is_visible():
                            tbtn.click()
                            page.wait_for_timeout(350)

                        dbtn = page.get_by_role("button", name="查看详情").first
                        if dbtn.is_visible():
                            dbtn.click()
                            page.wait_for_timeout(200)
                            step("workspace-candidate-detail")

                        all_cand_btn = page.get_by_role("button", name="查看全部候选").first
                        if all_cand_btn.is_visible():
                            all_cand_btn.click()
                            page.wait_for_timeout(250)
                            step("candidate-drawer-open")
                            page.keyboard.press("Escape")
                            page.wait_for_timeout(200)
                            step("after-close-drawer")

                        for tab in ("Prompt", "AI"):
                            page.locator(".android-workspace-tabs button", has_text=tab).first.click()
                            page.wait_for_timeout(200)
                            step(f"workspace-{tab}")

                        page.locator(".android-test-manager-button").first.click()
                        page.wait_for_timeout(250)
                        step("workspace-test-modal")
                        page.locator("button[aria-label='关闭当前测试']").first.click()
                        page.wait_for_timeout(200)

                        page.locator("button[aria-label='返回快照列表']").first.click()
                        page.wait_for_timeout(250)
                        if need_home:
                            step("home-after-workspace")

                    for nav_label, slug in (("规则库", "library"), ("测试", "tests"), ("设置", "settings")):
                        if slug not in only_groups:
                            continue
                        page.locator("nav button", has_text=nav_label).first.click()
                        page.wait_for_timeout(250)
                        step(f"tab-{slug}")

                    if "settings" in only_groups:
                        theme_btn = page.get_by_role("button", name="主题外观").first
                        if theme_btn.is_visible():
                            theme_btn.click()
                            page.wait_for_timeout(200)
                            step("appearance-sheet")
                            page.keyboard.press("Escape")
                            page.wait_for_timeout(150)

                        cap_btn = page.get_by_role("button", name="GKD 支持能力速查").first
                        if cap_btn.is_visible():
                            cap_btn.click()
                            page.wait_for_timeout(200)
                            step("capabilities-sheet")
                            page.keyboard.press("Escape")
                            page.wait_for_timeout(150)

                        def open_ai_config():
                            page.get_by_role("button", name="内置 AI 模型配置").first.click(timeout=5000)
                            page.locator(".android-dialog .android-ai-config-form").wait_for(state="visible", timeout=5000)
                            page.wait_for_timeout(180)

                        def close_ai_config():
                            page.locator(".android-dialog button[aria-label='关闭']").first.click(timeout=5000)
                            page.locator(".android-dialog").wait_for(state="detached", timeout=5000)
                            page.wait_for_timeout(150)

                        if attempt(page, failures, f"{prefix}:ai-config-open", open_ai_config):
                            step("ai-config-dialog")
                            total_checks += 1
                            audit_ai_config_dialog(page, w, f"{prefix}:ai-config-controls", failures)
                            attempt(page, failures, f"{prefix}:ai-config-close", close_ai_config)

                    ctx.close()
                    passed_tag = "PASS" if not any(f.startswith(prefix) for f in failures) else "FAIL"
                    print(f"[{passed_tag}] {prefix}")
            browser.close()
    finally:
        static_srv.shutdown()
        gkd_srv.shutdown()

    if total_checks == 0:
        print("✗ 未执行任何布局检查")
        sys.exit(1)
    print(f"\n布局回归总计：{total_checks - len(failures)}/{total_checks} 通过（资源目录：{assets_dir.relative_to(REPO_ROOT)}）")
    if failures:
        print(f"失败项 ({len(failures)}): {failures}")
        sys.exit(1)


if __name__ == "__main__":
    main()
