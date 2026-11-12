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
  // Kotlin `\s` (Java regex) is ASCII whitespace only, so this is not the JS `\s`.
  const shown = title.trim().replace(/[ \t\n\x0B\f\r]+/g, " ").slice(0, MAX_TITLE_LENGTH);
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
