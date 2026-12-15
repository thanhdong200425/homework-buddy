// /lessons/:id "Duyệt bài": page photos + the AI proposals, editable. Then Duyệt or Từ chối.
// Same rules as the tablet (LessonReviewScreen.kt + ParentViewModel.onApproveLesson):
// - Every field is trimmed. Items with an empty question or answer are dropped on approve.
// - At least 1 item must stay. The contract allows at most 30.
// - AI items keep their id and origin (BOOK/GENERATED). Added items: origin PARENT, no id.
// - 409 ALREADY_DECIDED: the tablet decided first → message + reload (the page then shows the result).
// "Tạo câu tương tự" (CONTRACT.md §16, web only):
// - The AI makes one new item from an item. It goes below that item (after its earlier similar items).
// - The new item has origin SIMILAR and similarOf = the id of the root item. Nothing is saved before "Duyệt".
// - A PARENT root has no id yet, so the browser gives it one (the server keeps a browser id).
// - While the AI works, "Duyệt" and "Từ chối" are off, so the parent does not approve in the middle.
// Grok Bot (CONTRACT.md §21):
// - "Cần anh/chị xem" sends a flag (category + note). An open flag shows as a yellow box on top,
//   and the flag button is hidden while it is open.
// - Approve can answer 422 TOO_MANY_EDITS (the bot changed more than 1/3 of the items).
// - A READY lesson that the bot edited shows the changed items, before → after.

import { useRef, useState } from "react";
import type { z } from "zod";
import { useNavigate, useParams } from "react-router";
import { api, isTooManyEdits, toApiError } from "../api";
import type { ApiError } from "../api";
import type { DecisionItem, ReviewOrigin } from "../../shared/api";
import type { BotItemChange, LessonDetail } from "../../shared/web-api";
import { MaxReviewPromptLength } from "../../shared/web-api";
import { decidedByText, formatTimeDate, originText, stripMarkup, SUBJECTS, subjectLabel } from "../format";
import type { SubjectValue } from "../format";
import { useDecision, useLoad } from "../hooks";
import { ReviewItemActions } from "./ReviewItemActions";
import { ReviewVariantList } from "./ReviewVariantList";
import { Banner, Chip, ConfirmDialog, Empty, Info, LoadView, PageTitle, PhotoGrid, Section, decisionErrorText } from "../ui";
import type { BannerTone } from "../ui";
import { lessonTitle } from "./LessonsPage";
import { FLAG_BUTTON_LABEL, FlagDialog, OpenFlagBox } from "./FlagParts";

type Detail = z.infer<typeof LessonDetail>;
type Origin = z.infer<typeof ReviewOrigin>;

export const MAX_ITEMS = 30;
/** WebSimilarRequest allows at most 30 "avoid" questions of at most 1000 characters. */
const MAX_AVOID = 30;
const MAX_AVOID_LENGTH = 1000;
export const MSG_ALREADY_DECIDED = "Bài này đã được xử lý trên tablet";
const MSG_NEEDS_ITEM = "Bài cần ít nhất 1 câu hỏi có đáp án.";
const MSG_TOO_MANY = `Một bài chỉ có tối đa ${MAX_ITEMS} câu hỏi.`;
export const MSG_TOO_MANY_EDITS = "Sửa quá nhiều câu, hãy bấm Cần anh/chị xem";

export interface EditItem {
  /** Local key for React (stable while the list changes, never used twice). */
  key: number;
  /**
   * The DraftItem id from the server. Undefined for an item the parent added, and for a SIMILAR item.
   * A PARENT item gets a browser id (UUID) when a similar item is made from it.
   */
  id: string | undefined;
  question: string;
  answer: string;
  hint: string;
  criteria: string;
  sourceQuote: string;
  origin: Origin;
  /** SIMILAR items only: the id of the root item (the item it was made from). */
  similarOf: string | undefined;
}

/** The id that a similar item made from [source] points to. Undefined = the source needs an id first. */
export function rootIdOf(source: EditItem): string | undefined {
  return source.origin === "SIMILAR" ? (source.similarOf ?? source.id) : source.id;
}

/**
 * Puts [item] right after the source item, and after the SIMILAR items of the same root that
 * directly follow it. When the source is not in the list any more, the item goes to the end.
 */
export function insertSimilar(list: readonly EditItem[], sourceKey: number, item: EditItem): EditItem[] {
  const at = list.findIndex((row) => row.key === sourceKey);
  if (at < 0) return [...list, item];
  let end = at + 1;
  while (end < list.length && list[end]?.origin === "SIMILAR" && list[end]?.similarOf === item.similarOf) end += 1;
  return [...list.slice(0, end), item, ...list.slice(end)];
}

/** The other questions on the screen (trimmed, not empty), so the AI does not repeat one. */
export function avoidList(list: readonly EditItem[], sourceKey: number): string[] {
  return list
    .filter((row) => row.key !== sourceKey)
    .map((row) => row.question.trim())
    .filter((question) => question !== "")
    .slice(0, MAX_AVOID)
    .map((question) => question.slice(0, MAX_AVOID_LENGTH));
}

/** The text for a failed "Tạo câu tương tự". */
export function similarErrorText(error: ApiError): string {
  switch (error.code) {
    case "AI_BUSY":
    case "AI_RATE_LIMITED":
      return "AI đang bận, anh/chị thử lại sau ít phút nhé.";
    case "AI_REFUSED":
    case "AI_TRUNCATED":
    case "AI_BAD_RESPONSE":
      return "AI chưa tạo được câu hỏi. Anh/chị thử lại hoặc tự viết câu nhé.";
    default:
      // BUDGET_EXCEEDED ("Đã hết giới hạn gọi AI…"), network and the rest: the shared texts.
      return decisionErrorText(error);
  }
}

/**
 * The label of the quote line. A SIMILAR item keeps the quote of the item it was made from (the grader
 * needs it), but its numbers or words differ, so the label says it is the original question in the book.
 */
export function quoteLabel(origin: Origin): string {
  return origin === "SIMILAR" ? "Câu gốc trong sách" : "Trích trong bài";
}

/** The AI needs a question and an answer to make a similar item. */
function canMakeSimilar(item: EditItem): boolean {
  return item.question.trim() !== "" && item.answer.trim() !== "";
}

interface Notice {
  tone: BannerTone;
  text: string;
}

export function LessonDetailPage() {
  const { id = "" } = useParams();
  const [state, reload] = useLoad(() => api.lesson(id), [id]);
  // Lives here (not in the editor), so it stays on screen after the reload.
  const [notice, setNotice] = useState<Notice | null>(null);

  return (
    <>
      {notice && (
        <Banner tone={notice.tone} onClose={() => setNotice(null)}>
          {notice.text}
        </Banner>
      )}
      <LoadView state={state} onRetry={reload}>
        {(detail) =>
          detail.lesson.status === "PENDING_REVIEW" ? (
            <LessonEditor
              key={detail.lesson.id}
              detail={detail}
              onNotice={setNotice}
              onAlreadyDecided={() => {
                setNotice({ tone: "warn", text: MSG_ALREADY_DECIDED });
                reload();
              }}
              onStale={(text) => {
                setNotice({ tone: "warn", text });
                reload();
              }}
            />
          ) : (
            <LessonResult detail={detail} onStale={reload} />
          )
        }
      </LoadView>
    </>
  );
}

function trimmed(item: EditItem): EditItem {
  return {
    ...item,
    question: item.question.trim(),
    answer: item.answer.trim(),
    hint: item.hint.trim(),
    criteria: item.criteria.trim(),
    sourceQuote: item.sourceQuote.trim(),
  };
}

/** The final item list of the approval, as the contract wants it. */
export function toDecisionItems(items: readonly EditItem[]): DecisionItem[] {
  return items
    .map(trimmed)
    .filter((item) => item.question !== "" && item.answer !== "")
    .map((item) => {
      const out: DecisionItem = {
        question: item.question,
        answer: item.answer,
        hint: item.hint,
        criteria: item.criteria,
        sourceQuote: item.sourceQuote,
        origin: item.origin,
      };
      if (item.id !== undefined) out.id = item.id;
      // When the root was deleted, the id is not in the list: the server then stores no link.
      if (item.origin === "SIMILAR" && item.similarOf !== undefined) out.similarOf = item.similarOf;
      return out;
    });
}

function LessonEditor({
  detail,
  onNotice,
  onAlreadyDecided,
  onStale,
}: {
  detail: Detail;
  onNotice: (notice: Notice | null) => void;
  onAlreadyDecided: () => void;
  /** The page is old (for example someone flagged first): show [text] and load again. */
  onStale: (text: string) => void;
}) {
  const navigate = useNavigate();
  const { lesson } = detail;
  const [title, setTitle] = useState(lesson.title);
  const [subject, setSubject] = useState<SubjectValue>(lesson.subject);
  const [items, setItems] = useState<EditItem[]>(() =>
    (detail.draft?.items ?? []).map((item, index) => ({
      key: index,
      id: item.id,
      question: item.question,
      answer: item.answer,
      hint: item.hint,
      criteria: item.criteria,
      sourceQuote: item.sourceQuote,
      origin: item.origin,
      similarOf: undefined,
    })),
  );
  const [confirmReject, setConfirmReject] = useState(false);
  const [flagging, setFlagging] = useState(false);
  const openFlag = lesson.openFlag ?? null;
  const { run, busy } = useDecision();
  // Keys are never used twice, so the per-item state below never moves to another item.
  const nextKey = useRef(detail.draft?.items.length ?? 0);
  // Keys of the items whose similar item the AI is making now. The ref also stops a double click.
  const [generating, setGenerating] = useState<ReadonlySet<number>>(() => new Set());
  const generatingRef = useRef(new Set<number>());
  const [similarErrors, setSimilarErrors] = useState<ReadonlyMap<number, string>>(() => new Map());
  const [prompt, setPrompt] = useState("");
  const [generatingReview, setGeneratingReview] = useState(false);
  const [generationNotice, setGenerationNotice] = useState<Notice | null>(null);
  const reviewRequest = useRef<{ key: string; taskId: string } | null>(null);
  const generatingReviewRef = useRef(false);
  const hasQuestions = items.some(canMakeSimilar);
  const usesPhotos = hasQuestions && detail.pages.length > 0;
  const anyGenerating = generating.size > 0 || generatingReview;
  // Items that are still coming count too, so the list never goes over MAX_ITEMS.
  const full = items.length + generating.size >= MAX_ITEMS;

  const change = (key: number, patch: Partial<EditItem>) =>
    setItems((list) => list.map((item) => (item.key === key ? { ...item, ...patch } : item)));
  const setSimilarError = (key: number, text: string | null) =>
    setSimilarErrors((old) => {
      const next = new Map(old);
      if (text === null) next.delete(key);
      else next.set(key, text);
      return next;
    });
  const remove = (key: number) => {
    setItems((list) => list.filter((item) => item.key !== key));
    setSimilarError(key, null);
  };
  const add = () => {
    const key = nextKey.current++;
    setItems((list) => [
      ...list,
      {
        key,
        id: undefined,
        question: "",
        answer: "",
        hint: "",
        criteria: "",
        sourceQuote: "",
        origin: "PARENT",
        similarOf: undefined,
      },
    ]);
  };

  async function makeSimilar(sourceKey: number) {
    const source = items.find((item) => item.key === sourceKey);
    if (source === undefined || busy || full || generatingReviewRef.current || generatingRef.current.has(sourceKey) || !canMakeSimilar(source)) return;
    let root = rootIdOf(source);
    if (root === undefined) {
      // A PARENT item has no id yet. Give it one, so the new item can point to it.
      const id = crypto.randomUUID();
      root = id;
      setItems((list) => list.map((item) => (item.key === sourceKey ? { ...item, id } : item)));
    }
    const similarOf = root;
    const clean = trimmed(source);
    const body = {
      // A new taskId for each click. The server answers the saved result for the same taskId.
      taskId: crypto.randomUUID(),
      item: {
        question: clean.question,
        answer: clean.answer,
        hint: clean.hint,
        criteria: clean.criteria,
        sourceQuote: clean.sourceQuote,
        origin: clean.origin,
      },
      avoid: avoidList(items, sourceKey),
    };
    generatingRef.current.add(sourceKey);
    setGenerating(new Set(generatingRef.current));
    setSimilarError(sourceKey, null);
    try {
      const answer = await api.similarItem(lesson.id, body);
      const item: EditItem = {
        key: nextKey.current++,
        id: undefined,
        question: answer.item.question.trim(),
        answer: answer.item.answer.trim(),
        hint: answer.item.hint.trim(),
        criteria: answer.item.criteria.trim(),
        sourceQuote: clean.sourceQuote,
        origin: "SIMILAR",
        similarOf,
      };
      setItems((list) => insertSimilar(list, sourceKey, item));
    } catch (thrown) {
      const error = toApiError(thrown);
      if (error.kind === "already_decided") onAlreadyDecided();
      else setSimilarError(sourceKey, similarErrorText(error));
    } finally {
      generatingRef.current.delete(sourceKey);
      setGenerating(new Set(generatingRef.current));
    }
  }

  async function generateReview() {
    if (busy || full || generatingRef.current.size > 0 || generatingReviewRef.current || (!usesPhotos && prompt.trim() === "")) return;
    const request = {
      subject,
      prompt: prompt.trim(),
      existingQuestions: items.filter(canMakeSimilar).map((item) => item.question.trim().slice(0, MAX_AVOID_LENGTH)),
      limit: Math.min(8, MAX_ITEMS - items.length),
    };
    const key = JSON.stringify(request);
    const taskId = reviewRequest.current?.key === key ? reviewRequest.current.taskId : crypto.randomUUID();
    reviewRequest.current = { key, taskId };
    generatingReviewRef.current = true;
    setGeneratingReview(true);
    setGenerationNotice(null);
    try {
      const answer = await api.generateReview(lesson.id, { ...request, taskId });
      reviewRequest.current = null;
      const added = answer.items.map((item): EditItem => ({
        ...item,
        key: nextKey.current++,
        id: undefined,
        origin: "GENERATED",
        sourceQuote: "",
        similarOf: undefined,
      }));
      setItems((list) => [...list, ...added]);
      setGenerationNotice(added.length === 0
        ? { tone: "warn", text: "AI chưa tạo thêm được câu nào. Anh/chị thử đổi hướng dẫn nhé." }
        : { tone: "success", text: `Đã thêm ${added.length} câu vào cuối bản nháp.` });
    } catch (thrown) {
      const error = toApiError(thrown);
      if (error.kind === "already_decided") onAlreadyDecided();
      else setGenerationNotice({ tone: "error", text: similarErrorText(error) });
    } finally {
      generatingReviewRef.current = false;
      setGeneratingReview(false);
    }
  }

  async function approve() {
    if (generatingRef.current.size > 0 || generatingReviewRef.current) return;
    const finalItems = toDecisionItems(items);
    if (finalItems.length === 0) {
      onNotice({ tone: "error", text: MSG_NEEDS_ITEM });
      return;
    }
    if (finalItems.length > MAX_ITEMS) {
      onNotice({ tone: "error", text: MSG_TOO_MANY });
      return;
    }
    onNotice(null);
    const body = { title: title.trim(), subject, items: finalItems };
    const outcome = await run(`approve:${JSON.stringify(body)}`, (decisionId) =>
      api.approveLesson(lesson.id, { decisionId, ...body }),
    );
    if (outcome === null) return;
    switch (outcome.kind) {
      case "done":
      case "done_before":
        void navigate("/lessons", { state: { flash: `Đã duyệt bài "${body.title || "(chưa có tên bài)"}" (${finalItems.length} câu hỏi).` } });
        return;
      case "already_decided":
        onAlreadyDecided();
        return;
      case "failed":
        onNotice({ tone: "error", text: isTooManyEdits(outcome.error) ? MSG_TOO_MANY_EDITS : decisionErrorText(outcome.error) });
        return;
    }
  }

  async function reject() {
    if (generatingRef.current.size > 0 || generatingReviewRef.current) return;
    const outcome = await run("reject", (decisionId) => api.rejectLesson(lesson.id, decisionId));
    setConfirmReject(false);
    if (outcome === null) return;
    switch (outcome.kind) {
      case "done":
      case "done_before":
        void navigate("/lessons", { state: { flash: "Đã từ chối bài này." } });
        return;
      case "already_decided":
        onAlreadyDecided();
        return;
      case "failed":
        onNotice({ tone: "error", text: decisionErrorText(outcome.error) });
        return;
    }
  }

  const pages = detail.pages.map((page, index) => ({ key: page.id, url: page.url, label: `Trang ${index + 1}` }));
  const dropped = items.filter((item) => item.question.trim() === "" || item.answer.trim() === "").length;
  // "Tương tự câu N": the current number of each item that has an id.
  const numberById = new Map<string, number>();
  items.forEach((item, index) => {
    if (item.id !== undefined) numberById.set(item.id, index + 1);
  });

  return (
    <>
      <PageTitle
        title={lessonTitle(lesson)}
        subtitle={`${lesson.nickname}${lesson.submittedAt ? ` · gửi lúc ${formatTimeDate(lesson.submittedAt)}` : ""}`}
        back={{ to: "/lessons", label: "Duyệt bài" }}
      />
      {openFlag && <OpenFlagBox flag={openFlag} />}
      {(!lesson.extracted || detail.draft === null) && (
        <Banner tone="warn">AI chưa đọc được các trang này. Anh/chị có thể nhập hướng dẫn cho AI hoặc tự thêm câu.</Banner>
      )}
      {detail.draft?.imageQuality === "BLURRY" && (
        <Banner tone="info">AI thấy ảnh hơi mờ. Anh/chị xem kỹ các câu hỏi nhé.</Banner>
      )}

      <Section title="Ảnh các trang">
        <PhotoGrid photos={pages} />
      </Section>

      <Section title="Thông tin bài">
        <div className="form-stack">
          <label className="field">
            <span className="field-label">Tên bài</span>
            <input type="text" value={title} onChange={(event) => setTitle(event.target.value)} disabled={busy} />
          </label>
          <fieldset className="field">
            <legend className="field-label">Môn học</legend>
            <div className="chip-group">
              {SUBJECTS.map((value) => (
                <label key={value} className={value === subject ? "chip-radio chip-radio-on" : "chip-radio"}>
                  <input
                    type="radio"
                    name="subject"
                    value={value}
                    checked={value === subject}
                    onChange={() => setSubject(value)}
                    disabled={busy || generatingReview}
                  />
                  {subjectLabel(value)}
                </label>
              ))}
            </div>
          </fieldset>
          <details className="source-text">
            <summary>Nội dung bài (AI chép lại)</summary>
            <p className="pre-wrap">{lesson.sourceText.trim() === "" ? "(Chưa có nội dung)" : lesson.sourceText}</p>
          </details>
        </div>
      </Section>

      <Section title={`Câu hỏi (${items.length})`}>
        <div className="form-stack">
          <label className="field">
            <span className="field-label">{usesPhotos ? "Hướng dẫn cho AI (tùy chọn)" : "Hướng dẫn cho AI"}</span>
            <textarea
              value={prompt}
              onChange={(event) => setPrompt(event.target.value)}
              maxLength={MaxReviewPromptLength}
              placeholder="Ví dụ: Tạo 3 câu luyện phép cộng có nhớ."
              disabled={busy || generatingReview}
            />
          </label>
          <button
            type="button"
            className="btn"
            onClick={() => void generateReview()}
            disabled={busy || full || anyGenerating || (!usesPhotos && prompt.trim() === "")}
          >
            {generatingReview ? "Đang tạo câu hỏi…" : usesPhotos ? "Tạo câu từ ảnh" : "Tạo câu từ hướng dẫn"}
          </button>
          {generationNotice && <Banner tone={generationNotice.tone}>{generationNotice.text}</Banner>}
        </div>
        <p className="section-note">Câu thiếu câu hỏi hoặc đáp án sẽ bị bỏ khi duyệt.</p>
        {items.length === 0 && <Empty>Chưa có câu hỏi nào.</Empty>}
        <div className="stack">
          {items.map((item, index) => (
            <ItemEditor
              key={item.key}
              number={index + 1}
              item={item}
              english={subject === "TIENG_ANH"}
              disabled={busy || generatingReview}
              similarOfNumber={item.similarOf === undefined ? null : (numberById.get(item.similarOf) ?? null)}
              generating={generating.has(item.key)}
              canSimilar={!busy && !full && !generatingReview && !generating.has(item.key) && canMakeSimilar(item)}
              similarError={similarErrors.get(item.key) ?? null}
              onChange={(patch) => change(item.key, patch)}
              onDelete={() => remove(item.key)}
              onSimilar={() => void makeSimilar(item.key)}
              onCloseSimilarError={() => setSimilarError(item.key, null)}
            />
          ))}
        </div>
        <button type="button" className="btn btn-wide" onClick={add} disabled={busy || full || generatingReview}>
          + Thêm câu
        </button>
      </Section>

      <div className="action-bar">
        {dropped > 0 && <p className="action-note">{dropped} câu thiếu chữ sẽ bị bỏ.</p>}
        {anyGenerating && (
          <p className="field-help">AI đang tạo {generatingReview ? "câu hỏi" : "câu tương tự"}. Anh/chị chờ xong rồi duyệt nhé.</p>
        )}
        <div className="action-buttons">
          {openFlag === null && (
            <button
              type="button"
              className="btn"
              onClick={() => setFlagging(true)}
              disabled={busy || anyGenerating}
              data-testid="flag-open"
            >
              {FLAG_BUTTON_LABEL}
            </button>
          )}
          <button
            type="button"
            className="btn btn-danger-ghost"
            onClick={() => setConfirmReject(true)}
            disabled={busy || anyGenerating}
            data-testid="lesson-reject"
          >
            Từ chối
          </button>
          <button
            type="button"
            className="btn btn-primary"
            onClick={() => void approve()}
            disabled={busy || anyGenerating}
            data-testid="lesson-approve"
          >
            {busy ? "Đang gửi…" : "Duyệt"}
          </button>
        </div>
      </div>

      {flagging && (
        <FlagDialog
          title="Nhờ anh/chị xem bài này"
          send={(body) => api.flagLesson(lesson.id, body)}
          onSent={() => {
            setFlagging(false);
            void navigate("/lessons", { state: { flash: "Đã gửi bài này cho anh/chị xem." } });
          }}
          onConflict={(text) => {
            setFlagging(false);
            onStale(text);
          }}
          onCancel={() => setFlagging(false)}
        />
      )}

      {confirmReject && (
        <ConfirmDialog
          title="Từ chối bài này?"
          confirmLabel="Từ chối"
          tone="danger"
          busy={busy}
          onConfirm={() => void reject()}
          onCancel={() => setConfirmReject(false)}
        >
          <p>Các câu hỏi của bài này sẽ không có trong buổi ôn. Ảnh vẫn ở trên tablet.</p>
        </ConfirmDialog>
      )}
    </>
  );
}

/** The lines on a SIMILAR item card. The two notes are only for the editor. */
function SimilarNotes({ rootNumber, editing }: { rootNumber: number | null; editing: boolean }) {
  return (
    <div className="similar-notes">
      {rootNumber !== null && <p className="muted">Tương tự câu {rootNumber}</p>}
      {editing && (
        <>
          <p>📕 Khi ôn, em sẽ được nhắc gấp sách lại.</p>
          {/* The AI can compute a wrong answer, mostly in math. */}
          <p className="note">Anh/chị kiểm tra lại đáp án trước khi duyệt nhé.</p>
        </>
      )}
    </div>
  );
}

function ItemEditor({
  number,
  item,
  english,
  disabled,
  similarOfNumber,
  generating,
  canSimilar,
  similarError,
  onChange,
  onDelete,
  onSimilar,
  onCloseSimilarError,
}: {
  number: number;
  item: EditItem;
  /** An English lesson: show the markup help under "Câu hỏi" (CONTRACT.md §19). */
  english: boolean;
  disabled: boolean;
  /** The current number of the root item, or null when it is not in the list. */
  similarOfNumber: number | null;
  /** The AI is making a similar item from this item now. */
  generating: boolean;
  canSimilar: boolean;
  similarError: string | null;
  onChange: (patch: Partial<EditItem>) => void;
  onDelete: () => void;
  onSimilar: () => void;
  onCloseSimilarError: () => void;
}) {
  const missing = item.question.trim() === "" || item.answer.trim() === "";
  const fromAi = item.origin !== "PARENT";
  const similar = item.origin === "SIMILAR";
  return (
    <article className={missing ? "card item-card item-missing" : "card item-card"} aria-label={`Câu ${number}`}>
      <div className="item-head">
        <h3>Câu {number}</h3>
        <Chip tone={similar ? "accent" : "neutral"}>{originText(item.origin)}</Chip>
        <button
          type="button"
          className="btn btn-small btn-danger-ghost item-delete"
          onClick={onDelete}
          disabled={disabled || generating}
        >
          Xóa câu {number}
        </button>
      </div>
      {similar && <SimilarNotes rootNumber={similarOfNumber} editing />}
      <label className="field">
        <span className="field-label">Câu hỏi</span>
        <textarea
          rows={2}
          value={item.question}
          onChange={(event) => onChange({ question: event.target.value })}
          aria-invalid={item.question.trim() === ""}
          disabled={disabled}
        />
      </label>
      {english && <p className="field-help markup-help">{ENGLISH_MARKUP_HELP}</p>}
      <label className="field">
        <span className="field-label">Đáp án</span>
        <textarea
          rows={2}
          value={item.answer}
          onChange={(event) => onChange({ answer: event.target.value })}
          aria-invalid={item.answer.trim() === ""}
          disabled={disabled}
        />
      </label>
      <label className="field">
        <span className="field-label">Gợi ý (không nói ra đáp án)</span>
        <input type="text" value={item.hint} onChange={(event) => onChange({ hint: event.target.value })} disabled={disabled} />
      </label>
      <label className="field">
        <span className="field-label">Tiêu chí chấm</span>
        <textarea
          rows={2}
          value={item.criteria}
          onChange={(event) => onChange({ criteria: event.target.value })}
          disabled={disabled}
        />
      </label>
      {fromAi && item.sourceQuote.trim() !== "" && (
        <p className="quote">
          {quoteLabel(item.origin)}: «{item.sourceQuote}»
        </p>
      )}
      {missing && <p className="field-error">Câu này thiếu câu hỏi hoặc đáp án, sẽ bị bỏ khi duyệt.</p>}
      {similarError !== null && (
        <Banner tone="error" onClose={onCloseSimilarError}>
          {similarError}
        </Banner>
      )}
      <button type="button" className="btn btn-small item-similar" onClick={onSimilar} disabled={!canSimilar}>
        {generating ? "Đang tạo câu tương tự…" : <><span aria-hidden="true">✨</span> Tạo câu tương tự</>}
      </button>
    </article>
  );
}

/** One help line under "Câu hỏi" of an English lesson: the 3 markup formats (CONTRACT.md §19). */
export const ENGLISH_MARKUP_HELP =
  "Tiếng Anh: {en:chữ} hiện chữ tiếng Anh, {nghe:câu} chỉ đọc cho em nghe, {chon:a|b|c} cho em bấm chọn (2–4 lựa chọn).";

/** Approved items remain available for review management and history. */
function LessonResult({ detail, onStale }: { detail: Detail; onStale: () => void }) {
  const { lesson } = detail;
  const pages = detail.pages.map((page, index) => ({ key: page.id, url: page.url, label: `Trang ${index + 1}` }));
  const approved = lesson.status === "READY";
  const who = decidedByText(lesson.decidedBy);
  const sorted = [...detail.items].sort((a, b) => a.position - b.position);
  // "Tương tự câu N": the number of each item in this list.
  const numberById = new Map(sorted.map((item, index) => [item.id, index + 1]));
  // The variants of each item (CONTRACT.md §18).
  const variantsByItem = new Map<string, NonNullable<Detail["variants"]>>();
  for (const variant of detail.variants ?? []) {
    variantsByItem.set(variant.itemId, [...(variantsByItem.get(variant.itemId) ?? []), variant]);
  }
  return (
    <>
      <PageTitle title={lessonTitle(lesson)} subtitle={`${lesson.nickname} · ${subjectLabel(lesson.subject)}`} back={{ to: "/lessons", label: "Duyệt bài" }} />
      {lesson.openFlag && <OpenFlagBox flag={lesson.openFlag} />}
      <div className="card">
        <p>
          <Chip tone={approved ? "good" : lesson.status === "REJECTED" ? "bad" : "neutral"}>
            {approved ? "Đã duyệt" : lesson.status === "REJECTED" ? "Đã từ chối" : "Chưa gửi"}
          </Chip>
          {who && <span className="muted"> {who}</span>}
          {lesson.reviewedAt && <span className="muted"> · {formatTimeDate(lesson.reviewedAt)}</span>}
        </p>
      </div>
      {approved && (detail.botChanges?.length ?? 0) > 0 && <BotChangesBox changes={detail.botChanges ?? []} />}
      <Section title="Ảnh các trang">
        <PhotoGrid photos={pages} />
      </Section>
      {approved && (
        <Section title={`Câu hỏi ôn (${detail.items.length})`}>
          {detail.items.length === 0 ? (
            <Empty>Không có câu hỏi nào.</Empty>
          ) : (
            <ol className="stack plain-list">
              {sorted.map((item, index) => {
                const rootNumber = item.similarOf == null ? undefined : numberById.get(item.similarOf);
                return (
                  <li key={item.id} className="card item-card">
                    <div className="item-head">
                      <h3>Câu {index + 1}</h3>
                      <Chip tone={item.origin === "SIMILAR" ? "accent" : "neutral"}>{originText(item.origin)}</Chip>
                    </div>
                    {item.origin === "SIMILAR" && rootNumber !== undefined && (
                      <SimilarNotes rootNumber={rootNumber} editing={false} />
                    )}
                    <dl className="facts">
                      <div className="info">
                        <dt>Câu hỏi</dt>
                        <dd>{stripMarkup(item.question)}</dd>
                      </div>
                      <div className="info">
                        <dt>Đáp án</dt>
                        <dd>{stripMarkup(item.answer)}</dd>
                      </div>
                      {item.hint !== "" && (
                        <div className="info">
                          <dt>Gợi ý</dt>
                          <dd>{stripMarkup(item.hint)}</dd>
                        </div>
                      )}
                      {item.criteria !== "" && (
                        <div className="info">
                          <dt>Tiêu chí chấm</dt>
                          <dd>{item.criteria}</dd>
                        </div>
                      )}
                    </dl>
                    {item.sourceQuote !== "" && (
                      <p className="quote">
                        {quoteLabel(item.origin)}: «{item.sourceQuote}»
                      </p>
                    )}
                    {/* The key has the queue state, so a reload with a new state starts the buttons again. */}
                    <ReviewItemActions key={JSON.stringify(item.queue ?? null)} item={item} onStale={onStale} />
                    <ReviewVariantList variants={variantsByItem.get(item.id) ?? []} onChanged={onStale} />
                  </li>
                );
              })}
            </ol>
          )}
        </Section>
      )}
    </>
  );
}

/** One side of a bot change: the item fields, or "—" when the item did not exist on that side. */
function ChangeSide({
  label,
  item,
  other,
}: {
  label: string;
  item: BotItemChange["before"] | BotItemChange["after"];
  other: BotItemChange["before"] | BotItemChange["after"];
}) {
  return (
    <div className="bot-change-side">
      <h4>{label}</h4>
      {item === null ? (
        <p className="muted">—</p>
      ) : (
        <dl className="facts">
          <Info label="Câu hỏi">{stripMarkup(item.question)}</Info>
          <Info label="Đáp án">{stripMarkup(item.answer)}</Info>
          {/* Hint and criteria only when they changed, so the box stays short. */}
          {item.hint !== (other?.hint ?? "") && item.hint !== "" && <Info label="Gợi ý">{stripMarkup(item.hint)}</Info>}
          {item.criteria !== (other?.criteria ?? "") && item.criteria !== "" && <Info label="Tiêu chí chấm">{item.criteria}</Info>}
        </dl>
      )}
    </div>
  );
}

/** "Bot đã sửa N câu": each item Grok Bot changed before its approve, before → after. */
export function BotChangesBox({ changes }: { changes: readonly BotItemChange[] }) {
  return (
    <section className="card bot-changes" data-testid="bot-changes" aria-label={`Bot đã sửa ${changes.length} câu`}>
      <h2>Bot đã sửa {changes.length} câu</h2>
      <ol className="plain-list stack">
        {changes.map((change, index) => (
          <li key={index} className="bot-change">
            <ChangeSide label="Trước" item={change.before} other={change.after} />
            <span className="bot-change-arrow" aria-hidden="true">
              →
            </span>
            <ChangeSide label="Sau" item={change.after} other={change.before} />
          </li>
        ))}
      </ol>
    </section>
  );
}
