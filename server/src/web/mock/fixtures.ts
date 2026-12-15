// Fake data for the mock mode. Typed with the zod types, and a test parses every answer with the
// real schemas (test/web/mock.test.ts), so the fake data cannot drift from the contract.

import type { z } from "zod";
import type { ReviewItemDto, SimilarItem } from "../../shared/api";
import type {
  AiUsageReport,
  AppEventList,
  CheckSessionDetail,
  DeviceInfo,
  HelpDetail,
  LessonDetail,
  ProfileList,
  ReviewSessionDetail,
  RewardDto,
  RewardGrantRow,
  SessionSummary,
  Stats,
  WebReviewVariant,
  WebRole,
} from "../../shared/web-api";
import { addDays, vnToday } from "../format";

type Device = z.infer<typeof DeviceInfo>;
type Session = z.infer<typeof SessionSummary>;
type CheckDetail = z.infer<typeof CheckSessionDetail>;
type ReviewDetail = z.infer<typeof ReviewSessionDetail>;
type StatsValue = z.infer<typeof Stats>;
type LessonDetailValue = z.infer<typeof LessonDetail>;
type HelpDetailValue = z.infer<typeof HelpDetail>;
type AiUsageValue = z.infer<typeof AiUsageReport>;
type AppEventsValue = z.infer<typeof AppEventList>;
type ReviewItem = z.infer<typeof ReviewItemDto>;
type WebReviewVariantValue = z.infer<typeof WebReviewVariant>;
/** A reward as the server stores it (archived ones are not listed). */
export type MockReward = z.infer<typeof RewardDto> & { archivedAt: string | null };
/** A grant as the server stores it (with the child's profile id). */
export type MockGrant = z.infer<typeof RewardGrantRow> & { profileId: string };

const MINUTE = 60_000;

function ago(minutes: number, now: number): string {
  return new Date(now - minutes * MINUTE).toISOString();
}

/** A placeholder photo as an SVG data URL (no network). */
export function fakePhoto(text: string, hue: number): string {
  const svg =
    `<svg xmlns="http://www.w3.org/2000/svg" width="600" height="800" viewBox="0 0 600 800">` +
    `<rect width="600" height="800" fill="hsl(${hue} 40% 92%)"/>` +
    `<g stroke="hsl(${hue} 30% 70%)" stroke-width="3">` +
    Array.from({ length: 14 }, (_, i) => `<line x1="40" x2="560" y1="${120 + i * 48}" y2="${120 + i * 48}"/>`).join("") +
    `</g><text x="300" y="80" font-family="system-ui,sans-serif" font-size="40" text-anchor="middle" fill="hsl(${hue} 40% 30%)">${text}</text></svg>`;
  return `data:image/svg+xml;charset=utf-8,${encodeURIComponent(svg)}`;
}

/** This photo id answers 404 in the mock, to show "Ảnh đã hết hạn". */
export const EXPIRED_PHOTO_URL = "/api/web/photos/mock-expired";

export interface MockDb {
  loggedIn: boolean;
  /** "bot" after the email + password login (Grok Bot, CONTRACT.md §21). */
  role: WebRole;
  email: string;
  profiles: z.infer<typeof ProfileList>["profiles"];
  devices: Device[];
  sessions: Record<string, Session[]>;
  checkSessions: Record<string, CheckDetail>;
  reviewSessions: Record<string, ReviewDetail>;
  stats: Record<string, StatsValue>;
  lessons: Record<string, LessonDetailValue>;
  help: Record<string, HelpDetailValue>;
  aiUsage: AiUsageValue;
  appEvents: AppEventsValue;
  rewards: MockReward[];
  grants: MockGrant[];
  /** Lessons whose approve answers 409 (the tablet decided first). */
  tabletWins: Set<string>;
  /** Help requests whose first regrade answers applied: false. */
  regradeFailsOnce: Set<string>;
  /** Lessons whose first "Tạo câu tương tự" answers 503 AI_BUSY. */
  similarFailsOnce: Set<string>;
  /** Canned "Tạo câu tương tự" answers per lesson, used in turn. Other lessons get a made-up item. */
  similarItems: Record<string, z.infer<typeof SimilarItem>[]>;
  seq: number;
}

function mondayOf(day: string): string {
  const [y, m, d] = day.split("-").map(Number);
  const weekday = new Date(Date.UTC(y ?? 1970, (m ?? 1) - 1, d ?? 1)).getUTCDay(); // 0 = Sunday
  return addDays(day, -((weekday + 6) % 7));
}

function makeSessions(prefix: string, count: number, now: number): Session[] {
  return Array.from({ length: count }, (_, i): Session => {
    const kind = i % 3 === 1 ? "REVIEW" : "CHECK";
    const started = now - (i * 26 + 3) * 60 * MINUTE;
    const total = kind === "CHECK" ? 4 + (i % 4) : 5 + (i % 3);
    const notRight = i % 4 === 0 ? 1 : 0;
    const afterHelp = i % 2;
    return {
      kind,
      id: i === 0 ? `${prefix}-cs-1` : i === 1 ? `${prefix}-rs-1` : `${prefix}-s${i}`,
      startedAt: new Date(started).toISOString(),
      completedAt: i === 2 ? null : new Date(started + (12 + (i % 5) * 6) * MINUTE).toISOString(),
      total,
      firstTry: total - afterHelp - notRight,
      afterHelp,
      notRight,
    };
  });
}

function makeStats(seed: number, today: string): StatsValue {
  const thisMonday = mondayOf(today);
  const weekly: StatsValue["weekly"] = [];
  for (let w = 7; w >= 0; w--) {
    const week = addDays(thisMonday, -7 * w);
    weekly.push({ week, subject: "TOAN", firstTry: 10 + ((w + seed) % 5), afterHelp: 3, byParent: w % 3 === 0 ? 1 : 0, wrong: 1 + ((w * seed) % 4) });
    if (w !== 3) {
      weekly.push({ week, subject: "TIENG_VIET", firstTry: 5 + (w % 3), afterHelp: 2 + (w % 2), byParent: 1, wrong: (w + seed) % 3 });
    }
    if (w < 4) weekly.push({ week, subject: "KHAC", firstTry: 2, afterHelp: 1, byParent: 0, wrong: w % 2 });
  }
  const studyMinutesDaily: StatsValue["studyMinutesDaily"] = [];
  for (let d = 0; d < 56; d++) {
    const day = addDays(today, -d);
    const weekday = new Date(`${day}T00:00:00Z`).getUTCDay();
    if (weekday === 0 || (d + seed) % 7 === 3) continue;
    studyMinutesDaily.push({ day, minutes: Math.min(60, 12 + ((d * 7 + seed * 5) % 35)) });
  }
  return {
    streakDays: 4 + seed,
    weekly,
    weakTypes: [
      { type: "WORD_PROBLEM", total: 24, wrong: 9 },
      { type: "FILL_BLANK", total: 40, wrong: 6 },
      { type: "ARITHMETIC", total: 120, wrong: 8 },
      { type: "READING", total: 30, wrong: 7 },
      { type: "COMPARE", total: 18, wrong: 1 },
    ],
    weakLessons: [
      { lessonId: "l4", title: "Bài 5: Em có xinh tươi không?", subject: "TIENG_VIET", total: 14, wrong: 5 },
      { lessonId: "l9", title: "Phép nhân trong phạm vi 100", subject: "TOAN", total: 20, wrong: 3 },
      { lessonId: "l8", title: "Các mùa trong năm", subject: "TU_NHIEN_XA_HOI", total: 8, wrong: 0 },
    ],
    topWrong: [
      { kind: "CHECK", text: "Một cửa hàng có 45 kg gạo, đã bán 18 kg. Hỏi còn lại bao nhiêu ki-lô-gam gạo?", wrongAttempts: 4, lastAt: new Date(Date.now() - 2 * 24 * 60 * MINUTE).toISOString() },
      { kind: "REVIEW", text: "Vì sao voi con muốn mình giống bạn hươu?", wrongAttempts: 3, lastAt: new Date(Date.now() - 26 * 60 * MINUTE).toISOString() },
      { kind: "CHECK", text: "36 + 27 = ?", wrongAttempts: 3, lastAt: new Date(Date.now() - 50 * MINUTE).toISOString() },
    ],
    reliability: { questions: 232, readFixedByKid: 11, cannotGrade: 4, unreadable: 2 },
    studyMinutesDaily,
  };
}

function reviewItem(lessonId: string, profileId: string, position: number, question: string, answer: string): ReviewItem {
  return {
    id: `${lessonId}-i${position}`,
    lessonId,
    profileId,
    position,
    question,
    answer,
    hint: "",
    criteria: "",
    sourceQuote: "",
    origin: "BOOK",
    box: 1,
    dueDate: null,
    lastResultCorrect: null,
    createdOrder: position,
  };
}

function variant(
  itemId: string,
  position: number,
  question: string,
  answer: string,
  status: WebReviewVariantValue["status"],
  createdAt: string,
): WebReviewVariantValue {
  return {
    id: `${itemId}-v${position}`,
    itemId,
    position,
    question,
    answer,
    hint: "",
    criteria: "",
    status,
    createdAt,
    decidedAt: status === "PENDING" ? null : createdAt,
  };
}

export function createMockDb(now: number = Date.now()): MockDb {
  const today = vnToday(new Date(now));
  const todayEpoch = Date.parse(`${today}T00:00:00Z`) / 86_400_000;
  // p1 has picked a friend on the tablet (CONTRACT.md §20); p2 has not yet.
  const profiles: MockDb["profiles"] = [
    { id: "p1", nickname: "Bé lớp 2", grade: 2, animal: "TIGER", color: "ORANGE" },
    { id: "p2", nickname: "Bé lớp 4", grade: 4, animal: null, color: null },
  ];

  const lessonSummary = (id: string, profileIndex: 0 | 1, extra: Partial<LessonDetailValue["lesson"]>): LessonDetailValue["lesson"] => {
    const profile = profiles[profileIndex] ?? { id: "p1", nickname: "Bé lớp 2", grade: 2, animal: null, color: null };
    return {
      id,
      profileId: profile.id,
      nickname: profile.nickname,
      subject: "TIENG_VIET",
      title: "",
      status: "PENDING_REVIEW",
      extracted: true,
      submittedAt: ago(90, now),
      pageCount: 2,
      itemCount: 0,
      sourceText: "",
      reviewedAt: null,
      decidedBy: null,
      ...extra,
    };
  };

  const lessons: Record<string, LessonDetailValue> = {
    l1: {
      lesson: lessonSummary("l1", 0, {
        title: "Bài 5: Em có xinh tươi không?",
        itemCount: 3,
        sourceText:
          "Voi con thấy hươu có đôi sừng rất đẹp. Voi con muốn mình cũng có sừng như hươu. Nó nhặt hai cành cây khô gắn lên đầu…\nCuối cùng voi con hiểu ra: mình đẹp nhất khi là chính mình.",
      }),
      pages: [
        { id: "l1-p1", url: fakePhoto("Trang 1", 30) },
        { id: "l1-p2", url: fakePhoto("Trang 2", 30) },
      ],
      draft: {
        imageQuality: "CLEAR",
        items: [
          {
            id: "d-1",
            question: "Vì sao voi con muốn mình giống bạn hươu?",
            answer: "Vì voi con thấy hươu có đôi sừng đẹp.",
            hint: "Em đọc lại câu đầu của bài.",
            criteria: "Nói được ý: hươu có sừng đẹp.",
            sourceQuote: "Voi con thấy hươu có đôi sừng rất đẹp.",
            origin: "BOOK",
          },
          {
            id: "d-2",
            question: "Cuối bài, voi con hiểu ra điều gì?",
            answer: "Voi con đẹp nhất khi là chính mình.",
            hint: "Em đọc câu cuối của bài.",
            criteria: "Nói được ý: đẹp nhất khi là chính mình.",
            sourceQuote: "mình đẹp nhất khi là chính mình",
            origin: "BOOK",
          },
          {
            id: "d-3",
            question: "Voi con đã gắn gì lên đầu?",
            answer: "Hai cành cây khô.",
            hint: "Em tìm câu nói về cành cây.",
            criteria: "Nói được: cành cây khô.",
            sourceQuote: "Nó nhặt hai cành cây khô gắn lên đầu",
            origin: "GENERATED",
          },
        ],
      },
      items: [],
    },
    l2: {
      lesson: lessonSummary("l2", 1, { subject: "KHAC", extracted: false, pageCount: 1, submittedAt: ago(30, now) }),
      pages: [{ id: "l2-p1", url: fakePhoto("Ảnh mờ", 0) }],
      draft: null,
      items: [],
    },
    l3: {
      lesson: lessonSummary("l3", 1, { subject: "KHOA_HOC", title: "Nước và không khí", itemCount: 1, pageCount: 1, submittedAt: ago(10, now) }),
      pages: [{ id: "l3-p1", url: fakePhoto("Khoa học", 200) }],
      draft: {
        imageQuality: "BLURRY",
        items: [
          {
            id: "d-9",
            question: "Nước có những tính chất nào?",
            answer: "Không màu, không mùi, không vị.",
            hint: "",
            criteria: "",
            sourceQuote: "Nước không màu, không mùi, không vị",
            origin: "BOOK",
          },
        ],
      },
      items: [],
    },
    l4: {
      lesson: lessonSummary("l4", 0, {
        title: "Phép nhân trong phạm vi 100",
        subject: "TOAN",
        status: "READY",
        itemCount: 4,
        pageCount: 1,
        submittedAt: ago(3 * 24 * 60, now),
        reviewedAt: ago(3 * 24 * 60 - 30, now),
        decidedBy: "web",
      }),
      pages: [{ id: "l4-p1", url: fakePhoto("Toán", 120) }],
      draft: null,
      items: [
        reviewItem("l4", "p1", 0, "5 × 6 bằng bao nhiêu?", "30"),
        reviewItem("l4", "p1", 1, "7 × 8 bằng bao nhiêu?", "56"),
        // Made with "Tạo câu tương tự" from item 2.
        { ...reviewItem("l4", "p1", 2, "6 × 7 bằng bao nhiêu?", "42"), origin: "SIMILAR", similarOf: "l4-i1" },
        // Retired by the schedule 2 days ago, once wrong, with a READY variant: a bonus card (CONTRACT.md §18).
        {
          ...reviewItem("l4", "p1", 3, "8 × 4 bằng bao nhiêu?", "32"),
          box: 3,
          dueDate: todayEpoch - 2,
          lastResultCorrect: true,
          everWrong: true,
          bonusDate: null,
          queue: { itemId: "l4-i3", retired: true, skipRevision: 0, skippedRevision: 0, retiredByParent: false },
        },
      ],
      // CONTRACT.md §18: variants made by the cron. Math variants are READY when the code checked them.
      variants: [
        variant("l4-i0", 1, "5 × 7 bằng bao nhiêu?", "35", "READY", ago(2 * 24 * 60, now)),
        variant("l4-i0", 2, "Có 5 túi, mỗi túi 8 quả cam. Có tất cả bao nhiêu quả cam?", "Có 40 quả cam.", "PENDING", ago(60, now)),
        variant("l4-i1", 1, "7 × 6 bằng bao nhiêu?", "42", "REJECTED", ago(2 * 24 * 60, now)),
        variant("l4-i3", 1, "8 × 3 bằng bao nhiêu?", "24", "READY", ago(2 * 24 * 60, now)),
      ],
    },
    l5: {
      lesson: lessonSummary("l5", 1, {
        title: "Bài viết thử",
        status: "REJECTED",
        pageCount: 1,
        submittedAt: ago(5 * 24 * 60, now),
        reviewedAt: ago(5 * 24 * 60 - 10, now),
        decidedBy: "Tablet Tab S10 FE",
      }),
      pages: [{ id: "l5-p1", url: EXPIRED_PHOTO_URL }],
      draft: null,
      items: [],
    },
    // Grok Bot (CONTRACT.md §21): a lesson the bot flagged ("Cần anh/chị xem"). It still waits for review.
    l6: {
      lesson: lessonSummary("l6", 1, {
        title: "Bài 8: Chuyện trong rừng",
        itemCount: 2,
        pageCount: 1,
        submittedAt: ago(5 * 60, now),
        openFlag: {
          id: "f-l6",
          category: "ABSURD",
          note: "Câu 2 hỏi \"con hổ bay lên trời\", trong ảnh không có câu này.",
          createdAt: ago(4 * 60, now),
        },
      }),
      pages: [{ id: "l6-p1", url: fakePhoto("Tiếng Việt", 300) }],
      draft: {
        imageQuality: "CLEAR",
        items: [
          {
            id: "d-61",
            question: "Các con vật trong rừng làm gì khi trời mưa?",
            answer: "Chúng trú mưa dưới gốc cây.",
            hint: "",
            criteria: "",
            sourceQuote: "trú mưa dưới gốc cây",
            origin: "BOOK",
          },
          {
            id: "d-62",
            question: "Vì sao con hổ bay lên trời?",
            answer: "Vì nó có cánh.",
            hint: "",
            criteria: "",
            sourceQuote: "",
            origin: "GENERATED",
          },
        ],
      },
      items: [],
    },
    // Grok Bot: a lesson the bot approved after it fixed 1 of 3 items.
    l7: {
      lesson: lessonSummary("l7", 1, {
        title: "Phép chia có dư",
        subject: "TOAN",
        status: "READY",
        itemCount: 3,
        pageCount: 1,
        submittedAt: ago(2 * 24 * 60, now),
        reviewedAt: ago(2 * 24 * 60 - 20, now),
        decidedBy: "Grok Bot",
        botEditCount: 1,
      }),
      pages: [{ id: "l7-p1", url: fakePhoto("Toán", 160) }],
      draft: null,
      items: [
        reviewItem("l7", "p2", 0, "17 : 5 bằng bao nhiêu?", "3 dư 2"),
        reviewItem("l7", "p2", 1, "23 : 4 bằng bao nhiêu?", "5 dư 3"),
        reviewItem("l7", "p2", 2, "30 : 7 bằng bao nhiêu?", "4 dư 2"),
      ],
      botChanges: [
        {
          before: { id: "l7-i1", question: "23 : 4 bằng bao nhiêu?", answer: "5 dư 2", hint: "", criteria: "", sourceQuote: "", origin: "BOOK" },
          after: { id: "l7-i1", question: "23 : 4 bằng bao nhiêu?", answer: "5 dư 3", hint: "", criteria: "", sourceQuote: "", origin: "BOOK" },
        },
      ],
    },
  };

  const checkSession: CheckDetail = {
    id: "p1-cs-1",
    profileId: "p1",
    nickname: "Bé lớp 2",
    startedAt: ago(3 * 60, now),
    completedAt: ago(3 * 60 - 18, now),
    photos: [
      { id: "ph-1", kind: "TASK", url: fakePhoto("Đề bài", 210) },
      { id: "ph-2", kind: "ANSWER", url: fakePhoto("Bài làm", 140) },
      { id: "ph-old", kind: "FIX", url: EXPIRED_PHOTO_URL },
    ],
    pageHelp: [],
    questions: [
      {
        id: "q1",
        index: 0,
        label: "Bài 1a",
        type: "ARITHMETIC",
        taskText: "Tính: 27 + 18",
        passageText: "",
        readAnswer: "45",
        confirmedAnswer: "45",
        math: { left: "27", op: "+", right: "18", result: "45", blank: "RESULT" },
        confirmedMath: null,
        readFixedByKid: false,
        status: "CORRECT",
        outcome: "FIRST_TRY",
        helpLevel: 0,
        hints: [],
        messageForKid: "Đúng rồi! Em giỏi quá!",
        wrongAttempts: 0,
        attempts: [{ id: "a1", answer: "45", source: "PHOTO", correct: true, at: ago(3 * 60 - 5, now) }],
        help: null,
      },
      {
        id: "q2",
        index: 1,
        label: "Bài 1b",
        type: "FILL_BLANK",
        taskText: "Điền số: 52 − ? = 30",
        passageText: "",
        readAnswer: "12",
        confirmedAnswer: "22",
        math: { left: "52", op: "-", right: "12", result: "30", blank: "RIGHT" },
        confirmedMath: { left: "52", op: "-", right: "22", result: "30", blank: "RIGHT" },
        readFixedByKid: true,
        status: "CORRECT",
        outcome: "AFTER_HINT",
        helpLevel: 1,
        hints: ["Em thử lấy 52 trừ 30 xem.", "52 − 30 = ?"],
        messageForKid: "Đúng rồi! Em cố gắng lắm!",
        wrongAttempts: 1,
        attempts: [
          { id: "a2", answer: "12", source: "PHOTO", correct: false, at: ago(3 * 60 - 8, now) },
          { id: "a3", answer: "22", source: "KEYPAD", correct: true, at: ago(3 * 60 - 10, now) },
        ],
        help: null,
      },
      {
        id: "q3",
        index: 2,
        label: "Câu 3",
        type: "READING",
        taskText: "Vì sao rùa thắng thỏ?",
        passageText: "Thỏ chạy nhanh nhưng ham chơi. Rùa chậm nhưng chăm chỉ, cứ đi mãi không nghỉ.",
        readAnswer: "Vì rùa chăm chĩ",
        confirmedAnswer: "Vì rùa chăm chĩ",
        math: { left: "", op: "", right: "", result: "", blank: "NONE" },
        confirmedMath: null,
        readFixedByKid: false,
        status: "NEEDS_HELP",
        outcome: null,
        helpLevel: 2,
        hints: ["Em đọc lại câu thứ hai.", "Rùa làm gì khi thỏ ham chơi?"],
        messageForKid: "Câu này anh/chị sẽ xem cùng em nhé.",
        wrongAttempts: 0,
        attempts: [{ id: "a4", answer: "Vì rùa chăm chĩ", source: "PHOTO", correct: null, at: ago(3 * 60 - 14, now) }],
        help: { helpId: "h2", reason: "CANNOT_GRADE", status: "OPEN", verdict: null, note: null, decidedBy: null, resolvedAt: null },
      },
      {
        id: "q4",
        index: 3,
        label: "Bài 2",
        type: "ARITHMETIC",
        taskText: "Tính: 36 + 27",
        passageText: "",
        readAnswer: "53",
        confirmedAnswer: "53",
        math: { left: "36", op: "+", right: "27", result: "53", blank: "RESULT" },
        confirmedMath: null,
        readFixedByKid: false,
        status: "NEEDS_HELP",
        outcome: null,
        helpLevel: 3,
        hints: ["Em cộng hàng đơn vị trước: 6 + 7.", "6 + 7 = 13, viết 3 nhớ 1.", "Hàng chục: 3 + 2 + 1."],
        messageForKid: "",
        wrongAttempts: 3,
        attempts: [
          { id: "a5", answer: "53", source: "PHOTO", correct: false, at: ago(3 * 60 - 15, now) },
          { id: "a6", answer: "53", source: "KEYPAD", correct: false, at: ago(3 * 60 - 16, now) },
          { id: "a7", answer: "54", source: "KEYPAD", correct: false, at: ago(3 * 60 - 17, now) },
        ],
        help: { helpId: "h1", reason: "TOO_MANY_TRIES", status: "OPEN", verdict: null, note: null, decidedBy: null, resolvedAt: null },
      },
    ],
  };

  const reviewSession: ReviewDetail = {
    id: "p1-rs-1",
    profileId: "p1",
    nickname: "Bé lớp 2",
    startedAt: ago(29 * 60, now),
    completedAt: ago(29 * 60 - 9, now),
    attempts: [
      { id: "ra1", itemId: "l4-i0", lessonTitle: "Phép nhân trong phạm vi 100", question: "5 × 6 bằng bao nhiêu?", expectedAnswer: "30", answer: "30", source: "VOICE", verdict: "CORRECT", note: "", at: ago(29 * 60 - 2, now) },
      { id: "ra2", itemId: "l4-i1", lessonTitle: "Phép nhân trong phạm vi 100", question: "7 × 8 bằng bao nhiêu?", expectedAnswer: "56", answer: "54", source: "TYPED", verdict: "INCORRECT", note: "Em xem lại bảng nhân 7 nhé.", at: ago(29 * 60 - 4, now) },
      { id: "ra3", itemId: "l4-i1", lessonTitle: "Phép nhân trong phạm vi 100", question: "7 × 8 bằng bao nhiêu?", expectedAnswer: "56", answer: "56", source: "TYPED", verdict: "CORRECT", note: "", at: ago(29 * 60 - 5, now) },
      { id: "ra4", itemId: "gone", lessonTitle: null, question: null, expectedAnswer: null, answer: "", source: "DONT_KNOW", verdict: null, note: "", at: ago(29 * 60 - 7, now) },
    ],
  };

  const helpBase = {
    profileId: "p1",
    nickname: "Bé lớp 2",
    status: "OPEN" as const,
    sessionId: "p1-cs-1",
    note: null,
    verdict: null,
    questionPatch: null,
    decidedBy: null,
    resolvedAt: null,
    review: null,
  };
  const [, , q3, q4] = checkSession.questions;
  const help: Record<string, HelpDetailValue> = {
    h1: {
      request: { ...helpBase, id: "h1", reason: "TOO_MANY_TRIES", createdAt: ago(3 * 60 - 17, now), questionLabel: "Bài 2", questionType: "ARITHMETIC" },
      grade: 2,
      question: q4 ?? null,
      photos: checkSession.photos.slice(0, 2),
      mathCheck: { kind: "INCORRECT", expected: "63", line: "36 + 27 = 53" },
      review: null,
    },
    h2: {
      request: { ...helpBase, id: "h2", reason: "CANNOT_GRADE", createdAt: ago(3 * 60 - 14, now), questionLabel: "Câu 3", questionType: "READING" },
      grade: 2,
      question: q3 ?? null,
      photos: checkSession.photos.slice(0, 2),
      mathCheck: null,
      review: null,
    },
    h3: {
      request: {
        ...helpBase,
        id: "h3",
        profileId: "p2",
        nickname: "Bé lớp 4",
        sessionId: "p2-cs-1",
        reason: "UNREADABLE",
        createdAt: ago(40, now),
        questionLabel: null,
        questionType: null,
      },
      grade: 4,
      question: null,
      photos: [{ id: "ph-9", kind: "ANSWER", url: fakePhoto("Ảnh mờ quá", 0) }],
      mathCheck: null,
      review: null,
    },
    h4: {
      request: {
        ...helpBase,
        id: "h4",
        status: "RESOLVED",
        reason: "KID_ASKED",
        createdAt: ago(2 * 24 * 60, now),
        questionLabel: "Bài 4",
        questionType: "WORD_PROBLEM",
        verdict: "INCORRECT",
        note: "Em đọc lại đề: cửa hàng đã bán bao nhiêu?",
        questionPatch: {
          status: "INCORRECT",
          outcome: null,
          hints: [],
          messageForKid: "Em đọc lại đề: cửa hàng đã bán bao nhiêu?",
        },
        decidedBy: "web",
        resolvedAt: ago(2 * 24 * 60 - 20, now),
      },
      grade: 2,
      question: null,
      photos: [{ id: "ph-old", kind: "TASK", url: EXPIRED_PHOTO_URL }],
      mathCheck: null,
      review: null,
    },
    // "Nhờ anh/chị giải thích" from a review session (CONTRACT.md §16): no check session, no photo.
    h5: {
      request: {
        ...helpBase,
        id: "h5",
        sessionId: null,
        reason: "REVIEW_EXPLAIN",
        createdAt: ago(25, now),
        questionLabel: null,
        questionType: null,
        review: { lessonTitle: "Phép nhân trong phạm vi 100", question: "6 × 7 bằng bao nhiêu?" },
      },
      grade: 2,
      question: null,
      photos: [],
      mathCheck: null,
      review: {
        reviewSessionId: "p1-rs-1",
        lessonId: "l4",
        lessonTitle: "Phép nhân trong phạm vi 100",
        subject: "TOAN",
        item: {
          id: "l4-i2",
          question: "6 × 7 bằng bao nhiêu?",
          answer: "42",
          hint: "",
          criteria: "",
          sourceQuote: "",
          origin: "SIMILAR",
        },
        attempts: [
          { answer: "36", source: "VOICE", verdict: "INCORRECT", note: "Chưa đúng rồi, em thử lại nhé.", at: ago(28, now) },
          { answer: "", source: "DONT_KNOW", verdict: null, note: "", at: ago(26, now) },
        ],
      },
    },
    h6: {
      request: {
        ...helpBase,
        id: "h6",
        sessionId: null,
        status: "RESOLVED",
        reason: "REVIEW_EXPLAIN",
        createdAt: ago(29 * 60 - 3, now),
        questionLabel: null,
        questionType: null,
        note: "7 × 8 là 7 được lấy 8 lần. Em nhớ: 7 × 8 = 56 (5, 6, 7, 8).",
        decidedBy: "web",
        resolvedAt: ago(28 * 60, now),
        review: { lessonTitle: "Phép nhân trong phạm vi 100", question: "7 × 8 bằng bao nhiêu?" },
      },
      grade: 2,
      question: null,
      photos: [],
      mathCheck: null,
      review: {
        reviewSessionId: "p1-rs-1",
        lessonId: "l4",
        lessonTitle: "Phép nhân trong phạm vi 100",
        subject: "TOAN",
        item: {
          id: "l4-i1",
          question: "7 × 8 bằng bao nhiêu?",
          answer: "56",
          hint: "",
          criteria: "",
          sourceQuote: "",
          origin: "BOOK",
        },
        attempts: [
          { answer: "54", source: "TYPED", verdict: "INCORRECT", note: "Em xem lại bảng nhân 7 nhé.", at: ago(29 * 60 - 4, now) },
          { answer: "56", source: "TYPED", verdict: "CORRECT", note: "", at: ago(29 * 60 - 5, now) },
        ],
      },
    },
  };

  const reward = (id: string, profileId: string, emoji: string, title: string, streakDays: number, createdMinutesAgo: number): MockReward => ({
    id,
    profileId,
    emoji,
    title,
    streakDays,
    createdAt: ago(createdMinutesAgo, now),
    updatedAt: ago(createdMinutesAgo, now),
    archivedAt: null,
  });
  const rewards: MockReward[] = [
    reward("00000000-0000-4000-8000-0000000000a1", "p1", "🍦", "Ăn kem", 3, 20 * 24 * 60),
    reward("00000000-0000-4000-8000-0000000000a2", "p1", "🎮", "Chơi game 30 phút", 5, 20 * 24 * 60),
    reward("00000000-0000-4000-8000-0000000000a3", "p2", "📚", "Mua truyện mới", 3, 10 * 24 * 60),
  ];
  const grant = (id: string, from: MockReward, runStart: string, earnedOn: string, earnedMinutesAgo: number, usedMinutesAgo: number | null): MockGrant => ({
    id,
    rewardId: from.id,
    profileId: from.profileId,
    emoji: from.emoji,
    title: from.title,
    streakDays: from.streakDays,
    runStart,
    earnedOn,
    earnedAt: ago(earnedMinutesAgo, now),
    usedAt: usedMinutesAgo === null ? null : ago(usedMinutesAgo, now),
  });
  const [iceCream, game, comics] = rewards as [MockReward, MockReward, MockReward];
  const grants: MockGrant[] = [
    grant("00000000-0000-4000-8000-0000000000b1", iceCream, addDays(today, -12), addDays(today, -10), 10 * 24 * 60, 9 * 24 * 60),
    grant("00000000-0000-4000-8000-0000000000b2", iceCream, addDays(today, -4), addDays(today, -2), 2 * 24 * 60, null),
    grant("00000000-0000-4000-8000-0000000000b3", game, addDays(today, -4), today, 60, null),
    grant("00000000-0000-4000-8000-0000000000b4", comics, addDays(today, -3), addDays(today, -1), 24 * 60, 20 * 60),
  ];

  const daily: AiUsageValue["daily"] = [];
  for (let d = 0; d < 30; d++) {
    if (d % 6 === 5) continue;
    const calls = 6 + ((d * 13) % 20);
    daily.push({ day: addDays(today, -d), calls, errors: d % 4 === 0 ? 1 : 0, costMicroUsd: calls * (900 + ((d * 37) % 700)) });
  }

  return {
    loggedIn: false,
    role: "owner",
    email: "anh.chi@example.com",
    profiles,
    devices: [
      { id: "d1", name: "Tablet Tab S10 FE", createdAt: ago(20 * 24 * 60, now), lastSeenAt: ago(3, now), lastSyncAt: ago(3, now), revokedAt: null },
      { id: "d0", name: "Tablet thử", createdAt: ago(40 * 24 * 60, now), lastSeenAt: ago(30 * 24 * 60, now), lastSyncAt: ago(30 * 24 * 60, now), revokedAt: ago(25 * 24 * 60, now) },
    ],
    sessions: { p1: makeSessions("p1", 26, now), p2: makeSessions("p2", 7, now) },
    checkSessions: { [checkSession.id]: checkSession },
    reviewSessions: { [reviewSession.id]: reviewSession },
    stats: { p1: makeStats(1, today), p2: makeStats(2, today) },
    lessons,
    help,
    aiUsage: {
      daily,
      monthCostMicroUsd: daily.reduce((sum, row) => sum + row.costMicroUsd, 0),
      limits: { dailyCalls: 300, monthlyUsd: 5 },
      errorsByCode: [
        { code: "AI_BUSY", count: 4 },
        { code: "AI_BAD_RESPONSE", count: 2 },
        { code: "BUDGET_EXCEEDED", count: 1 },
      ],
    },
    appEvents: {
      events: [
        { id: "e1", profileId: "p1", kind: "NETWORK", detail: "SocketTimeoutException", appVersion: "2.0.0", at: ago(70, now) },
        { id: "e2", profileId: null, kind: "CRASH", detail: "IllegalStateException", appVersion: "2.0.0", at: ago(26 * 60, now) },
        { id: "e3", profileId: "p2", kind: "AI_CLIENT", detail: "AI_BUSY", appVersion: "1.9.0", at: ago(3 * 24 * 60, now) },
      ],
    },
    rewards,
    grants,
    tabletWins: new Set(["l3"]),
    regradeFailsOnce: new Set(["h2"]),
    similarFailsOnce: new Set(["l3"]),
    similarItems: {
      l1: [
        {
          question: "Vì sao voi con muốn có đôi sừng như hươu?",
          answer: "Vì voi con thấy đôi sừng của hươu rất đẹp.",
          hint: "Em nhớ lại voi con thấy gì ở bạn hươu.",
          criteria: "Nói được ý: sừng của hươu đẹp.",
        },
        {
          question: "Voi con lấy gì để làm sừng cho mình?",
          answer: "Hai cành cây khô.",
          hint: "Em nhớ lại voi con nhặt gì.",
          criteria: "Nói được: cành cây khô.",
        },
      ],
    },
    seq: 100,
  };
}
