import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import vm from "node:vm";

const TEST_DIR = dirname(fileURLToPath(import.meta.url));
const ADMIN_JS_PATH = join(TEST_DIR, "..", "app", "web", "admin.js");
const adminSource = readFileSync(ADMIN_JS_PATH, "utf8");

function makeNode(tagName, id = "") {
  let innerHtmlWrites = 0;
  const node = {
    tagName: String(tagName).toUpperCase(),
    id,
    className: "",
    textContent: "",
    children: [],
    dataset: {},
    style: {},
    hidden: false,
    disabled: false,
    value: "",
    href: "",
    src: "",
    alt: "",
    decoding: "",
    type: "",
    classList: {
      toggle() {},
      add() {},
      remove() {},
    },
    get innerHTML() {
      return "";
    },
    set innerHTML(_val) {
      innerHtmlWrites += 1;
      throw new Error("admin.js must never assign innerHTML");
    },
    get _innerHtmlWrites() {
      return innerHtmlWrites;
    },
    append(...items) {
      for (const item of items) {
        if (item && typeof item === "object") {
          node.children.push(item);
        }
      }
    },
    replaceChildren(...items) {
      node.children = [];
      node.append(...items);
    },
    after() {},
    remove() {},
    addEventListener() {},
    querySelectorAll(selector) {
      const cls = selector.startsWith(".") ? selector.slice(1) : "";
      const hits = [];
      const walk = (cur) => {
        for (const child of cur.children || []) {
          if (cls && String(child.className || "").split(/\s+/).includes(cls)) {
            hits.push(child);
          }
          walk(child);
        }
      };
      walk(node);
      return hits;
    },
  };
  return node;
}

const byId = new Map();
const documentMock = {
  getElementById(id) {
    if (!byId.has(id)) byId.set(id, makeNode("div", id));
    return byId.get(id);
  },
  querySelectorAll() {
    return [];
  },
  createElement(tag) {
    return makeNode(tag);
  },
};

const context = {
  document: documentMock,
  window: {
    location: { search: "" },
    alert() {},
    confirm() {
      return false;
    },
  },
  fetch: async () => ({
    status: 401,
    ok: false,
    headers: { get: () => "application/json" },
    json: async () => ({ detail: "unauthorized" }),
  }),
  Intl,
  Date,
  URLSearchParams,
  encodeURIComponent,
  JSON,
  Array,
  Object,
  String,
  Math,
};

vm.runInNewContext(adminSource, context, { filename: "admin.js" });

const detailPanel = byId.get("detailPanel");
assert.ok(detailPanel, "detailPanel element must be queried");

// 1. Legacy feedback without context.env renders no env block.
context.renderDetail({
  id: "fb-legacy",
  category: "tool",
  status: "pending",
  createdAt: 1764900000,
  description: "old feedback",
  contact: "",
  context: {
    appVersion: "0.2.6",
    systemVersion: "Android 13",
    gkdChannel: "official",
    gkdVersion: "1.13.4",
    page: "设置",
    error: "",
  },
  attachments: [],
});
assert.equal(detailPanel.querySelectorAll(".context-env").length, 0);

// 2. Modern feedback with context.env renders <details><pre> safely via textContent.
const xssEnv = {
  webViewPackage: "<script>alert(1)</script>",
  webViewMajor: -1,
  appearance: { preset: "m3-sky", font: "large" },
  recentErrors: ["<img src=x onerror=alert(2)>"],
};
context.renderDetail({
  id: "fb-env",
  category: "tool",
  status: "pending",
  createdAt: 1764900000,
  description: "new feedback",
  contact: "",
  context: {
    appVersion: "0.2.7",
    systemVersion: "Android 13",
    gkdChannel: "official",
    gkdVersion: "1.13.4",
    page: "设置",
    error: "",
    env: xssEnv,
  },
  attachments: [],
});

const envBlocks = detailPanel.querySelectorAll(".context-env");
assert.equal(envBlocks.length, 1);
const envBlock = envBlocks[0];
assert.equal(envBlock.tagName, "DETAILS");
assert.equal(envBlock.children[0].tagName, "SUMMARY");
assert.equal(envBlock.children[0].textContent, "环境诊断（env，不含页面文本）");
assert.equal(envBlock.children[1].tagName, "PRE");
assert.deepEqual(JSON.parse(envBlock.children[1].textContent), xssEnv);
assert.equal(envBlock.children[1]._innerHtmlWrites, 0);

console.log("PASS: admin.js syntax & context.env safe rendering verified");
