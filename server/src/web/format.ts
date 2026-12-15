// Text helpers for the dashboard. Pure functions, so tests can check them without React.
// - Times are shown in Vietnam time (Asia/Ho_Chi_Minh), like the tablet (AppClock).
// - Words are the same as the tablet's parent mode (ParentFormat.kt, SubjectLabel.kt, LessonReviewScreen.kt).

import type { z } from "zod";
import type {
  Animal,
  AnswerSource,
  AppEventKind,
  AttemptSource,
  HelpReason,
  MathItem,
  Outcome,
  PhotoKind,
  QuestionStatus,
  QuestionType,
  ReviewOrigin,
  Subject,
  Verdict,
} from "../shared/api";
import { parseMarkup } from "../shared/english-level";
import type { FlagCategory } from "../shared/web-api";

export type SubjectValue = z.infer<typeof Subject>;
export type QuestionTypeValue = z.infer<typeof QuestionType>;
export type HelpReasonValue = z.infer<typeof HelpReason>;
export type OutcomeValue = z.infer<typeof Outcome>;
export type QuestionStatusValue = z.infer<typeof QuestionStatus>;

export const VN_ZONE = "Asia/Ho_Chi_Minh";

// ---------- Time ----------

const PARTS = new Intl.DateTimeFormat("en-GB", {
  timeZone: VN_ZONE,
  year: "numeric",
  month: "2-digit",
  day: "2-digit",
  hour: "2-digit",
  minute: "2-digit",
  hourCycle: "h23",
});

interface VnParts {
  year: string;
  month: string;
  day: string;
  hour: string;
  minute: string;
}

function vnParts(date: Date): VnParts {
  const parts: Record<string, string> = {};
  for (const part of PARTS.formatToParts(date)) parts[part.type] = part.value;
  return {
    year: parts.year ?? "",
    month: parts.month ?? "",
    day: parts.day ?? "",
    hour: parts.hour ?? "",
    minute: parts.minute ?? "",
  };
}

/** The Vietnam date "YYYY-MM-DD" of an instant. */
export function vnDay(date: Date): string {
  const p = vnParts(date);
  return `${p.year}-${p.month}-${p.day}`;
}

/** Today in Vietnam, "YYYY-MM-DD". */
export function vnToday(now: Date = new Date()): string {
  return vnDay(now);
}

/** "YYYY-MM-DD" + n days. Uses UTC math, so there is no DST problem. */
export function addDays(day: string, n: number): string {
  const [y, m, d] = day.split("-").map(Number);
  const date = new Date(Date.UTC(y ?? 1970, (m ?? 1) - 1, (d ?? 1) + n));
  return date.toISOString().slice(0, 10);
}

/** "2026-11-09" → "09/11". */
export function formatDay(day: string): string {
  const [, m, d] = day.split("-");
  return `${d}/${m}`;
}

/** "14:05 11/11" in Vietnam time. Another year: "14:05 11/11/2025". */
export function formatTimeDate(iso: string, now: Date = new Date()): string {
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return "";
  const p = vnParts(date);
  const sameYear = p.year === vnParts(now).year;
  return `${p.hour}:${p.minute} ${p.day}/${p.month}${sameYear ? "" : `/${p.year}`}`;
}

/** "11/11 14:05" in Vietnam time (day first). Another year: "11/11/2025 14:05". */
export function formatDayTime(iso: string, now: Date = new Date()): string {
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return "";
  const p = vnParts(date);
  const sameYear = p.year === vnParts(now).year;
  return `${p.day}/${p.month}${sameYear ? "" : `/${p.year}`} ${p.hour}:${p.minute}`;
}

/** "Hôm nay 14:05", "Hôm qua 09:10", or "14:05 11/11". */
export function formatWhen(iso: string, now: Date = new Date()): string {
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return "";
  const day = vnDay(date);
  const p = vnParts(date);
  const today = vnToday(now);
  if (day === today) return `Hôm nay ${p.hour}:${p.minute}`;
  if (day === addDays(today, -1)) return `Hôm qua ${p.hour}:${p.minute}`;
  return formatTimeDate(iso, now);
}

/** "vừa xong", "5 phút trước", "3 giờ trước", "2 ngày trước". */
export function formatAgo(iso: string, now: Date = new Date()): string {
  const ms = now.getTime() - new Date(iso).getTime();
  if (Number.isNaN(ms)) return "";
  const minutes = Math.floor(ms / 60_000);
  if (minutes < 1) return "vừa xong";
  if (minutes < 60) return `${minutes} phút trước`;
  const hours = Math.floor(minutes / 60);
  if (hours < 24) return `${hours} giờ trước`;
  return `${Math.floor(hours / 24)} ngày trước`;
}

/** Minutes between two instants, as "25 phút". Null when the session is not finished. */
export function formatDuration(startIso: string, endIso: string | null): string | null {
  if (endIso === null) return null;
  const ms = new Date(endIso).getTime() - new Date(startIso).getTime();
  if (Number.isNaN(ms) || ms < 0) return null;
  const minutes = Math.round(ms / 60_000);
  return minutes < 1 ? "dưới 1 phút" : `${minutes} phút`;
}

// ---------- Numbers and money (copy of ParentFormat.kt) ----------

/** The exchange rate for the "≈ ...đ" estimate, same as the tablet. */
export const VND_PER_USD = 26_000;

/** 12345 → "12.345" (Vietnamese style). */
export function groupThousands(value: number): string {
  const digits = String(Math.max(0, Math.round(value)));
  return digits.replace(/\B(?=(\d{3})+(?!\d))/g, ".");
}

/** Cost to the cent: "$0.12". More than 0 but less than half a cent: "< $0.01". */
export function formatUsd(microUsd: number): string {
  const micro = Math.max(0, microUsd);
  const cents = Math.floor((micro + 5_000) / 10_000);
  if (micro > 0 && cents === 0) return "< $0.01";
  return `$${Math.floor(cents / 100)}.${String(cents % 100).padStart(2, "0")}`;
}

/** One day of AI costs much less than a dollar, so 4 decimals: "$0.0012". */
export function formatUsdPrecise(microUsd: number): string {
  const micro = Math.max(0, microUsd);
  const units = Math.floor((micro + 50) / 100);
  if (micro > 0 && units === 0) return "< $0.0001";
  return `$${Math.floor(units / 10_000)}.${String(units % 10_000).padStart(4, "0")}`;
}

/** "≈ 3.100đ": the cost in đồng, rounded to 100 đ. */
export function formatVnd(microUsd: number): string {
  const micro = Math.max(0, microUsd);
  const hundreds = Math.floor((micro * VND_PER_USD + 50_000_000) / 100_000_000);
  if (micro > 0 && hundreds === 0) return "< 100đ";
  return `≈ ${groupThousands(hundreds * 100)}đ`;
}

/** 0.4567 → "46%". */
export function formatPercent(ratio: number): string {
  if (!Number.isFinite(ratio)) return "–";
  return `${Math.round(ratio * 100)}%`;
}

// ---------- Labels ----------

/** The Vietnamese name of a school subject, as printed on the Kết nối tri thức books. */
export function subjectLabel(subject: SubjectValue): string {
  switch (subject) {
    case "TIENG_VIET":
      return "Tiếng Việt";
    case "TOAN":
      return "Toán";
    case "TU_NHIEN_XA_HOI":
      return "Tự nhiên và Xã hội";
    case "KHOA_HOC":
      return "Khoa học";
    case "LICH_SU_DIA_LI":
      return "Lịch sử và Địa lí";
    case "DAO_DUC":
      return "Đạo đức";
    case "TIENG_ANH":
      return "Tiếng Anh";
    case "KHAC":
      return "Khác";
  }
}

export const SUBJECTS: readonly SubjectValue[] = [
  "TIENG_VIET",
  "TOAN",
  "TU_NHIEN_XA_HOI",
  "KHOA_HOC",
  "LICH_SU_DIA_LI",
  "DAO_DUC",
  "TIENG_ANH",
  "KHAC",
];

export function reasonText(reason: HelpReasonValue): string {
  switch (reason) {
    case "CANNOT_GRADE":
      return "App không chấm được";
    case "TOO_MANY_TRIES":
      return "Em đã sửa nhiều lần mà chưa đúng";
    case "KID_ASKED":
      return 'Em bấm "Gọi anh/chị"';
    case "UNREADABLE":
      return "App không đọc được ảnh";
    case "REVIEW_EXPLAIN":
      return "Em nhờ giải thích câu ôn bài";
  }
}

export function typeText(type: QuestionTypeValue): string {
  switch (type) {
    case "ARITHMETIC":
      return "phép tính";
    case "FILL_BLANK":
      return "điền vào chỗ trống";
    case "COMPARE":
      return "so sánh";
    case "WORD_PROBLEM":
      return "bài toán có lời văn";
    case "READING":
      return "đọc hiểu";
    case "OTHER":
      return "khác";
  }
}

/** Type name with a capital first letter, for list rows and chart labels. */
export function typeTitle(type: QuestionTypeValue): string {
  const text = typeText(type);
  return text.charAt(0).toUpperCase() + text.slice(1);
}

/** The final result of a check question, in words. */
export function questionResultText(status: QuestionStatusValue, outcome: OutcomeValue | null): string {
  if (status === "CORRECT") {
    switch (outcome) {
      case "FIRST_TRY":
        return "Đúng ngay lần đầu";
      case "AFTER_HINT":
        return "Đúng sau gợi ý";
      case "AFTER_GUIDANCE":
        return "Đúng sau khi được hướng dẫn";
      case "BY_PARENT":
        return "Anh/chị chấm đúng";
      case null:
        return "Đúng";
    }
  }
  switch (status) {
    case "INCORRECT":
      return "Chưa đúng";
    case "NEEDS_HELP":
      return "Cần anh/chị xem";
    case "READ":
      return "Em chưa xác nhận";
    case "CONFIRMED":
      return "Chưa chấm";
    default:
      return "";
  }
}

/** "good", "bad" or "neutral", for the color of a result chip. */
export function resultTone(status: QuestionStatusValue): "good" | "bad" | "neutral" {
  if (status === "CORRECT") return "good";
  if (status === "INCORRECT") return "bad";
  return "neutral";
}

export function attemptSourceText(source: z.infer<typeof AttemptSource>): string {
  return source === "PHOTO" ? "Ảnh" : "Bàn phím số";
}

export function answerSourceText(source: z.infer<typeof AnswerSource>): string {
  switch (source) {
    case "VOICE":
      return "Em nói";
    case "TYPED":
      return "Em gõ";
    case "DONT_KNOW":
      return "Em bấm chưa biết";
    case "CHOICE":
      return "Em bấm chọn";
  }
}

export function verdictText(verdict: z.infer<typeof Verdict> | null): string {
  switch (verdict) {
    case "CORRECT":
      return "Đúng";
    case "INCORRECT":
      return "Chưa đúng";
    case "CANNOT_GRADE":
      return "Không chấm được";
    case null:
      return "Chưa chấm";
  }
}

export function photoKindText(kind: z.infer<typeof PhotoKind>): string {
  switch (kind) {
    case "TASK":
      return "Ảnh đề bài";
    case "ANSWER":
      return "Ảnh bài làm";
    case "FIX":
      return "Ảnh em chụp lại";
  }
}

/**
 * Photo labels counted per kind: "Ảnh đề bài", "Ảnh bài làm 1", "Ảnh bài làm 2".
 * No number when there is only one photo of that kind.
 */
export function photoLabels<T extends { kind: z.infer<typeof PhotoKind> }>(photos: readonly T[]): string[] {
  const totals = new Map<string, number>();
  for (const photo of photos) totals.set(photo.kind, (totals.get(photo.kind) ?? 0) + 1);
  const seen = new Map<string, number>();
  return photos.map((photo) => {
    const n = (seen.get(photo.kind) ?? 0) + 1;
    seen.set(photo.kind, n);
    const name = photoKindText(photo.kind);
    return (totals.get(photo.kind) ?? 0) > 1 ? `${name} ${n}` : name;
  });
}

/** The emoji of the child's friend (CONTRACT.md §20). null = no friend yet: show nothing. */
export function friendEmoji(animal: Animal | null): string | null {
  if (animal === null) return null;
  return FRIEND_EMOJI[animal];
}

const FRIEND_EMOJI: Record<Animal, string> = {
  RAT: "🐭",
  OX: "🐮",
  TIGER: "🐯",
  CAT: "🐱",
  DRAGON: "🐲",
  SNAKE: "🐍",
  HORSE: "🐴",
  GOAT: "🐐",
  MONKEY: "🐵",
  ROOSTER: "🐔",
  DOG: "🐶",
  PIG: "🐷",
};

export function originText(origin: z.infer<typeof ReviewOrigin>): string {
  switch (origin) {
    case "BOOK":
      return "Câu trong sách";
    case "GENERATED":
      return "AI soạn";
    case "PARENT":
      return "Anh/chị thêm";
    case "SIMILAR":
      return "Câu tương tự";
  }
}

export function appEventKindText(kind: z.infer<typeof AppEventKind>): string {
  switch (kind) {
    case "CRASH":
      return "App bị dừng";
    case "NETWORK":
      return "Lỗi mạng";
    case "PHOTO_SAVE":
      return "Lỗi lưu ảnh";
    case "AI_CLIENT":
      return "Lỗi khi gọi AI";
    case "OTHER":
      return "Lỗi khác";
  }
}

/** Short Vietnamese meaning of an AI error code. Unknown codes are shown as they are. */
export function aiErrorText(code: string): string {
  switch (code) {
    case "BUDGET_EXCEEDED":
      return "Hết giới hạn chi tiêu";
    case "AI_RATE_LIMITED":
      return "Gọi AI quá nhanh";
    case "AI_BUSY":
      return "AI đang bận hoặc mất kết nối";
    case "AI_REFUSED":
      return "AI từ chối trả lời";
    case "AI_TRUNCATED":
      return "Câu trả lời của AI bị cắt";
    case "AI_BAD_RESPONSE":
      return "AI trả lời sai dạng";
    case "PHOTO_MISSING":
      return "Thiếu ảnh";
    default:
      return code;
  }
}

/** The decidedBy name the Worker sends for a Grok Bot decision (source "web-bot", CONTRACT.md §21). */
export const BOT_NAME = "Grok Bot";

/** Who made a decision: "web", "Grok Bot" or a device name. */
export function decidedByText(decidedBy: string | null): string {
  if (decidedBy === null) return "";
  if (decidedBy === BOT_NAME) return `bởi ${BOT_NAME}`;
  return decidedBy === "web" ? "trên web" : `trên ${decidedBy}`;
}

// ---------- Grok Bot flags ("Cần anh/chị xem", CONTRACT.md §21) ----------

/** The one place for the flag category words. The lesson page and the variant list both use it. */
export const FLAG_CATEGORY_TEXT: Readonly<Record<FlagCategory, string>> = {
  OFFENSIVE: "Xúc phạm",
  ABSURD: "Phi lý",
  UNETHICAL: "Sai đạo đức",
  ILLEGAL: "Phạm luật",
  UNSURE: "Bot không chắc",
  TOO_MANY_EDITS: "Phải sửa nhiều",
};

/** The categories in the order of the radio list. */
export const FLAG_CATEGORIES: readonly FlagCategory[] = ["OFFENSIVE", "ABSURD", "UNETHICAL", "ILLEGAL", "UNSURE", "TOO_MANY_EDITS"];

// ---------- Math (copy of the helpers in ParentViewModel.kt) ----------

type MathItemValue = z.infer<typeof MathItem>;

export const MATH_TYPES: readonly QuestionTypeValue[] = ["ARITHMETIC", "FILL_BLANK", "COMPARE"];

/** One readable line: "27 + 18 = 45", or "45 > 38" for COMPARE. */
export function mathLine(item: MathItemValue, type: QuestionTypeValue): string {
  const left = item.left.trim();
  const op = item.op.trim();
  const right = item.right.trim();
  if (type === "COMPARE" || item.blank === "OP") return `${left} ${op} ${right}`;
  return `${left} ${op} ${right} = ${item.result.trim()}`;
}

/** The value in the blank the child writes ("" when there is no blank). */
export function blankValue(item: MathItemValue): string {
  switch (item.blank) {
    case "LEFT":
      return item.left;
    case "OP":
      return item.op;
    case "RIGHT":
      return item.right;
    case "RESULT":
      return item.result;
    case "NONE":
      return "";
  }
}

/** True when a math line has a part of text worth showing (not all empty). */
export function hasMath(item: MathItemValue): boolean {
  return [item.left, item.op, item.right, item.result].some((part) => part.trim() !== "");
}

// ---------- English markup (CONTRACT.md §19) ----------

/**
 * Review text without the English markup, for places that show it as plain text.
 * - {en:x} → x, {nghe:x} → 🎧 x, {chon:a|b} → [a / b].
 * - A brace that is not valid markup stays as it is.
 * - The lesson editor does not use this: the parent edits the raw text.
 */
export function stripMarkup(text: string): string {
  return parseMarkup(text)
    .map((part) => {
      switch (part.kind) {
        case "plain":
          return part.text;
        case "en":
          return part.text;
        case "nghe":
          return `🎧 ${part.text}`;
        case "chon":
          return `[${part.options.join(" / ")}]`;
      }
    })
    .join("");
}
