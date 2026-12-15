// OWNER: server-core. Exact copies of the texts in app/.../feature/help/TelegramNotifier.kt.
// Keep them the same as the Kotlin file. No real names: `nickname` is the child's nickname.

const MAX_TITLE_LENGTH = 80;

/** Text for a help request about one question. */
export function helpMessage(nickname: string, subject: string, label: string): string {
  return `🔔 Bé ${shortName(nickname)} cần anh/chị xem 1 câu (${subject}, ${label}). Mở tablet → Chế độ anh/chị.`;
}

/**
 * Text for a new lesson that Claude read and that waits for a parent review.
 * `title` is the printed lesson title (book text, not personal data). It is cut to stay short.
 */
export function lessonReviewMessage(nickname: string, title: string): string {
  const name = shortName(nickname);
  const shown = shortTitle(title);
  return shown === ""
    ? `📚 Bé ${name} vừa thêm một bài mới. Mở tablet → Chế độ anh/chị để duyệt.`
    : `📚 Bé ${name} vừa thêm bài "${shown}". Mở tablet → Chế độ anh/chị để duyệt.`;
}

/** Text for a new lesson that Claude could not read: the parent looks at the photos. */
export function unreadLessonMessage(nickname: string): string {
  return `📚 Bé ${shortName(nickname)} vừa gửi ảnh một bài mới (mình chưa đọc được). Mở tablet → Chế độ anh/chị để xem.`;
}

/** Text for a page-level help request (no single question), for example a photo the app could not read. */
export function pageHelpMessage(nickname: string, reason: string): string {
  return `🔔 Bé ${shortName(nickname)} cần anh/chị xem bài (${reasonText(reason)}). Mở tablet → Chế độ anh/chị.`;
}

/**
 * Text when a child uses a reward (CONTRACT.md §10, §15). Not in TelegramNotifier.kt: only the
 * Worker sends it. The title is the parent's text, cut to stay short.
 */
export function rewardUsedMessage(nickname: string, emoji: string, title: string): string {
  return `🎁 Bé ${shortName(nickname)} vừa dùng phần thưởng: ${emoji} ${title.trim().slice(0, MAX_TITLE_LENGTH)}`;
}

/**
 * Text for a "Nhờ anh/chị giải thích" request from a review session (CONTRACT.md §16.3). Worker-only.
 * - Only the nickname, the lesson subject and the printed lesson title. No question text, no child text.
 * - No title → only the subject. The lesson is unknown (the item is not on the server) → no brackets.
 */
export function reviewExplainMessage(nickname: string, lesson: { subject: string; title: string } | null): string {
  const start = `🙋 Bé ${shortName(nickname)} nhờ anh/chị giải thích 1 câu ôn bài`;
  if (lesson === null) return `${start}.`;
  const subject = lessonSubjectName(lesson.subject);
  const title = shortTitle(lesson.title);
  return title === "" ? `${start} (${subject}).` : `${start} (${subject}, "${title}").`;
}

/**
 * Text for new review variants that wait for the parent (CONTRACT.md §18). Worker-only.
 * Only the count, the lesson subject and the printed lesson title. No question text.
 */
export function variantReviewMessage(count: number, lesson: { subject: string; title: string }): string {
  const subject = lessonSubjectName(lesson.subject);
  const title = shortTitle(lesson.title);
  const where = title === "" ? `(${subject})` : `(${subject}, "${title}")`;
  return `📝 Có ${count} câu ôn mới chờ anh/chị duyệt ${where}.`;
}

/** Vietnamese names of the flag categories (FlagCategory in web-api.ts). Worker-only. */
export function flagCategoryName(category: string): string {
  switch (category) {
    case "OFFENSIVE":
      return "Xúc phạm";
    case "ABSURD":
      return "Phi lý";
    case "UNETHICAL":
      return "Sai đạo đức";
    case "ILLEGAL":
      return "Phạm luật";
    case "TOO_MANY_EDITS":
      return "Phải sửa nhiều";
    default:
      return "Bot không chắc"; // UNSURE
  }
}

/**
 * Text for a "Cần anh/chị xem" flag (CONTRACT.md §21). Worker-only: no Kotlin copy.
 * Only the category, the lesson subject and the printed lesson title. Never the bot's note
 * (it may quote a question) and never a question text.
 */
export function reviewFlagMessage(category: string, lesson: { subject: string; title: string }, target: "LESSON" | "VARIANT"): string {
  const what = target === "LESSON" ? "1 bài" : "1 câu ôn";
  return `🚩 Bot cần anh/chị xem ${what} ${lessonWhere(lesson)}: ${flagCategoryName(category)}.`;
}

/** Text for a lesson that waits more than 24 h (CONTRACT.md §21): the bot did not run. Worker-only. */
export function reviewStaleMessage(lesson: { subject: string; title: string }): string {
  return `⏰ Có bài chờ duyệt hơn 1 ngày ${lessonWhere(lesson)}. Bot chưa chạy?`;
}

/** "(Toán, "Bài 12")", or "(Toán)" without a title. */
function lessonWhere(lesson: { subject: string; title: string }): string {
  const subject = lessonSubjectName(lesson.subject);
  const title = shortTitle(lesson.title);
  return title === "" ? `(${subject})` : `(${subject}, "${title}")`;
}

/** The Vietnamese name of a lesson subject (copy of ui/SubjectLabel.kt, the same names as the web). */
export function lessonSubjectName(subject: string): string {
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
    default:
      return "Khác"; // KHAC
  }
}

/** A lesson title on one line, at most 80 characters. */
function shortTitle(title: string): string {
  // Kotlin `\s` (Java regex) is ASCII whitespace only, so this is not the JS `\s`.
  return title.trim().replace(/[ \t\n\x0B\f\r]+/g, " ").slice(0, MAX_TITLE_LENGTH);
}

/** The sample nicknames start with "Bé" ("Bé lớp 2"); do not write "Bé Bé lớp 2". */
export function shortName(nickname: string): string {
  return removePrefix(removePrefix(nickname.trim(), "Bé "), "bé ").trim();
}

/** The subject name of a question type (QuestionType text from the database). */
export function subjectName(type: string): string {
  switch (type) {
    case "ARITHMETIC":
    case "FILL_BLANK":
    case "COMPARE":
    case "WORD_PROBLEM":
      return "Toán";
    case "READING":
      return "Tiếng Việt";
    default:
      return "Bài tập"; // OTHER
  }
}

function reasonText(reason: string): string {
  switch (reason) {
    case "UNREADABLE":
      return "mình chưa đọc được ảnh";
    case "CANNOT_GRADE":
      return "mình chưa chấm được bài";
    case "TOO_MANY_TRIES":
      return "bé đã thử nhiều lần";
    default:
      return "bé nhờ anh/chị giúp"; // KID_ASKED
  }
}

function removePrefix(text: string, prefix: string): string {
  return text.startsWith(prefix) ? text.slice(prefix.length) : text;
}
