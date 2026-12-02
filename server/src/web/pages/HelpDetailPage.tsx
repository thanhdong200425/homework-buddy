// /help/:id "Cần anh/chị": one request. Same 3 buttons as the tablet (ParentModeScreen.kt):
// - Đúng: when the code says the calculation is wrong (mathCheck INCORRECT), ask first.
// - Sai + an optional note for the child.
// - Sửa chữ rồi chấm lại: the parent types what the child really wrote, the server grades again.
//   `applied: false` = the AI still cannot grade: show the message, the request stays open.
// A request with no question (page-level) is closed with "Đã xem" and an optional note.
// 409 ALREADY_DECIDED → "Câu này đã được xử lý trên tablet" and reload.
// A REVIEW_EXPLAIN request (CONTRACT.md §16, web only) has its own view: the review question and the
// child's answers, no photo. The parent writes an explanation (WRITTEN) or says "explained in person".

import { useId, useState } from "react";
import type { z } from "zod";
import { Link, useNavigate, useParams } from "react-router";
import { api } from "../api";
import type { HelpDetail } from "../../shared/web-api";
import {
  MATH_TYPES,
  answerSourceText,
  blankValue,
  decidedByText,
  formatTimeDate,
  originText,
  photoLabels,
  reasonText,
  stripMarkup,
  subjectLabel,
  typeText,
  verdictText,
} from "../format";
import { useDecision, useLoad } from "../hooks";
import type { DecisionOutcome } from "../hooks";
import { Banner, Chip, ConfirmDialog, Info, LoadView, PageTitle, PhotoGrid, Section, decisionErrorText } from "../ui";
import type { BannerTone } from "../ui";
import { helpTarget, reviewQuestionText } from "./HelpListPage";
import { AttemptList, QuestionFacts } from "./questionParts";
import type { QuestionValue } from "./questionParts";
import type { DecisionAnswer } from "../../shared/api";

type Detail = z.infer<typeof HelpDetail>;
type MathCheck = NonNullable<Detail["mathCheck"]>;
type ReviewAnswer = NonNullable<Detail["review"]>["attempts"][number];

export const MSG_HELP_ALREADY_DECIDED = "Câu này đã được xử lý trên tablet";
/** Only the web answers REVIEW_EXPLAIN requests, so a 409 comes from another browser tab. */
export const MSG_EXPLAIN_ALREADY_DECIDED = "Yêu cầu này đã được xử lý rồi.";
export const MSG_CANNOT_GRADE = "AI vẫn chưa chấm được câu này, anh/chị chọn Đúng hoặc Sai nhé.";
const NOTE_MAX = 500;
/** WebHelpExplain allows at most 1000 characters. */
export const EXPLAIN_MAX = 1000;

interface Notice {
  tone: BannerTone;
  text: string;
}

/** The question asked before "Đúng" when the calculation is wrong. */
export function wrongMathQuestion(check: MathCheck): string {
  return check.expected === null
    ? "Phép tính này sai. Vẫn chấm Đúng?"
    : `Phép tính này sai (đúng là ${check.expected}). Vẫn chấm Đúng?`;
}

export function HelpDetailPage() {
  const { id = "" } = useParams();
  const [state, reload] = useLoad(() => api.help(id), [id]);
  const [notice, setNotice] = useState<Notice | null>(null);

  return (
    <>
      {notice && (
        <Banner tone={notice.tone} onClose={() => setNotice(null)}>
          {notice.text}
        </Banner>
      )}
      <LoadView state={state} onRetry={reload}>
        {(detail) => (
          <HelpBody
            key={`${detail.request.id}:${detail.request.status}`}
            detail={detail}
            onNotice={setNotice}
            onAlreadyDecided={(text) => {
              setNotice({ tone: "warn", text });
              reload();
            }}
          />
        )}
      </LoadView>
    </>
  );
}

function HelpBody({
  detail,
  onNotice,
  onAlreadyDecided: onAlreadyDecidedText,
}: {
  detail: Detail;
  onNotice: (notice: Notice | null) => void;
  onAlreadyDecided: (text: string) => void;
}) {
  // Check the reason too: a REVIEW_EXPLAIN request must never get the Đúng/Sai buttons.
  if (detail.review !== null || detail.request.reason === "REVIEW_EXPLAIN") {
    return (
      <ReviewHelpBody
        detail={detail}
        onNotice={onNotice}
        onAlreadyDecided={() => onAlreadyDecidedText(MSG_EXPLAIN_ALREADY_DECIDED)}
      />
    );
  }
  const onAlreadyDecided = () => onAlreadyDecidedText(MSG_HELP_ALREADY_DECIDED);
  const { request, question } = detail;
  const labels = photoLabels(detail.photos);
  const photos = detail.photos.map((photo, index) => ({ key: photo.id, url: photo.url, label: labels[index] ?? "" }));
  return (
    <>
      <PageTitle
        title={`${request.nickname} · ${helpTarget(request)}`}
        subtitle={`${reasonText(request.reason)} · ${formatTimeDate(request.createdAt)}`}
        back={{ to: request.status === "OPEN" ? "/help" : "/help?status=RESOLVED", label: "Cần anh/chị" }}
      />
      <Section title="Ảnh">
        <PhotoGrid photos={photos} />
      </Section>
      <Section title="Thông tin">
        <div className="card">
          <dl className="facts">
            <Info label="Em">
              {request.nickname} · Lớp {detail.grade}
            </Info>
            <Info label="Lý do">{reasonText(request.reason)}</Info>
            {question && <Info label="Câu">{`${question.label} (${typeText(question.type)})`}</Info>}
          </dl>
          {question && <QuestionFacts question={question} showResult={request.status === "RESOLVED"} />}
          {question && (
            <>
              <h4>Các lần thử</h4>
              <AttemptList attempts={question.attempts} />
            </>
          )}
        </div>
      </Section>
      {request.status === "RESOLVED" ? (
        <ResolvedCard detail={detail} />
      ) : question ? (
        <QuestionDecision
          detail={detail}
          question={question}
          onNotice={onNotice}
          onAlreadyDecided={onAlreadyDecided}
        />
      ) : (
        <PageDecision detail={detail} onNotice={onNotice} onAlreadyDecided={onAlreadyDecided} />
      )}
    </>
  );
}

function ResolvedCard({ detail }: { detail: Detail }) {
  const { request } = detail;
  const verdict = request.verdict === "CORRECT" ? "Đúng" : request.verdict === "INCORRECT" ? "Sai" : "Đã xem";
  const who = decidedByText(request.decidedBy);
  return (
    <Section title="Anh/chị đã xử lý">
      <div className="card">
        <dl className="facts">
          <Info label="Kết quả">
            <strong>{verdict}</strong>
            {who && <span className="muted"> · {who}</span>}
            {request.resolvedAt && <span className="muted"> · {formatTimeDate(request.resolvedAt)}</span>}
          </Info>
          {request.note !== null && request.note.trim() !== "" && <Info label="Ghi chú">{request.note}</Info>}
          {request.questionPatch && request.questionPatch.messageForKid.trim() !== "" && (
            <Info label="Em sẽ thấy">{request.questionPatch.messageForKid}</Info>
          )}
        </dl>
      </div>
    </Section>
  );
}

/** Shared handling of a decision answer. Returns the DecisionAnswer when the page should stay. */
function useOutcome(onNotice: (notice: Notice | null) => void, onAlreadyDecided: () => void) {
  const navigate = useNavigate();
  return (outcome: DecisionOutcome<DecisionAnswer> | null, flash: string): DecisionAnswer | null => {
    if (outcome === null) return null;
    switch (outcome.kind) {
      case "done":
        if (!outcome.answer.applied) return outcome.answer;
        void navigate("/help", { state: { flash } });
        return null;
      case "done_before":
        void navigate("/help", { state: { flash } });
        return null;
      case "already_decided":
        onAlreadyDecided();
        return null;
      case "failed":
        onNotice({ tone: "error", text: decisionErrorText(outcome.error) });
        return null;
    }
  };
}

function QuestionDecision({
  detail,
  question,
  onNotice,
  onAlreadyDecided,
}: {
  detail: Detail;
  question: QuestionValue;
  onNotice: (notice: Notice | null) => void;
  onAlreadyDecided: () => void;
}) {
  const requestId = detail.request.id;
  const { run, busy } = useDecision();
  const handle = useOutcome(onNotice, onAlreadyDecided);
  const [note, setNote] = useState("");
  const [warning, setWarning] = useState(false);
  const [editing, setEditing] = useState(false);
  const [regradeMessage, setRegradeMessage] = useState<string | null>(null);
  const [lastAction, setLastAction] = useState<"correct" | "wrong" | "regrade" | null>(null);
  const fieldId = useId();
  const label = question.label;

  async function sendCorrect() {
    setWarning(false);
    setLastAction("correct");
    onNotice(null);
    const outcome = await run("correct", (decisionId) => api.helpCorrect(requestId, decisionId));
    handle(outcome, `Đã chấm Đúng: ${label}.`);
  }

  function onCorrect() {
    if (detail.mathCheck?.kind === "INCORRECT") {
      setWarning(true);
      return;
    }
    void sendCorrect();
  }

  async function sendWrong() {
    const text = note.trim();
    setLastAction("wrong");
    onNotice(null);
    const outcome = await run(`wrong:${text}`, (decisionId) => api.helpWrong(requestId, decisionId, text));
    handle(outcome, `Đã chấm Sai: ${label}.`);
  }

  async function sendRegrade(answer: string) {
    setLastAction("regrade");
    setRegradeMessage(null);
    onNotice(null);
    const outcome = await run(`regrade:${answer}`, (decisionId) => api.helpRegrade(requestId, decisionId, answer));
    const stay = handle(outcome, `Đã chấm lại: ${label}.`);
    if (stay !== null) setRegradeMessage(stay.message ?? MSG_CANNOT_GRADE);
  }

  return (
    <Section title="Anh/chị chấm">
      <div className="card decision-card">
        <div className="decision-row">
          <button type="button" className="btn btn-good btn-wide" onClick={onCorrect} disabled={busy}>
            {busy && lastAction === "correct" ? "Đang gửi…" : <><span aria-hidden="true">✓</span> Đúng</>}
          </button>
          <p className="muted">Câu trả lời của em đúng.</p>
        </div>
        <hr />
        <div className="field">
          <label className="field-label" htmlFor={`${fieldId}-note`}>
            Ghi chú cho em (khi bấm Sai)
          </label>
          <textarea
            id={`${fieldId}-note`}
            aria-describedby={`${fieldId}-note-help`}
            rows={2}
            maxLength={NOTE_MAX}
            value={note}
            onChange={(event) => setNote(event.target.value)}
            disabled={busy}
          />
          <span className="field-help" id={`${fieldId}-note-help`}>
            Em sẽ đọc ghi chú này. Không bắt buộc.
          </span>
        </div>
        <button type="button" className="btn btn-bad btn-wide" onClick={() => void sendWrong()} disabled={busy}>
          {busy && lastAction === "wrong" ? "Đang gửi…" : <><span aria-hidden="true">✗</span> Sai</>}
        </button>
        <hr />
        {editing ? (
          <RegradeEditor
            question={question}
            busy={busy}
            regrading={busy && lastAction === "regrade"}
            message={regradeMessage}
            onSubmit={(answer) => void sendRegrade(answer)}
            onCancel={() => {
              setEditing(false);
              setRegradeMessage(null);
            }}
          />
        ) : (
          <>
            <button type="button" className="btn btn-wide" onClick={() => setEditing(true)} disabled={busy}>
              <span aria-hidden="true">✎</span> Sửa chữ rồi chấm lại
            </button>
            <p className="field-help">Khi app đọc sai chữ của em: anh/chị gõ lại đúng chữ em viết, app chấm lại.</p>
          </>
        )}
      </div>
      {warning && detail.mathCheck && (
        <ConfirmDialog
          title="Phép tính này sai"
          confirmLabel="Vẫn chấm Đúng"
          tone="good"
          busy={busy}
          onConfirm={() => void sendCorrect()}
          onCancel={() => setWarning(false)}
        >
          <p>Em viết: {detail.mathCheck.line}</p>
          <p>{wrongMathQuestion(detail.mathCheck)}</p>
          <p className="muted">Em sẽ thấy ✅ cho câu này.</p>
        </ConfirmDialog>
      )}
    </Section>
  );
}

const COMPARE_SIGNS = ["<", "=", ">"] as const;

function RegradeEditor({
  question,
  busy,
  regrading,
  message,
  onSubmit,
  onCancel,
}: {
  question: QuestionValue;
  busy: boolean;
  regrading: boolean;
  message: string | null;
  onSubmit: (answer: string) => void;
  onCancel: () => void;
}) {
  const math = question.confirmedMath ?? question.math;
  const isMath = MATH_TYPES.includes(question.type) && math.blank !== "NONE";
  const [answer, setAnswer] = useState(() =>
    isMath ? blankValue(math) : (question.confirmedAnswer ?? question.readAnswer),
  );
  const typed = answer.trim();
  return (
    <div className="regrade">
      <h3>Sửa chữ rồi chấm lại</h3>
      {isMath ? (
        <>
          <p className="field-help">Gõ số em viết vào chỗ trống:</p>
          <MathPreview question={question} value={answer} />
          {math.blank === "OP" ? (
            <div className="chip-group" role="radiogroup" aria-label="Dấu em viết">
              {COMPARE_SIGNS.map((sign) => (
                <button
                  key={sign}
                  type="button"
                  role="radio"
                  aria-checked={typed === sign}
                  className={typed === sign ? "sign-btn sign-btn-on" : "sign-btn"}
                  onClick={() => setAnswer(sign)}
                  disabled={busy}
                >
                  {sign}
                </button>
              ))}
            </div>
          ) : (
            <label className="field">
              <span className="field-label">Số em viết</span>
              <input
                type="text"
                inputMode="decimal"
                value={answer}
                maxLength={500}
                onChange={(event) => setAnswer(event.target.value)}
                disabled={busy}
              />
            </label>
          )}
        </>
      ) : (
        <label className="field">
          <span className="field-label">Chữ em viết thật</span>
          <textarea rows={3} maxLength={500} value={answer} onChange={(event) => setAnswer(event.target.value)} disabled={busy} />
        </label>
      )}
      {message && <Banner tone="warn">{message}</Banner>}
      {regrading && <p className="muted">AI đang chấm lại… có thể mất 1–2 phút.</p>}
      <div className="action-buttons">
        <button type="button" className="btn btn-ghost" onClick={onCancel} disabled={busy}>
          Hủy
        </button>
        <button type="button" className="btn btn-primary" onClick={() => onSubmit(typed)} disabled={busy || typed === ""}>
          {regrading ? "Đang chấm…" : "Chấm lại"}
        </button>
      </div>
    </div>
  );
}

/** "27 + 18 = [45]": the calculation with the typed value in the blank. */
function MathPreview({ question, value }: { question: QuestionValue; value: string }) {
  const item = question.confirmedMath ?? question.math;
  const parts: { text: string; blank: boolean }[] = [
    { text: item.left, blank: item.blank === "LEFT" },
    { text: item.op, blank: item.blank === "OP" },
    { text: item.right, blank: item.blank === "RIGHT" },
  ];
  if (question.type !== "COMPARE") {
    parts.push({ text: "=", blank: false }, { text: item.result, blank: item.blank === "RESULT" });
  }
  return (
    <p className="math-preview" aria-label="Phép tính">
      {parts.map((part, index) =>
        part.blank ? (
          <span key={index} className="math-blank">
            {value.trim() === "" ? "?" : value}
          </span>
        ) : (
          <span key={index}>{part.text.trim() === "" ? "?" : part.text}</span>
        ),
      )}
    </p>
  );
}

function PageDecision({
  detail,
  onNotice,
  onAlreadyDecided,
}: {
  detail: Detail;
  onNotice: (notice: Notice | null) => void;
  onAlreadyDecided: () => void;
}) {
  const { run, busy } = useDecision();
  const handle = useOutcome(onNotice, onAlreadyDecided);
  const [note, setNote] = useState("");

  async function close() {
    const text = note.trim();
    onNotice(null);
    const outcome = await run(`page:${text}`, (decisionId) => api.helpResolvePage(detail.request.id, decisionId, text));
    handle(outcome, "Đã đóng yêu cầu.");
  }

  return (
    <Section title="Anh/chị xem">
      <div className="card decision-card">
        <p>
          {detail.request.questionLabel === null
            ? "Yêu cầu cho cả trang, không có câu cụ thể."
            : "Câu này không còn trên máy chủ. Anh/chị xem ảnh rồi bấm Đã xem."}
        </p>
        <label className="field">
          <span className="field-label">Ghi chú cho em (không bắt buộc)</span>
          <textarea rows={2} maxLength={NOTE_MAX} value={note} onChange={(event) => setNote(event.target.value)} disabled={busy} />
        </label>
        <button type="button" className="btn btn-primary btn-wide" onClick={() => void close()} disabled={busy}>
          {busy ? "Đang gửi…" : <><span aria-hidden="true">✓</span> Đã xem</>}
        </button>
      </div>
    </Section>
  );
}

// ---------- REVIEW_EXPLAIN ("Nhờ anh/chị giải thích", CONTRACT.md §16) ----------

function ReviewHelpBody({
  detail,
  onNotice,
  onAlreadyDecided,
}: {
  detail: Detail;
  onNotice: (notice: Notice | null) => void;
  onAlreadyDecided: () => void;
}) {
  const { request, review } = detail;
  const item = review?.item ?? null;
  // CONTRACT.md §18: the card showed a variant. The parent explains what the child saw, not the root.
  const variant = review?.variant ?? null;
  const shown = variant ?? item;
  const lessonTitle = review?.lessonTitle ?? null;
  return (
    <>
      <PageTitle
        title={`${request.nickname} · Câu ôn bài`}
        subtitle={`${reasonText(request.reason)} · ${formatTimeDate(request.createdAt)}`}
        back={{ to: request.status === "OPEN" ? "/help" : "/help?status=RESOLVED", label: "Cần anh/chị" }}
      />
      <Section title="Thông tin">
        <div className="card">
          <dl className="facts">
            <Info label="Em">
              {request.nickname} · Lớp {detail.grade}
            </Info>
            <Info label="Lý do">{reasonText(request.reason)}</Info>
            {lessonTitle !== null && (
              <Info label="Bài">
                {review?.lessonId ? (
                  <Link to={`/lessons/${encodeURIComponent(review.lessonId)}`}>{lessonTitle.trim() || "(chưa có tên bài)"}</Link>
                ) : (
                  lessonTitle.trim() || "(chưa có tên bài)"
                )}
              </Info>
            )}
            {review?.subject && <Info label="Môn">{subjectLabel(review.subject)}</Info>}
            <Info label="Câu hỏi">
              {shown === null ? (
                <span className="muted">{reviewQuestionText(null)}</span>
              ) : (
                <span className="pre-wrap">{stripMarkup(shown.question)}</span>
              )}
            </Info>
            {variant !== null && item !== null && (
              <Info label="Câu gốc">
                <span className="pre-wrap">{stripMarkup(item.question)}</span>
              </Info>
            )}
            {item !== null && (
              <Info label="Loại câu">
                {variant !== null ? (
                  <Chip tone="accent">Câu cùng dạng</Chip>
                ) : (
                  <Chip tone={item.origin === "SIMILAR" ? "accent" : "neutral"}>{originText(item.origin)}</Chip>
                )}
              </Info>
            )}
            {shown !== null && (
              <>
                <Info label="Đáp án">
                  <span className="pre-wrap">{stripMarkup(shown.answer)}</span>
                </Info>
                {shown.hint.trim() !== "" && <Info label="Gợi ý">{stripMarkup(shown.hint)}</Info>}
              </>
            )}
          </dl>
          <h4>Các lần trả lời trong buổi ôn</h4>
          <ReviewAnswerList answers={review?.attempts ?? []} />
          {review?.reviewSessionId && (
            <p>
              <Link to={`/review-sessions/${encodeURIComponent(review.reviewSessionId)}`}>Xem cả buổi ôn</Link>
            </p>
          )}
        </div>
      </Section>
      {request.status === "RESOLVED" ? (
        <ExplainResolved detail={detail} />
      ) : (
        <ExplainDecision detail={detail} onNotice={onNotice} onAlreadyDecided={onAlreadyDecided} />
      )}
    </>
  );
}

function verdictTone(verdict: ReviewAnswer["verdict"]): "good" | "bad" | "neutral" {
  if (verdict === "CORRECT") return "good";
  if (verdict === "INCORRECT") return "bad";
  return "neutral";
}

/** The child's answers to this item in that review session, oldest first. */
function ReviewAnswerList({ answers }: { answers: readonly ReviewAnswer[] }) {
  if (answers.length === 0) return <p className="muted">Chưa có lần trả lời nào.</p>;
  return (
    <ol className="attempts">
      {answers.map((answer, index) => (
        <li key={index} className="review-answer">
          <div className="review-answer-line">
            {/* "Mình chưa nhớ" has no verdict on purpose: show what the child did, not "Chưa chấm". */}
            <Chip tone={verdictTone(answer.verdict)}>
              {answer.source === "DONT_KNOW" ? "Em chưa biết" : verdictText(answer.verdict)}
            </Chip>
            <span className="attempt-answer pre-wrap">
              {answer.source === "DONT_KNOW" ? "(em chưa biết)" : answer.answer.trim() === "" ? "(trống)" : answer.answer}
            </span>
          </div>
          {answer.note.trim() !== "" && <span className="attempt-note">{stripMarkup(answer.note)}</span>}
          <span className="attempt-meta">
            {answerSourceText(answer.source)} · {formatTimeDate(answer.at)}
          </span>
        </li>
      ))}
    </ol>
  );
}

function ExplainDecision({
  detail,
  onNotice,
  onAlreadyDecided,
}: {
  detail: Detail;
  onNotice: (notice: Notice | null) => void;
  onAlreadyDecided: () => void;
}) {
  const { id: requestId, nickname } = detail.request;
  const { run, busy } = useDecision();
  const handle = useOutcome(onNotice, onAlreadyDecided);
  const [note, setNote] = useState("");
  const [confirmInPerson, setConfirmInPerson] = useState(false);
  const [lastMode, setLastMode] = useState<"WRITTEN" | "IN_PERSON" | null>(null);
  const fieldId = useId();
  const text = note.trim();

  async function send(mode: "WRITTEN" | "IN_PERSON") {
    // IN_PERSON: the server ignores the note and stores "".
    const sentNote = mode === "WRITTEN" ? text : "";
    setLastMode(mode);
    onNotice(null);
    const outcome = await run(`explain:${mode}:${sentNote}`, (decisionId) =>
      api.explainHelp(requestId, { decisionId, mode, note: sentNote }),
    );
    setConfirmInPerson(false);
    const flash = mode === "WRITTEN" ? `Đã gửi giải thích cho ${nickname}.` : `Đã ghi: anh/chị đã giải thích trực tiếp cho ${nickname}.`;
    const stay = handle(outcome, flash);
    // The server always applies help.explain. If it ever does not, say so and stay.
    if (stay !== null) onNotice({ tone: "warn", text: stay.message ?? "Chưa gửi được, anh/chị thử lại nhé." });
  }

  return (
    <Section title="Anh/chị giải thích">
      <div className="card decision-card">
        <div className="field">
          <label className="field-label" htmlFor={`${fieldId}-note`}>
            Viết giải thích cho em
          </label>
          <textarea
            id={`${fieldId}-note`}
            aria-describedby={`${fieldId}-help`}
            rows={4}
            maxLength={EXPLAIN_MAX}
            value={note}
            onChange={(event) => setNote(event.target.value)}
            disabled={busy}
          />
          <span className="field-help" id={`${fieldId}-help`}>
            Em sẽ đọc và nghe giải thích này trên tablet.
          </span>
          <span className="field-help field-count">
            {note.length}/{EXPLAIN_MAX}
          </span>
        </div>
        <button type="button" className="btn btn-primary btn-wide" onClick={() => void send("WRITTEN")} disabled={busy || text === ""}>
          {busy && lastMode === "WRITTEN" ? "Đang gửi…" : "Gửi giải thích"}
        </button>
        <hr />
        <button type="button" className="btn btn-wide" onClick={() => setConfirmInPerson(true)} disabled={busy}>
          Đã giải thích trực tiếp
        </button>
        <p className="field-help">Khi anh/chị đã giảng cho em ở bên cạnh.</p>
      </div>
      {confirmInPerson && (
        <ConfirmDialog
          title="Đã giải thích trực tiếp?"
          confirmLabel="Đã giải thích"
          busy={busy}
          onConfirm={() => void send("IN_PERSON")}
          onCancel={() => setConfirmInPerson(false)}
        >
          <p>Em sẽ không thấy gì trên tablet.</p>
          {text !== "" && <p className="muted">Chữ anh/chị đã viết sẽ không được gửi.</p>}
        </ConfirmDialog>
      )}
    </Section>
  );
}

function ExplainResolved({ detail }: { detail: Detail }) {
  const { request } = detail;
  const note = request.note ?? "";
  const written = note.trim() !== "";
  const who = decidedByText(request.decidedBy);
  return (
    <Section title="Anh/chị đã xử lý">
      <div className="card">
        <dl className="facts">
          <Info label="Kết quả">
            <strong>{written ? "Đã gửi giải thích" : "Đã giải thích trực tiếp"}</strong>
            {who && <span className="muted"> · {who}</span>}
            {request.resolvedAt && <span className="muted"> · {formatTimeDate(request.resolvedAt)}</span>}
          </Info>
          {written && (
            <Info label="Giải thích cho em">
              <span className="pre-wrap">{note}</span>
            </Info>
          )}
        </dl>
      </div>
    </Section>
  );
}
