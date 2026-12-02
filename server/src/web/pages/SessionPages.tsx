// /check-sessions/:id and /review-sessions/:id: the details of one session.

import type { z } from "zod";
import { useParams } from "react-router";
import { api } from "../api";
import type { CheckSessionDetail, ReviewSessionDetail } from "../../shared/web-api";
import { answerSourceText, formatDuration, formatTimeDate, formatWhen, photoLabels, stripMarkup, verdictText } from "../format";
import { useLoad } from "../hooks";
import { Chip, Empty, Info, LoadView, PageTitle, PhotoGrid, Section } from "../ui";
import { AttemptList, HelpResultLine, QuestionFacts, questionTitle } from "./questionParts";

type CheckDetail = z.infer<typeof CheckSessionDetail>;
type ReviewDetail = z.infer<typeof ReviewSessionDetail>;
type ReviewAttempt = ReviewDetail["attempts"][number];

function sessionSubtitle(startedAt: string, completedAt: string | null): string {
  const duration = formatDuration(startedAt, completedAt);
  return [formatWhen(startedAt), duration ?? "chưa xong"].join(" · ");
}

export function CheckSessionPage() {
  const { id = "" } = useParams();
  const [state, reload] = useLoad(() => api.checkSession(id), [id]);
  return (
    <LoadView state={state} onRetry={reload}>
      {(session) => <CheckBody session={session} />}
    </LoadView>
  );
}

function CheckBody({ session }: { session: CheckDetail }) {
  const labels = photoLabels(session.photos);
  const photos = session.photos.map((photo, index) => ({ key: photo.id, url: photo.url, label: labels[index] ?? "" }));
  return (
    <>
      <PageTitle
        title={`Kiểm tra bài · ${session.nickname}`}
        subtitle={sessionSubtitle(session.startedAt, session.completedAt)}
        back={{ to: `/kids/${encodeURIComponent(session.profileId)}`, label: session.nickname }}
      />
      <Section title="Ảnh">
        <PhotoGrid photos={photos} />
      </Section>
      {session.pageHelp.length > 0 && (
        <Section title="Yêu cầu cho cả trang">
          {session.pageHelp.map((help) => (
            <div key={help.helpId} className="card">
              <HelpResultLine help={help} />
            </div>
          ))}
        </Section>
      )}
      <Section title={`Các câu (${session.questions.length})`}>
        {session.questions.length === 0 ? (
          <Empty>Buổi này không có câu nào.</Empty>
        ) : (
          <div className="stack">
            {session.questions.map((question) => (
              <article key={question.id} className="card question-card">
                <h3>{questionTitle(question)}</h3>
                <QuestionFacts question={question} />
                <h4>Các lần thử</h4>
                <AttemptList attempts={question.attempts} />
                {question.help && (
                  <>
                    <h4>Anh/chị</h4>
                    <HelpResultLine help={question.help} />
                  </>
                )}
              </article>
            ))}
          </div>
        )}
      </Section>
    </>
  );
}

export function ReviewSessionPage() {
  const { id = "" } = useParams();
  const [state, reload] = useLoad(() => api.reviewSession(id), [id]);
  return (
    <LoadView state={state} onRetry={reload}>
      {(session) => <ReviewBody session={session} />}
    </LoadView>
  );
}

/** Attempts grouped by review item, in the order the child saw them. */
function groupByItem(attempts: readonly ReviewAttempt[]): ReviewAttempt[][] {
  const groups = new Map<string, ReviewAttempt[]>();
  for (const attempt of attempts) {
    const group = groups.get(attempt.itemId);
    if (group) group.push(attempt);
    else groups.set(attempt.itemId, [attempt]);
  }
  return [...groups.values()];
}

function ReviewBody({ session }: { session: ReviewDetail }) {
  const groups = groupByItem(session.attempts);
  return (
    <>
      <PageTitle
        title={`Ôn bài · ${session.nickname}`}
        subtitle={sessionSubtitle(session.startedAt, session.completedAt)}
        back={{ to: `/kids/${encodeURIComponent(session.profileId)}`, label: session.nickname }}
      />
      <Section title={`Các câu (${groups.length})`}>
        {groups.length === 0 ? (
          <Empty>Buổi này chưa có câu trả lời nào.</Empty>
        ) : (
          <div className="stack">
            {groups.map((group, index) => {
              const first = group[0];
              if (!first) return null;
              const last = group[group.length - 1] ?? first;
              return (
                <article key={first.itemId} className="card question-card">
                  <h3>
                    Câu {index + 1}
                    {first.lessonTitle && <span className="muted"> · {first.lessonTitle}</span>}
                  </h3>
                  <dl className="facts">
                    <Info label="Kết quả">
                      <Chip tone={last.verdict === "CORRECT" ? "good" : last.verdict === "INCORRECT" ? "bad" : "neutral"}>
                        {verdictText(last.verdict)}
                      </Chip>
                    </Info>
                    <Info label="Câu hỏi">{first.question !== null ? stripMarkup(first.question) : <span className="muted">(không còn câu này trên máy chủ)</span>}</Info>
                    {first.expectedAnswer !== null && <Info label="Đáp án">{stripMarkup(first.expectedAnswer)}</Info>}
                  </dl>
                  <h4>Các lần trả lời</h4>
                  <ol className="attempts">
                    {group.map((attempt) => (
                      <li key={attempt.id} className="attempt">
                        <span className="attempt-mark" aria-label={verdictText(attempt.verdict)}>
                          {attempt.verdict === "CORRECT" ? "✅" : attempt.verdict === "INCORRECT" ? "❌" : "–"}
                        </span>
                        <span className="attempt-answer pre-wrap">
                          {attempt.source === "DONT_KNOW" ? "(em chưa biết)" : attempt.answer.trim() === "" ? "(trống)" : attempt.answer}
                          {attempt.note.trim() !== "" && <span className="attempt-note">{stripMarkup(attempt.note)}</span>}
                        </span>
                        <span className="attempt-meta">
                          {answerSourceText(attempt.source)} · {formatTimeDate(attempt.at)}
                        </span>
                      </li>
                    ))}
                  </ol>
                </article>
              );
            })}
          </div>
        )}
      </Section>
    </>
  );
}
