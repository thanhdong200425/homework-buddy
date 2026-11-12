// /lessons/:id "Duyệt bài": page photos + the AI proposals, editable. Then Duyệt or Từ chối.
// Same rules as the tablet (LessonReviewScreen.kt + ParentViewModel.onApproveLesson):
// - Every field is trimmed. Items with an empty question or answer are dropped on approve.
// - At least 1 item must stay. The contract allows at most 30.
// - AI items keep their id and origin (BOOK/GENERATED). Added items: origin PARENT, no id.
// - 409 ALREADY_DECIDED: the tablet decided first → message + reload (the page then shows the result).

import { useState } from "react";
import type { z } from "zod";
import { useNavigate, useParams } from "react-router";
import { api } from "../api";
import type { DecisionItem, ReviewOrigin } from "../../shared/api";
import type { LessonDetail } from "../../shared/web-api";
import { decidedByText, formatTimeDate, originText, SUBJECTS, subjectLabel } from "../format";
import type { SubjectValue } from "../format";
import { useDecision, useLoad } from "../hooks";
import { Banner, Chip, ConfirmDialog, Empty, LoadView, PageTitle, PhotoGrid, Section, decisionErrorText } from "../ui";
import type { BannerTone } from "../ui";
import { lessonTitle } from "./LessonsPage";

type Detail = z.infer<typeof LessonDetail>;
type Origin = z.infer<typeof ReviewOrigin>;

export const MAX_ITEMS = 30;
export const MSG_ALREADY_DECIDED = "Bài này đã được xử lý trên tablet";
const MSG_NEEDS_ITEM = "Bài cần ít nhất 1 câu hỏi có đáp án.";
const MSG_TOO_MANY = `Một bài chỉ có tối đa ${MAX_ITEMS} câu hỏi.`;

interface EditItem {
  /** Local key for React (stable while the list changes). */
  key: number;
  /** The DraftItem id from the server. Undefined for an item the parent added. */
  id: string | undefined;
  question: string;
  answer: string;
  hint: string;
  criteria: string;
  sourceQuote: string;
  origin: Origin;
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
            />
          ) : (
            <LessonResult detail={detail} />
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
      return out;
    });
}

function LessonEditor({
  detail,
  onNotice,
  onAlreadyDecided,
}: {
  detail: Detail;
  onNotice: (notice: Notice | null) => void;
  onAlreadyDecided: () => void;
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
    })),
  );
  const [confirmReject, setConfirmReject] = useState(false);
  const { run, busy } = useDecision();

  const change = (key: number, patch: Partial<EditItem>) =>
    setItems((list) => list.map((item) => (item.key === key ? { ...item, ...patch } : item)));
  const remove = (key: number) => setItems((list) => list.filter((item) => item.key !== key));
  const add = () =>
    setItems((list) => [
      ...list,
      {
        key: Math.max(-1, ...list.map((item) => item.key)) + 1,
        id: undefined,
        question: "",
        answer: "",
        hint: "",
        criteria: "",
        sourceQuote: "",
        origin: "PARENT",
      },
    ]);

  async function approve() {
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
        onNotice({ tone: "error", text: decisionErrorText(outcome.error) });
        return;
    }
  }

  async function reject() {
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

  return (
    <>
      <PageTitle
        title={lessonTitle(lesson)}
        subtitle={`${lesson.nickname}${lesson.submittedAt ? ` · gửi lúc ${formatTimeDate(lesson.submittedAt)}` : ""}`}
        back={{ to: "/lessons", label: "Duyệt bài" }}
      />
      {(!lesson.extracted || detail.draft === null) && (
        <Banner tone="warn">AI chưa đọc được các trang này. Anh/chị xem ảnh rồi tự thêm câu hỏi nhé.</Banner>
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
                    disabled={busy}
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
        <p className="section-note">Câu thiếu câu hỏi hoặc đáp án sẽ bị bỏ khi duyệt.</p>
        {items.length === 0 && <Empty>Chưa có câu hỏi nào. Anh/chị bấm "Thêm câu".</Empty>}
        <div className="stack">
          {items.map((item, index) => (
            <ItemEditor
              key={item.key}
              number={index + 1}
              item={item}
              disabled={busy}
              onChange={(patch) => change(item.key, patch)}
              onDelete={() => remove(item.key)}
            />
          ))}
        </div>
        <button type="button" className="btn btn-wide" onClick={add} disabled={busy || items.length >= MAX_ITEMS}>
          + Thêm câu
        </button>
      </Section>

      <div className="action-bar">
        {dropped > 0 && <p className="action-note">{dropped} câu thiếu chữ sẽ bị bỏ.</p>}
        <div className="action-buttons">
          <button type="button" className="btn btn-danger-ghost" onClick={() => setConfirmReject(true)} disabled={busy}>
            Từ chối
          </button>
          <button type="button" className="btn btn-primary" onClick={() => void approve()} disabled={busy}>
            {busy ? "Đang gửi…" : "Duyệt"}
          </button>
        </div>
      </div>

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

function ItemEditor({
  number,
  item,
  disabled,
  onChange,
  onDelete,
}: {
  number: number;
  item: EditItem;
  disabled: boolean;
  onChange: (patch: Partial<EditItem>) => void;
  onDelete: () => void;
}) {
  const missing = item.question.trim() === "" || item.answer.trim() === "";
  const fromAi = item.origin !== "PARENT";
  return (
    <article className={missing ? "card item-card item-missing" : "card item-card"} aria-label={`Câu ${number}`}>
      <div className="item-head">
        <h3>Câu {number}</h3>
        <Chip>{originText(item.origin)}</Chip>
        <button type="button" className="btn btn-small btn-danger-ghost item-delete" onClick={onDelete} disabled={disabled}>
          Xóa câu {number}
        </button>
      </div>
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
          Trích trong bài: «{item.sourceQuote}»
        </p>
      )}
      {missing && <p className="field-error">Câu này thiếu câu hỏi hoặc đáp án, sẽ bị bỏ khi duyệt.</p>}
    </article>
  );
}

/** A lesson that is already approved or rejected: read only. */
function LessonResult({ detail }: { detail: Detail }) {
  const { lesson } = detail;
  const pages = detail.pages.map((page, index) => ({ key: page.id, url: page.url, label: `Trang ${index + 1}` }));
  const approved = lesson.status === "READY";
  const who = decidedByText(lesson.decidedBy);
  return (
    <>
      <PageTitle title={lessonTitle(lesson)} subtitle={`${lesson.nickname} · ${subjectLabel(lesson.subject)}`} back={{ to: "/lessons", label: "Duyệt bài" }} />
      <div className="card">
        <p>
          <Chip tone={approved ? "good" : lesson.status === "REJECTED" ? "bad" : "neutral"}>
            {approved ? "Đã duyệt" : lesson.status === "REJECTED" ? "Đã từ chối" : "Chưa gửi"}
          </Chip>
          {who && <span className="muted"> {who}</span>}
          {lesson.reviewedAt && <span className="muted"> · {formatTimeDate(lesson.reviewedAt)}</span>}
        </p>
      </div>
      <Section title="Ảnh các trang">
        <PhotoGrid photos={pages} />
      </Section>
      {approved && (
        <Section title={`Câu hỏi ôn (${detail.items.length})`}>
          {detail.items.length === 0 ? (
            <Empty>Không có câu hỏi nào.</Empty>
          ) : (
            <ol className="stack plain-list">
              {[...detail.items]
                .sort((a, b) => a.position - b.position)
                .map((item, index) => (
                  <li key={item.id} className="card item-card">
                    <div className="item-head">
                      <h3>Câu {index + 1}</h3>
                      <Chip>{originText(item.origin)}</Chip>
                    </div>
                    <dl className="facts">
                      <div className="info">
                        <dt>Câu hỏi</dt>
                        <dd>{item.question}</dd>
                      </div>
                      <div className="info">
                        <dt>Đáp án</dt>
                        <dd>{item.answer}</dd>
                      </div>
                      {item.hint !== "" && (
                        <div className="info">
                          <dt>Gợi ý</dt>
                          <dd>{item.hint}</dd>
                        </div>
                      )}
                      {item.criteria !== "" && (
                        <div className="info">
                          <dt>Tiêu chí chấm</dt>
                          <dd>{item.criteria}</dd>
                        </div>
                      )}
                    </dl>
                    {item.sourceQuote !== "" && <p className="quote">Trích trong bài: «{item.sourceQuote}»</p>}
                  </li>
                ))}
            </ol>
          )}
        </Section>
      )}
    </>
  );
}
