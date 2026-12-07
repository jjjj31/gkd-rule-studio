import { afterEach, describe, expect, it, vi } from "vitest";
import { readFileSync } from "node:fs";
import {
  CLOSE_ANIMATION_MS,
  applyNativeSelectValue,
  attachSelectInterceptors,
  deriveSelectSheetTitle,
  findSelectedOptionIndex,
  isInterceptableSelect,
  readSelectOptions,
  resolveNextSheetOptionIndex,
} from "./SheetSelectHost";

interface MockOption {
  value: string;
  label?: string;
  text?: string;
  disabled?: boolean;
}

interface MockSelectConfig {
  tagName?: string;
  disabled?: boolean;
  multiple?: boolean;
  value?: string;
  attrs?: Record<string, string>;
  options?: MockOption[];
  closestLabel?: {
    spanText?: string;
    directText?: string;
  };
  prevText?: string;
  onValueSet?: (val: string) => void;
  dispatched?: Event[];
}

function makeFakeSelect(cfg: MockSelectConfig = {}): HTMLSelectElement {
  const attrs = cfg.attrs ?? {};
  const dispatched = cfg.dispatched ?? [];
  let currentValue = cfg.value ?? "";

  const select = {
    tagName: cfg.tagName ?? "SELECT",
    disabled: Boolean(cfg.disabled),
    multiple: Boolean(cfg.multiple),
    options: (cfg.options ?? [
      { value: "a", label: "选项 A", text: "选项 A" },
      { value: "b", label: "选项 B", text: "选项 B" },
    ]) as unknown as HTMLOptionsCollection,
    getAttribute(name: string) {
      return name in attrs ? attrs[name] : null;
    },
    hasAttribute(name: string) {
      return name in attrs;
    },
    closest(selector: string) {
      if (selector === "select") return select;
      if (selector === "label" && cfg.closestLabel) {
        const spanNode = cfg.closestLabel.spanText
          ? { textContent: cfg.closestLabel.spanText }
          : null;
        return {
          querySelector: () => spanNode,
          childNodes: cfg.closestLabel.directText
            ? [{ nodeType: 3, textContent: cfg.closestLabel.directText }]
            : [],
        };
      }
      return null;
    },
    previousElementSibling: cfg.prevText
      ? { textContent: cfg.prevText }
      : null,
    dispatchEvent(event: Event) {
      dispatched.push(event);
      return true;
    },
    get value() {
      return currentValue;
    },
    set value(next: string) {
      currentValue = next;
      cfg.onValueSet?.(next);
    },
  };
  return select as unknown as HTMLSelectElement;
}

describe("SheetSelectHost helpers", () => {
  const originalHtmlSelect = (globalThis as { HTMLSelectElement?: unknown })
    .HTMLSelectElement;

  afterEach(() => {
    (globalThis as { HTMLSelectElement?: unknown }).HTMLSelectElement =
      originalHtmlSelect;
  });

  it("keeps the JS close guard in sync with the CSS close animation", () => {
    const css = readFileSync(new URL("./SheetSelectHost.css", import.meta.url), "utf8");
    expect(CLOSE_ANIMATION_MS).toBe(220);
    expect(css).toContain("transform 220ms");
  });

  it("derives title by priority and clamps overly long sibling labels", () => {
    expect(
      deriveSelectSheetTitle(
        makeFakeSelect({
          attrs: { "data-sheet-title": "显式标题", "aria-label": "无障碍标题" },
          closestLabel: { spanText: "Label 标题" },
          prevText: "兄弟标题",
        }),
      ),
    ).toBe("显式标题");

    expect(
      deriveSelectSheetTitle(
        makeFakeSelect({
          attrs: { "aria-label": "运行场景" },
          closestLabel: { spanText: "Label 标题" },
        }),
      ),
    ).toBe("运行场景");

    expect(
      deriveSelectSheetTitle(
        makeFakeSelect({
          closestLabel: { spanText: "模型厂商", directText: "外层文本" },
        }),
      ),
    ).toBe("模型厂商");

    expect(
      deriveSelectSheetTitle(
        makeFakeSelect({
          closestLabel: { directText: "GKD 版本类型" },
        }),
      ),
    ).toBe("GKD 版本类型");

    expect(
      deriveSelectSheetTitle(
        makeFakeSelect({
          prevText: "套用场景",
        }),
      ),
    ).toBe("套用场景");

    expect(
      deriveSelectSheetTitle(
        makeFakeSelect({
          prevText: "这是一段超过二十八个字的长提示说明文字不应该被拿来当作底部弹窗标题",
        }),
      ),
    ).toBe("选择一个选项");
  });

  it("filters disabled options and falls back to text or value", () => {
    const select = makeFakeSelect({
      options: [
        { value: "v1", label: "主标签", text: "文本1" },
        { value: "v2", label: "", text: "仅文本" },
        { value: "v3", label: "   ", text: "   " },
        { value: "v4", label: "禁用项", disabled: true },
      ],
    });
    expect(readSelectOptions(select)).toEqual([
      { value: "v1", label: "主标签" },
      { value: "v2", label: "仅文本" },
      { value: "v3", label: "v3" },
    ]);
  });

  it("accepts only enabled, single-select, non-native-marked select with options", () => {
    expect(isInterceptableSelect(makeFakeSelect())).toBe(true);
    expect(isInterceptableSelect(null)).toBe(false);
    expect(isInterceptableSelect(makeFakeSelect({ tagName: "DIV" }))).toBe(false);
    expect(isInterceptableSelect(makeFakeSelect({ disabled: true }))).toBe(false);
    expect(isInterceptableSelect(makeFakeSelect({ multiple: true }))).toBe(false);
    expect(
      isInterceptableSelect(makeFakeSelect({ attrs: { "data-native-select": "" } })),
    ).toBe(false);
    expect(
      isInterceptableSelect(
        makeFakeSelect({ options: [{ value: "x", label: "X", disabled: true }] }),
      ),
    ).toBe(false);
  });

  it("writes value via HTMLSelectElement prototype setter and dispatches bubbling input + change", () => {
    let setterReceiver: unknown = null;
    let setterValue = "";
    class FakeHTMLSelectElement {
      set value(v: string) {
        setterReceiver = this;
        setterValue = v;
      }
    }
    (globalThis as { HTMLSelectElement?: unknown }).HTMLSelectElement =
      FakeHTMLSelectElement;

    const dispatched: Event[] = [];
    const select = makeFakeSelect({ dispatched });
    applyNativeSelectValue(select, "enter");

    expect(setterReceiver).toBe(select);
    expect(setterValue).toBe("enter");
    expect(dispatched.map((e) => [e.type, e.bubbles])).toEqual([
      ["input", true],
      ["change", true],
    ]);
  });

  it("attaches named capture listeners and cleanly removes all of them on cleanup", () => {
    type Entry = { type: string; listener: EventListener; capture: boolean };
    const active: Entry[] = [];
    const removed: Entry[] = [];

    const doc = {
      addEventListener(type: string, listener: EventListener, options?: boolean | AddEventListenerOptions) {
        active.push({ type, listener, capture: Boolean(options) });
      },
      removeEventListener(type: string, listener: EventListener, options?: boolean | EventListenerOptions) {
        const capture = Boolean(options);
        removed.push({ type, listener, capture });
        const idx = active.findIndex(
          (item) =>
            item.type === type &&
            item.listener === listener &&
            item.capture === capture,
        );
        if (idx >= 0) active.splice(idx, 1);
      },
    };

    const onOpen = vi.fn();
    const cleanup = attachSelectInterceptors(doc, onOpen);

    expect(active.map((a) => [a.type, a.capture])).toEqual([
      ["mousedown", true],
      ["click", true],
      ["keydown", true],
    ]);

    const addedRefs = [...active];
    const select = makeFakeSelect();

    const dispatch = (type: string, extra: Record<string, unknown> = {}) => {
      const listeners = active
        .filter((a) => a.type === type)
        .map((a) => a.listener);
      const event = {
        target: select,
        preventDefault: vi.fn(),
        stopPropagation: vi.fn(),
        ...extra,
      };
      for (const fn of listeners) fn(event as unknown as Event);
      return event;
    };

    // 非主按键 mousedown 不阻断；主按键 mousedown 阻断原生弹窗
    const rightDown = dispatch("mousedown", { button: 2 });
    expect(rightDown.preventDefault).not.toHaveBeenCalled();

    const leftDown = dispatch("mousedown", { button: 0 });
    expect(leftDown.preventDefault).toHaveBeenCalledTimes(1);

    // click 阻断并打开浮层
    const clickEv = dispatch("click");
    expect(clickEv.preventDefault).toHaveBeenCalledTimes(1);
    expect(clickEv.stopPropagation).toHaveBeenCalledTimes(1);
    expect(onOpen).toHaveBeenCalledTimes(1);
    expect(onOpen).toHaveBeenLastCalledWith(select);

    // keydown 仅拦截 Enter / Space / ArrowDown / ArrowUp
    const tabEv = dispatch("keydown", { key: "Tab" });
    expect(tabEv.preventDefault).not.toHaveBeenCalled();
    const enterEv = dispatch("keydown", { key: "Enter" });
    expect(enterEv.preventDefault).toHaveBeenCalledTimes(1);
    expect(onOpen).toHaveBeenCalledTimes(2);

    // 卸载时使用相同函数引用和 capture=true 对称注销，0 泄漏
    cleanup();
    expect(active).toHaveLength(0);
    expect(removed).toEqual(addedRefs);

    // 卸载后再点不触发回调
    dispatch("click");
    expect(onOpen).toHaveBeenCalledTimes(2);
  });

  it("computes initial and keyboard-navigated listbox option indices with wrapping", () => {
    const options = [
      { value: "none", label: "跟随默认" },
      { value: "low", label: "低" },
      { value: "high", label: "高" },
    ];
    expect(findSelectedOptionIndex(options, "low")).toBe(1);
    expect(findSelectedOptionIndex(options, "missing")).toBe(0);
    expect(findSelectedOptionIndex([], "low")).toBe(-1);

    expect(resolveNextSheetOptionIndex("ArrowDown", 0, 3)).toBe(1);
    expect(resolveNextSheetOptionIndex("ArrowDown", 2, 3)).toBe(0);
    expect(resolveNextSheetOptionIndex("ArrowDown", -1, 3)).toBe(0);
    expect(resolveNextSheetOptionIndex("ArrowUp", 0, 3)).toBe(2);
    expect(resolveNextSheetOptionIndex("ArrowUp", 2, 3)).toBe(1);
    expect(resolveNextSheetOptionIndex("Home", 2, 3)).toBe(0);
    expect(resolveNextSheetOptionIndex("End", 0, 3)).toBe(2);
    expect(resolveNextSheetOptionIndex("Escape", 1, 3)).toBeNull();
    expect(resolveNextSheetOptionIndex("ArrowDown", 0, 0)).toBeNull();
  });

  it("wires aria-activedescendant and option focus handlers onto the listbox sheet", () => {
    const source = readFileSync(new URL("./SheetSelectHost.tsx", import.meta.url), "utf8");
    expect(source).toContain("aria-activedescendant={");
    expect(source).toContain("resolveNextSheetOptionIndex(");
    expect(source).toContain("optionButtonRefs.current");
  });
});
