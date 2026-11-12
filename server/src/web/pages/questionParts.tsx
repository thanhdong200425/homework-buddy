// Parts shared by the check session page and the help page: one question's details,
// its attempts, and the parent's result.

import type { z } from "zod";
import { Link } from "react-router";
import type { AttemptView, HelpResult, QuestionView } from "../../shared/web-api";
import {
  MATH_TYPES,
  attemptSourceText,
  decidedByText,
  formatTimeDate,
  hasMath,
  mathLine,
  questionResultText,
  reasonText,
  resultTone,
  typeText,
} from "../format";
import { Chip, Info } from "../ui";

export type QuestionValue = z.infer<typeof QuestionView>;
type AttemptValue = z.infer<typeof AttemptView>;
type HelpResultValue = z.infer<typeof HelpResult>;

/** Everything about one question: text read by the app, text the child confirmed, hints, result. */
export function QuestionFacts({ question, showResult = true }: { question: QuestionValue; showResult?: boolean }) {
  const isMath = MATH_TYPES.includes(question.type);
  const seenHints = question.hints.slice(0, Math.max(0, question.helpLevel));
  return (
    <dl className="facts">
      {showResult && (
        <Info label="Kết quả">
          <Chip tone={resultTone(question.status)}>{questionResultText(question.status, question.outcome)}</Chip>
          {question.wrongAttempts > 0 && <span className="muted"> · sai {question.wrongAttempts} lần</span>}
        </Info>
      )}
      {question.taskText.trim() !== "" && <Info label="Đề bài">{question.taskText}</Info>}
      {question.passageText.trim() !== "" && (
        <Info label="Bài đọc">
          <details>
            <summary>Xem bài đọc</summary>
            <p className="pre-wrap">{question.passageText}</p>
          </details>
        </Info>
      )}
      {isMath && hasMath(question.math) && <Info label="Phép tính app đọc">{mathLine(question.math, question.type)}</Info>}
      <Info label="App đọc được">{question.readAnswer.trim() === "" ? "(không có chữ)" : <span className="pre-wrap">{question.readAnswer}</span>}</Info>
      <Info label="Em xác nhận">
        {question.confirmedAnswer === null ? (
          <span className="muted">(em chưa xác nhận)</span>
        ) : (
          <span className="pre-wrap">{question.confirmedAnswer}</span>
        )}
        {isMath && question.confirmedMath !== null && hasMath(question.confirmedMath) && (
          <div className="muted">Phép tính: {mathLine(question.confirmedMath, question.type)}</div>
        )}
      </Info>
      {question.readFixedByKid && <p className="note">Em đã sửa chữ app đọc trước khi xác nhận.</p>}
      {question.helpLevel > 0 && (
        <Info label={`Gợi ý em đã xem (${question.helpLevel}/3)`}>
          {seenHints.length > 0 ? (
            <ol className="hint-list">
              {seenHints.map((hint, index) => (
                <li key={index}>{hint}</li>
              ))}
            </ol>
          ) : (
            <span className="muted">(không có chữ gợi ý)</span>
          )}
        </Info>
      )}
      {question.messageForKid.trim() !== "" && <Info label="App nói với em">{question.messageForKid}</Info>}
    </dl>
  );
}

export function AttemptList({ attempts }: { attempts: readonly AttemptValue[] }) {
  if (attempts.length === 0) return <p className="muted">Chưa có lần thử nào.</p>;
  return (
    <ol className="attempts">
      {attempts.map((attempt) => (
        <li key={attempt.id} className="attempt">
          <span className="attempt-mark" aria-label={attempt.correct === true ? "Đúng" : attempt.correct === false ? "Sai" : "Chưa chấm"}>
            {attempt.correct === true ? "✅" : attempt.correct === false ? "❌" : "–"}
          </span>
          <span className="attempt-answer pre-wrap">{attempt.answer.trim() === "" ? "(trống)" : attempt.answer}</span>
          <span className="attempt-meta">
            {attemptSourceText(attempt.source)} · {formatTimeDate(attempt.at)}
          </span>
        </li>
      ))}
    </ol>
  );
}

/** What the parent decided for a help request (or that it still waits). */
export function HelpResultLine({ help }: { help: HelpResultValue }) {
  if (help.status === "OPEN") {
    return (
      <div className="help-result help-open">
        <span>
          Đang chờ anh/chị · <span className="muted">{reasonText(help.reason)}</span>
        </span>
        <Link to={`/help/${encodeURIComponent(help.helpId)}`} className="btn btn-small btn-primary">
          Xử lý
        </Link>
      </div>
    );
  }
  const verdict = help.verdict === "CORRECT" ? "Đúng" : help.verdict === "INCORRECT" ? "Sai" : "Đã xem";
  const who = decidedByText(help.decidedBy);
  return (
    <div className="help-result">
      <span>
        Anh/chị chấm: <strong>{verdict}</strong>
        {who && <span className="muted"> · {who}</span>}
        {help.resolvedAt && <span className="muted"> · {formatTimeDate(help.resolvedAt)}</span>}
      </span>
      {help.note !== null && help.note.trim() !== "" && <span className="help-note">Ghi chú: {help.note}</span>}
    </div>
  );
}

export function questionTitle(question: QuestionValue): string {
  // The label is what the book prints, for example "Bài 1a" or "Câu 3".
  const label = question.label.trim() === "" ? `Câu ${question.index + 1}` : question.label.trim();
  return `${label} (${typeText(question.type)})`;
}
