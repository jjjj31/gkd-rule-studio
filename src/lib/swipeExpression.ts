/**
 * GKD v1.13.0+（li.songe.expression:0.1.2）坐标表达式解析、求值与轨迹辅助。
 *
 * 纯 TS 手写递归下降解析器：无 eval / 无 new Function，兼容 Chromium 74 基线，
 * 供校验器、画布预览、AI 验靶与多快照越界检查统一复用。
 *
 * 语法（严格对齐 GKD v1.13+）：
 *   expr    := term (('+' | '-') term)*
 *   term    := unary (('*' | '/' | '%') unary)*
 *   unary   := ('+' | '-') primary | primary        // 只允许单个一元前缀
 *   primary := number | variable | '(' expr ')'
 *
 * 变量白名单 9 个（区分大小写）；拒绝 `^` / `**`、全部函数、`.5` / `2.` / `1.e2`、
 * 隐式乘法、连续一元前缀、数学常量与非 ASCII 空白。
 */
import type {
  GkdCoordValue,
  GkdPosition,
  GkdSwipeArg,
  SwipeCoordinateAnchor,
  SwipeDraftConfig,
} from "../types/ruleDraft";

/** GKD v1.13+ 允许的 9 个变量（区分大小写）。 */
export const ALLOWED_GKD_EXPRESSION_VARS: readonly string[] = [
  "left",
  "top",
  "right",
  "bottom",
  "width",
  "height",
  "screenWidth",
  "screenHeight",
  "random",
];

const ALLOWED_VAR_SET: Record<string, true> = (() => {
  const lookup: Record<string, true> = Object.create(null);
  for (let i = 0; i < ALLOWED_GKD_EXPRESSION_VARS.length; i += 1) {
    lookup[ALLOWED_GKD_EXPRESSION_VARS[i]] = true;
  }
  return lookup;
})();

const MAX_SOURCE_LENGTH = 16384;
const MAX_NESTING_DEPTH = 128;

const NUMBER_PATTERN = /^[0-9]+(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?$/;

export interface GkdCoordinateEnv {
  left: number;
  top: number;
  right: number;
  bottom: number;
  width: number;
  height: number;
  screenWidth: number;
  screenHeight: number;
  /** 若未传则对同一表达式仅采样一次 Math.random()，保证 random - random === 0 */
  random?: number;
}

type AstNode =
  | { kind: "num"; value: number }
  | { kind: "var"; name: string }
  | { kind: "unary"; op: "+" | "-"; operand: AstNode }
  | { kind: "binary"; op: "+" | "-" | "*" | "/" | "%"; left: AstNode; right: AstNode };

type CompileResult = { ok: true; ast: AstNode } | { ok: false; error: string };

type EvalCode = "syntax" | "division-by-zero" | "non-finite";

class ExpressionError extends Error {
  constructor(message: string) {
    super(message);
    this.name = "ExpressionError";
    // Chromium 74 下继承内置 Error 后显式修正原型链
    Object.setPrototypeOf(this, ExpressionError.prototype);
  }
}

function isAsciiWhitespace(code: number): boolean {
  return code === 32 || code === 9 || code === 10 || code === 13 || code === 12 || code === 11;
}

function isDigit(code: number): boolean {
  return code >= 48 && code <= 57;
}

function isIdentifierStart(code: number): boolean {
  return (
    (code >= 65 && code <= 90) ||
    (code >= 97 && code <= 122) ||
    code === 95
  );
}

function isIdentifierPart(code: number): boolean {
  return isIdentifierStart(code) || isDigit(code);
}

class ExpressionParser {
  private readonly source: string;
  private readonly length: number;
  private index = 0;
  private depth = 0;

  constructor(source: string) {
    this.source = source;
    this.length = source.length;
  }

  parse(): CompileResult {
    try {
      const ast = this.parseExpression();
      this.skipWhitespace();
      if (this.index < this.length) {
        return { ok: false, error: `存在无法解析的字符 "${this.source[this.index]}"` };
      }
      return { ok: true, ast };
    } catch (error) {
      if (error instanceof ExpressionError) {
        return { ok: false, error: error.message };
      }
      return { ok: false, error: "表达式解析失败" };
    }
  }

  private enter(): void {
    this.depth += 1;
    if (this.depth > MAX_NESTING_DEPTH) {
      throw new ExpressionError(`嵌套深度超过上限 ${MAX_NESTING_DEPTH}`);
    }
  }

  private leave(): void {
    this.depth -= 1;
  }

  private skipWhitespace(): void {
    while (this.index < this.length && isAsciiWhitespace(this.source.charCodeAt(this.index))) {
      this.index += 1;
    }
  }

  private peekChar(): string {
    this.skipWhitespace();
    return this.index < this.length ? this.source[this.index] : "";
  }

  private parseExpression(): AstNode {
    this.enter();
    try {
      let left = this.parseTerm();
      for (;;) {
        const ch = this.peekChar();
        if (ch === "+" || ch === "-") {
          this.index += 1;
          const right = this.parseTerm();
          left = { kind: "binary", op: ch, left, right };
        } else {
          break;
        }
      }
      return left;
    } finally {
      this.leave();
    }
  }

  private parseTerm(): AstNode {
    let left = this.parseUnary();
    for (;;) {
      const ch = this.peekChar();
      if (ch === "*" || ch === "/" || ch === "%") {
        this.index += 1;
        const right = this.parseUnary();
        left = { kind: "binary", op: ch, left, right };
      } else {
        break;
      }
    }
    return left;
  }

  private parseUnary(): AstNode {
    const ch = this.peekChar();
    if (ch === "+" || ch === "-") {
      this.index += 1;
      this.enter();
      try {
        // 操作数必须是 primary：这样 `--2` / `+-1` / `++1` 等连续一元前缀会在此报错。
        const operand = this.parsePrimary();
        return { kind: "unary", op: ch, operand };
      } finally {
        this.leave();
      }
    }
    return this.parsePrimary();
  }

  private parsePrimary(): AstNode {
    const ch = this.peekChar();
    if (ch === "") {
      throw new ExpressionError("表达式意外结束");
    }
    if (ch === "(") {
      this.index += 1;
      const inner = this.parseExpression();
      const close = this.peekChar();
      if (close !== ")") {
        throw new ExpressionError("括号不匹配，缺少 )");
      }
      this.index += 1;
      return inner;
    }
    const code = this.source.charCodeAt(this.index);
    if (isDigit(code)) {
      return this.parseNumber();
    }
    if (isIdentifierStart(code)) {
      return this.parseVariable();
    }
    throw new ExpressionError(`出现不支持的字符 "${ch}"`);
  }

  private parseNumber(): AstNode {
    const start = this.index;
    while (this.index < this.length && isDigit(this.source.charCodeAt(this.index))) {
      this.index += 1;
    }
    if (this.index < this.length && this.source[this.index] === ".") {
      this.index += 1;
      if (!(this.index < this.length && isDigit(this.source.charCodeAt(this.index)))) {
        throw new ExpressionError("小数格式不完整（小数点后必须有数字）");
      }
      while (this.index < this.length && isDigit(this.source.charCodeAt(this.index))) {
        this.index += 1;
      }
    }
    if (this.index < this.length) {
      const exp = this.source[this.index];
      if (exp === "e" || exp === "E") {
        this.index += 1;
        if (this.index < this.length) {
          const sign = this.source[this.index];
          if (sign === "+" || sign === "-") {
            this.index += 1;
          }
        }
        if (!(this.index < this.length && isDigit(this.source.charCodeAt(this.index)))) {
          throw new ExpressionError("科学计数法指数部分不完整");
        }
        while (this.index < this.length && isDigit(this.source.charCodeAt(this.index))) {
          this.index += 1;
        }
      }
    }
    const text = this.source.slice(start, this.index);
    if (!NUMBER_PATTERN.test(text)) {
      throw new ExpressionError(`非法数字 "${text}"`);
    }
    const value = Number(text);
    if (!Number.isFinite(value)) {
      throw new ExpressionError(`数字不是有限值 "${text}"`);
    }
    return { kind: "num", value };
  }

  private parseVariable(): AstNode {
    const start = this.index;
    this.index += 1;
    while (this.index < this.length && isIdentifierPart(this.source.charCodeAt(this.index))) {
      this.index += 1;
    }
    const name = this.source.slice(start, this.index);
    if (ALLOWED_VAR_SET[name] !== true) {
      throw new ExpressionError(`不支持的变量或标识符 "${name}"`);
    }
    return { kind: "var", name };
  }
}

function compileExpression(raw: GkdCoordValue): CompileResult {
  if (typeof raw === "number") {
    if (!Number.isFinite(raw)) {
      return { ok: false, error: "数字必须是有限数（不能是 NaN 或 Infinity）" };
    }
    return { ok: true, ast: { kind: "num", value: raw } };
  }
  if (typeof raw !== "string") {
    return { ok: false, error: "表达式必须是字符串或数字" };
  }
  if (raw.length > MAX_SOURCE_LENGTH) {
    return { ok: false, error: `表达式长度超过上限 ${MAX_SOURCE_LENGTH}` };
  }
  return new ExpressionParser(raw).parse();
}

function readVariable(name: string, env: GkdCoordinateEnv, randomValue: number): number {
  switch (name) {
    case "left":
      return env.left;
    case "top":
      return env.top;
    case "right":
      return env.right;
    case "bottom":
      return env.bottom;
    case "width":
      return env.width;
    case "height":
      return env.height;
    case "screenWidth":
      return env.screenWidth;
    case "screenHeight":
      return env.screenHeight;
    case "random":
      return randomValue;
    default:
      return NaN;
  }
}

type EvalResult = { ok: true; value: number } | { ok: false; error: string; code: EvalCode };

function evaluateAst(node: AstNode, env: GkdCoordinateEnv, randomValue: number): EvalResult {
  if (node.kind === "num") {
    if (!Number.isFinite(node.value)) {
      return { ok: false, error: "数字不是有限值", code: "non-finite" };
    }
    return { ok: true, value: node.value };
  }
  if (node.kind === "var") {
    const value = readVariable(node.name, env, randomValue);
    if (!Number.isFinite(value)) {
      return { ok: false, error: `变量 "${node.name}" 取值非法`, code: "non-finite" };
    }
    return { ok: true, value };
  }
  if (node.kind === "unary") {
    const operand = evaluateAst(node.operand, env, randomValue);
    if (!operand.ok) return operand;
    const value = node.op === "-" ? -operand.value : operand.value;
    if (!Number.isFinite(value)) {
      return { ok: false, error: "计算结果不是有限数", code: "non-finite" };
    }
    return { ok: true, value };
  }
  const left = evaluateAst(node.left, env, randomValue);
  if (!left.ok) return left;
  const right = evaluateAst(node.right, env, randomValue);
  if (!right.ok) return right;
  let value: number;
  if (node.op === "+") {
    value = left.value + right.value;
  } else if (node.op === "-") {
    value = left.value - right.value;
  } else if (node.op === "*") {
    value = left.value * right.value;
  } else if (node.op === "/") {
    if (right.value === 0) {
      return { ok: false, error: "除数不能为 0", code: "division-by-zero" };
    }
    value = left.value / right.value;
  } else {
    if (right.value === 0) {
      return { ok: false, error: "取余的除数不能为 0", code: "division-by-zero" };
    }
    value = left.value % right.value;
  }
  if (!Number.isFinite(value)) {
    return { ok: false, error: "计算结果不是有限数", code: "non-finite" };
  }
  return { ok: true, value };
}

/**
 * 仅做编译期词法+语法+白名单+深度检查；不因 100 / width 这类潜在除零在静态期拒绝。
 */
export function validateGkdCoordinateExpression(
  raw: GkdCoordValue,
): { ok: true } | { ok: false; error: string } {
  const compiled = compileExpression(raw);
  if (compiled.ok) return { ok: true };
  return { ok: false, error: compiled.error };
}

export function evaluateGkdCoordinateExpression(
  raw: GkdCoordValue,
  env: GkdCoordinateEnv,
): { ok: true; value: number } | { ok: false; error: string; code: EvalCode } {
  if (typeof raw === "number" && !Number.isFinite(raw)) {
    return {
      ok: false,
      error: "数字必须是有限数（不能是 NaN 或 Infinity）",
      code: "non-finite",
    };
  }
  const compiled = compileExpression(raw);
  if (!compiled.ok) {
    return { ok: false, error: compiled.error, code: "syntax" };
  }
  const randomValue = env.random !== undefined ? env.random : Math.random();
  return evaluateAst(compiled.ast, env, randomValue);
}

const POSITION_KEYS: readonly (keyof GkdPosition)[] = [
  "left",
  "top",
  "right",
  "bottom",
  "x",
  "y",
];

function readPositionValue(position: GkdPosition, key: keyof GkdPosition): GkdCoordValue | undefined {
  return position[key];
}

/**
 * 求值一个 GKD Position 对象为屏幕像素坐标。
 * 水平优先级 left > right > x，垂直优先级 top > bottom > y；
 * 先对所有已填键做编译校验（含被遮盖键），缺任一轴直接报错。
 */
export function evaluateGkdPosition(
  position: GkdPosition,
  env: GkdCoordinateEnv,
): { ok: true; x: number; y: number; inBounds: boolean } | { ok: false; error: string; field: string } {
  for (let i = 0; i < POSITION_KEYS.length; i += 1) {
    const key = POSITION_KEYS[i];
    const value = readPositionValue(position, key);
    if (value === undefined) continue;
    const compiled = compileExpression(value);
    if (!compiled.ok) {
      return { ok: false, error: `${key} 坐标表达式不合法：${compiled.error}`, field: key };
    }
  }

  let horizontalKey: keyof GkdPosition | null = null;
  if (readPositionValue(position, "left") !== undefined) {
    horizontalKey = "left";
  } else if (readPositionValue(position, "right") !== undefined) {
    horizontalKey = "right";
  } else if (readPositionValue(position, "x") !== undefined) {
    horizontalKey = "x";
  }
  if (horizontalKey === null) {
    return { ok: false, error: "缺少水平坐标（left/right/x 至少一项）", field: "x" };
  }

  let verticalKey: keyof GkdPosition | null = null;
  if (readPositionValue(position, "top") !== undefined) {
    verticalKey = "top";
  } else if (readPositionValue(position, "bottom") !== undefined) {
    verticalKey = "bottom";
  } else if (readPositionValue(position, "y") !== undefined) {
    verticalKey = "y";
  }
  if (verticalKey === null) {
    return { ok: false, error: "缺少垂直坐标（top/bottom/y 至少一项）", field: "y" };
  }

  const horizontal = evaluateGkdCoordinateExpression(
    readPositionValue(position, horizontalKey) as GkdCoordValue,
    env,
  );
  if (!horizontal.ok) {
    return { ok: false, error: `${horizontalKey}：${horizontal.error}`, field: horizontalKey };
  }
  const vertical = evaluateGkdCoordinateExpression(
    readPositionValue(position, verticalKey) as GkdCoordValue,
    env,
  );
  if (!vertical.ok) {
    return { ok: false, error: `${verticalKey}：${vertical.error}`, field: verticalKey };
  }

  let x: number;
  if (horizontalKey === "left") {
    x = env.left + horizontal.value;
  } else if (horizontalKey === "right") {
    x = env.right - horizontal.value;
  } else {
    x = horizontal.value;
  }

  let y: number;
  if (verticalKey === "top") {
    y = env.top + vertical.value;
  } else if (verticalKey === "bottom") {
    y = env.bottom - vertical.value;
  } else {
    y = vertical.value;
  }

  if (!Number.isFinite(x) || !Number.isFinite(y)) {
    return { ok: false, error: "坐标计算结果不是有限数", field: horizontalKey };
  }

  const inBounds = x >= 0 && y >= 0 && x <= env.screenWidth && y <= env.screenHeight;
  return { ok: true, x, y, inBounds };
}

export type SwipeDirection = "up" | "down" | "left" | "right" | "custom";

export interface GkdSwipeEvaluation {
  ok: true;
  startX: number;
  startY: number;
  endX: number;
  endY: number;
  startInBounds: boolean;
  endInBounds: boolean;
  inBounds: boolean;
  distancePx: number;
  direction: SwipeDirection;
  isPressOnly: boolean;
}

export interface GkdSwipeEvaluationError {
  ok: false;
  error: string;
  field?: string;
}

/**
 * 判断轨迹点是否落入系统边缘手势区（左右 10% / 顶底 8%）。
 */
export function isSwipePointInSystemEdgeZone(
  x: number,
  y: number,
  screenWidth: number,
  screenHeight: number,
): boolean {
  const edgeX = screenWidth * 0.1;
  const edgeY = screenHeight * 0.08;
  return (
    x < edgeX ||
    x > screenWidth - edgeX ||
    y < edgeY ||
    y > screenHeight - edgeY
  );
}

/** 8 方位扇区阈值：tan(22.5°) = sqrt(2) - 1 ≈ 0.4142；超过该斜率判为斜线 custom。 */
const CARDINAL_AXIS_TAN = Math.SQRT2 - 1;

function computeDirection(dx: number, dy: number): SwipeDirection {
  const absX = Math.abs(dx);
  const absY = Math.abs(dy);
  if (absX === 0 && absY === 0) return "custom";
  if (absX > absY) {
    if (absY > absX * CARDINAL_AXIS_TAN) return "custom";
    return dx > 0 ? "right" : "left";
  }
  if (absY > absX) {
    if (absX > absY * CARDINAL_AXIS_TAN) return "custom";
    return dy > 0 ? "down" : "up";
  }
  return "custom";
}

/**
 * 求值 GKD SwipeArg。duration 必须正整数；end 省略时回退为原地按压；
 * end 存在但求值失败时绝不回退到 start，直接返回失败。
 */
export function evaluateGkdSwipeArg(
  swipeArg: GkdSwipeArg,
  env: GkdCoordinateEnv,
): GkdSwipeEvaluation | GkdSwipeEvaluationError {
  if (!Number.isSafeInteger(swipeArg.duration) || swipeArg.duration <= 0) {
    return { ok: false, error: "duration 必须是正整数（> 0）", field: "duration" };
  }

  const start = evaluateGkdPosition(swipeArg.start, env);
  if (!start.ok) {
    return { ok: false, error: `起点不合法：${start.error}`, field: `start.${start.field}` };
  }

  const isPressOnly = swipeArg.end === undefined || swipeArg.end === null;
  let endX = start.x;
  let endY = start.y;
  let endInBounds = start.inBounds;
  if (!isPressOnly) {
    const end = evaluateGkdPosition(swipeArg.end as GkdPosition, env);
    if (!end.ok) {
      return { ok: false, error: `终点不合法：${end.error}`, field: `end.${end.field}` };
    }
    endX = end.x;
    endY = end.y;
    endInBounds = end.inBounds;
  }

  const dx = endX - start.x;
  const dy = endY - start.y;
  const distancePx = Math.sqrt(dx * dx + dy * dy);
  const direction = computeDirection(dx, dy);
  const inBounds = start.inBounds && endInBounds;

  return {
    ok: true,
    startX: start.x,
    startY: start.y,
    endX,
    endY,
    startInBounds: start.inBounds,
    endInBounds,
    inBounds,
    distancePx,
    direction,
    isPressOnly,
  };
}

/** 保留最多 2 位小数并去掉末尾无意义零，如 0.50 -> "0.5"、0 -> "0"。 */
export function formatRatioNumber(ratio: number): string {
  const fixed = ratio.toFixed(2);
  return String(parseFloat(fixed));
}

function ratioExpression(base: string, ratio: number): string {
  return `${base} * ${formatRatioNumber(ratio)}`;
}

type PresetDirection = "up" | "down" | "left" | "right";

/**
 * 生成某方向的标准预设滑动草稿：screen 用 x/y 键，node 用 left/top 键；
 * 严禁产出 null 键。
 */
export function buildPresetSwipeDraft(
  direction: PresetDirection,
  anchor: "screen" | "node",
  duration?: number,
): SwipeDraftConfig {
  const resolvedDuration = duration === undefined ? (anchor === "screen" ? 280 : 200) : duration;

  const horizontalBase = anchor === "screen" ? "screenWidth" : "width";
  const verticalBase = anchor === "screen" ? "screenHeight" : "height";
  const horizontalKey: keyof GkdPosition = anchor === "screen" ? "x" : "left";
  const verticalKey: keyof GkdPosition = anchor === "screen" ? "y" : "top";

  let startHorizontal: number;
  let startVertical: number;
  let endHorizontal: number;
  let endVertical: number;
  if (anchor === "screen") {
    if (direction === "up") {
      startHorizontal = 0.5;
      startVertical = 0.72;
      endHorizontal = 0.5;
      endVertical = 0.28;
    } else if (direction === "down") {
      startHorizontal = 0.5;
      startVertical = 0.28;
      endHorizontal = 0.5;
      endVertical = 0.72;
    } else if (direction === "left") {
      startHorizontal = 0.82;
      startVertical = 0.5;
      endHorizontal = 0.18;
      endVertical = 0.5;
    } else {
      startHorizontal = 0.18;
      startVertical = 0.5;
      endHorizontal = 0.82;
      endVertical = 0.5;
    }
  } else if (direction === "up") {
    startHorizontal = 0.5;
    startVertical = 0.82;
    endHorizontal = 0.5;
    endVertical = 0.18;
  } else if (direction === "down") {
    startHorizontal = 0.5;
    startVertical = 0.18;
    endHorizontal = 0.5;
    endVertical = 0.82;
  } else if (direction === "left") {
    startHorizontal = 0.82;
    startVertical = 0.5;
    endHorizontal = 0.18;
    endVertical = 0.5;
  } else {
    startHorizontal = 0.18;
    startVertical = 0.5;
    endHorizontal = 0.82;
    endVertical = 0.5;
  }

  const start: GkdPosition = {};
  const end: GkdPosition = {};
  start[horizontalKey] = ratioExpression(horizontalBase, startHorizontal);
  start[verticalKey] = ratioExpression(verticalBase, startVertical);
  end[horizontalKey] = ratioExpression(horizontalBase, endHorizontal);
  end[verticalKey] = ratioExpression(verticalBase, endVertical);

  return { anchor, direction, start, end, duration: resolvedDuration };
}

/** 将截图像素点转换为两位小数正向比例表达式对象（无 null 键）。 */
export function pixelsToSwipeArg(
  points: { startX: number; startY: number; endX: number; endY: number },
  anchor: "screen" | "node",
  env: GkdCoordinateEnv,
  duration: number,
): GkdSwipeArg {
  const toExpression = (pixel: number, axis: "x" | "y"): string => {
    if (anchor === "screen") {
      const size = axis === "x" ? env.screenWidth : env.screenHeight;
      const base = axis === "x" ? "screenWidth" : "screenHeight";
      const ratio = size === 0 ? 0 : pixel / size;
      return ratioExpression(base, ratio);
    }
    const origin = axis === "x" ? env.left : env.top;
    const size = axis === "x" ? env.width : env.height;
    const base = axis === "x" ? "width" : "height";
    const ratio = size === 0 ? 0 : (pixel - origin) / size;
    return ratioExpression(base, ratio);
  };

  const startXExpr = toExpression(points.startX, "x");
  const startYExpr = toExpression(points.startY, "y");
  const endXExpr = toExpression(points.endX, "x");
  const endYExpr = toExpression(points.endY, "y");

  if (anchor === "screen") {
    return {
      start: { x: startXExpr, y: startYExpr },
      end: { x: endXExpr, y: endYExpr },
      duration,
    };
  }
  return {
    start: { left: startXExpr, top: startYExpr },
    end: { left: endXExpr, top: endYExpr },
    duration,
  };
}

const SCREEN_AXIS_KEYS: Record<string, true> = { x: true, y: true };
const NODE_AXIS_KEYS: Record<string, true> = { left: true, top: true };
const REVERSE_AXIS_KEYS: Record<string, true> = { right: true, bottom: true };
const SCREEN_VARIABLES: Record<string, true> = { screenWidth: true, screenHeight: true };
const NODE_VARIABLES: Record<string, true> = {
  width: true,
  height: true,
  left: true,
  top: true,
  right: true,
  bottom: true,
};

function extractExpressionVariables(raw: GkdCoordValue): string[] {
  if (typeof raw !== "string") return [];
  const names: string[] = [];
  let index = 0;
  const length = raw.length;
  while (index < length) {
    const code = raw.charCodeAt(index);
    if (isIdentifierStart(code)) {
      const start = index;
      index += 1;
      while (index < length && isIdentifierPart(raw.charCodeAt(index))) {
        index += 1;
      }
      names.push(raw.slice(start, index));
    } else {
      index += 1;
    }
  }
  return names;
}

/**
 * 根据 start/end 使用的键与表达式变量判定坐标基准：
 * screen（纯 x/y 且引用 screenWidth/screenHeight 或常量）、
 * node（纯 left/top）、custom（跨轴混搭、含 right/bottom 或混合变量）。
 */
export function detectSwipeAnchor(swipeArg: GkdSwipeArg): SwipeCoordinateAnchor {
  const positions: GkdPosition[] = [swipeArg.start];
  if (swipeArg.end !== undefined && swipeArg.end !== null) {
    positions.push(swipeArg.end);
  }

  let hasScreenAxis = false;
  let hasNodeAxis = false;
  let hasReverseAxis = false;
  let usesScreenVar = false;
  let usesNodeVar = false;

  for (let p = 0; p < positions.length; p += 1) {
    const position = positions[p];
    for (let i = 0; i < POSITION_KEYS.length; i += 1) {
      const key = POSITION_KEYS[i];
      const value = position[key];
      if (value === undefined) continue;
      if (SCREEN_AXIS_KEYS[key] === true) {
        hasScreenAxis = true;
      } else if (NODE_AXIS_KEYS[key] === true) {
        hasNodeAxis = true;
      } else if (REVERSE_AXIS_KEYS[key] === true) {
        hasReverseAxis = true;
      }
      const variables = extractExpressionVariables(value);
      for (let v = 0; v < variables.length; v += 1) {
        const name = variables[v];
        if (SCREEN_VARIABLES[name] === true) {
          usesScreenVar = true;
        } else if (NODE_VARIABLES[name] === true) {
          usesNodeVar = true;
        }
      }
    }
  }

  if (hasReverseAxis) return "custom";
  if (hasScreenAxis && hasNodeAxis) return "custom";
  if (usesScreenVar && usesNodeVar) return "custom";
  if (hasScreenAxis) {
    return usesNodeVar ? "custom" : "screen";
  }
  if (hasNodeAxis) {
    return usesScreenVar ? "custom" : "node";
  }
  return "custom";
}

function normalizeValue(value: unknown): unknown {
  if (value === null) return null;
  if (Array.isArray(value)) {
    const items: unknown[] = [];
    for (let i = 0; i < value.length; i += 1) {
      items.push(normalizeValue(value[i]));
    }
    return items;
  }
  if (typeof value === "object") {
    const source = value as Record<string, unknown>;
    const keys = Object.keys(source).sort();
    const output: Record<string, unknown> = {};
    for (let i = 0; i < keys.length; i += 1) {
      const key = keys[i];
      const item = source[key];
      if (item === undefined) continue;
      output[key] = normalizeValue(item);
    }
    return output;
  }
  if (typeof value === "number") {
    if (Object.is(value, -0)) return 0;
    return value;
  }
  if (typeof value === "string") {
    return value.trim();
  }
  return value;
}

/** 稳定规范化 swipeArg 供去重指纹比较：对象键排序、丢弃 undefined、字符串去首尾空白。 */
export function normalizeSwipeArgForCompare(swipeArg: unknown): unknown {
  return normalizeValue(swipeArg);
}
