// @vitest-environment jsdom
// English markup on the web (CONTRACT.md §19): shown text has no markup, the editor keeps the raw text.
import { fireEvent, screen } from "@testing-library/react";
import type { KidReviewQueue } from "../../src/shared/web-api";
import { ENGLISH_MARKUP_HELP } from "../../src/web/pages/LessonDetailPage";
import { fakeFetch, json, renderAt } from "./helpers";

afterEach(() => {
  vi.unstubAllGlobals();
});

const RAW_QUESTION = "Em nghe được từ nào? {nghe:Monday} {chon:Monday|Sunday|Friday}";

it("Ôn hôm nay shows an English question without markup", async () => {
  const items: KidReviewQueue["items"] = [
    {
      id: "e1",
      lessonId: "l-en",
      lessonTitle: "Unit 5",
      question: RAW_QUESTION,
      subject: "TIENG_ANH",
      nextPosition: 1,
      queue: { itemId: "e1", retired: false, skipRevision: 0, skippedRevision: 0 },
    },
  ];
  fakeFetch({
    "GET /api/web/profiles": json(200, { profiles: [{ id: "p1", nickname: "An", grade: 4 }] }),
    "GET /api/web/kids/p1/sessions": json(200, { sessions: [], nextBefore: null }),
    "GET /api/web/kids/p1/review-queue": json(200, { items }),
  });
  renderAt("/kids/p1");
  fireEvent.click(screen.getByRole("tab", { name: "Ôn hôm nay" }));

  expect(await screen.findByRole("heading", { name: "Em nghe được từ nào? 🎧 Monday [Monday / Sunday / Friday]" })).toBeTruthy();
  expect(screen.queryByText(RAW_QUESTION)).toBeNull();
});

it("the lesson editor keeps the raw text and shows the markup help only for an English lesson", async () => {
  fakeFetch({
    "GET /api/web/lessons/l1": json(200, {
      lesson: {
        id: "l1",
        profileId: "p1",
        nickname: "An",
        subject: "TIENG_VIET",
        title: "Unit 5",
        status: "PENDING_REVIEW",
        extracted: true,
        submittedAt: "2026-11-12T02:00:00.000Z",
        pageCount: 1,
        itemCount: 1,
        sourceText: "It's Monday.",
        reviewedAt: null,
        decidedBy: null,
      },
      pages: [{ id: "pg1", url: "/api/web/photos/pg1" }],
      draft: {
        imageQuality: "CLEAR",
        items: [
          { id: "d-1", question: RAW_QUESTION, answer: "Monday", hint: "", criteria: "", sourceQuote: "It's Monday.", origin: "GENERATED" },
        ],
      },
      items: [],
    }),
  });
  renderAt("/lessons/l1");

  const question = (await screen.findByLabelText("Câu hỏi")) as HTMLTextAreaElement;
  expect(question.value).toBe(RAW_QUESTION);
  expect(screen.queryByText(ENGLISH_MARKUP_HELP)).toBeNull();

  fireEvent.click(screen.getByRole("radio", { name: "Tiếng Anh" }));
  expect(screen.getByText(ENGLISH_MARKUP_HELP)).toBeTruthy();
  expect((screen.getByLabelText("Câu hỏi") as HTMLTextAreaElement).value).toBe(RAW_QUESTION);
});
