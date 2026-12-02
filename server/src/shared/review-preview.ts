import type { ReviewItemDto } from "./api";
import type { KidReviewQueue } from "./web-api";

type PreviewItem = KidReviewQueue["items"][number];
type Candidate = Omit<PreviewItem, "nextPosition"> & Pick<ReviewItemDto, "dueDate" | "lastResultCorrect" | "createdOrder">;

// Keep this order and session size in sync with ReviewScheduler.available and ReviewLimits on Android.
const MAX_CARDS = 5;

function priority(item: Candidate): number {
  if (item.dueDate === null) return 1;
  return item.lastResultCorrect === false ? 0 : 2;
}

export function previewReviewQueue(candidates: Candidate[], today: number): KidReviewQueue {
  const due = candidates
    .filter((item) => !item.queue?.retired && (item.dueDate === null || item.dueDate <= today))
    .sort((a, b) =>
      priority(a) - priority(b) ||
      (a.dueDate ?? 0) - (b.dueDate ?? 0) ||
      a.createdOrder - b.createdOrder ||
      (a.id < b.id ? -1 : Number(a.id > b.id)),
    );
  let picked = 0;
  return {
    items: due.map(({ id, lessonId, question, queue, lessonTitle, subject }) => {
      const skipped = queue !== undefined && queue.skipRevision > queue.skippedRevision;
      const nextPosition = !skipped && picked < MAX_CARDS ? ++picked : null;
      return { id, lessonId, question, queue, lessonTitle, subject, nextPosition };
    }),
  };
}
