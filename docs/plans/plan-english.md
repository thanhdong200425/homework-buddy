# Plan: English review (MVP for the exam on 14/12)

Status: approved by the owner on 2026-12-02. Matches the code after `0a8be09` (CONTRACT §18).

## Context

- The grade 4 child has an English **speaking** exam on 14/12 and written exams in the week of 22/12.
- The child is weak in English: knows single easy words, not sentences.
- The draft plan (2026-12-01) was written before §18 (variants, 3-day schedule, bonus cards).
  This version matches the code at `d1fdc77`.
- What changed from the draft:
  - English rules go to a new **§19** (§18 is now the variants section).
  - No schema change → no Room v9 and no Postgres 0005.
  - English keeps the §18 schedule (owner, 2026-12-02). No variants and no bonus cards for English.
  - `AnswerSource` already has `DONT_KNOW`. We add `CHOICE`.
  - The "easy first" order must keep bonus cards after due cards, and the web preview must copy it.
  - `ENGLISH_FOCUS` needs a new third parameter on `TaskDef.text`, because prompts do not see `env` today.
  - The risk "uncommitted review work" is gone: the tree is clean.

**Xong khi (done when):**
- `./gradlew assembleDebug testDebugUnitTest spotlessCheck` passes.
- `cd server && npm run verify` passes.
- On the `Galaxy_Tab_S10_FE` emulator with the mock Claude server and the local Worker: an English lesson shows
  the markup, the 🎧 button, choice buttons and the en-US mic; a right typed answer makes no AI call; a wrong
  spelling calls the fake grader; "Ôn Tiếng Anh" opens an English-only session.
- Real API test done (owner allowed about $0.10 on 2026-12-02).
- Committed on `main`. **No production deploy and no real tablet install** until the owner says yes.

## Goal

- The grade 4 child reviews "Global Success 4" English lessons in the app.
- Phase 1, speaking (until 14/12): the Unit's question and answer patterns, and a short talk (2–3 sentences).
- Phase 2, skills (15/12 to the written exam): words (listen, meaning, spelling), sentence patterns, short reading.
- Same pipeline as today: photo → `EXTRACT_LESSON` → parent approves on the web → review.
- Out of scope: pronunciation scores, audio from the book, 2-voice dialogues, the teacher voice, an "Ôn thi"
  mode with exam dates, Telegram changes, English variants, a different schedule for English.

## Decisions

| Question | Decision | Why (short) |
|---|---|---|
| Schedule for English items | Keep §18: 3 reviews on 3 days, then retire (owner, 2026-12-02) | No scheduler change. The owner spreads approvals over the days (see Timeline). |
| English variants / bonus cards | None (§18 already says no variants; bonus needs a READY variant) | Markup for variants is a later change. For speaking, repeating the same pattern is fine. |
| How an item marks English / listen-only / choice | Markup in the text fields: `{en:...}`, `{nghe:...}`, `{chon:a\|b\|c}` | No DB, Room or sync change. |
| Contract section | New §19 "English lessons" | §18 is taken. |
| Child level | Weak: single easy words (owner, 2026-12-01) | Free English answers from the start would make the child give up. |
| Mic language | Per item: Vietnamese letters in `answer` → vi-VN, else en-US | "{en:apple} nghĩa là gì?" → "quả táo" is a fair first step. |
| Easiest item type | `{chon:...}`: the child taps a big button | Recognizing is easier than recalling. |
| Item mix | Set by Worker var `ENGLISH_FOCUS` = `SPEAKING` (now) or `SKILLS` (from 14/12) | One config change and a deploy on 14/12. No tablet change. |
| Personal answers ("How old are you?") | `*` in `answer`, graded locally only, never sent to the AI | Each child has a different answer; keeps names and birthdays away from Claude. |
| Grading | Local match first (after normalizing). Only a mismatch calls Haiku. Choice and `*` items never call the AI. | Saves money and time. |
| Spelling | Counts for TYPED. Does not count for VOICE. | The recognizer always spells correctly. |
| Tap answers in `review_attempts.source` | New value `CHOICE` | A tap is not typing. The server must deploy first. |
| Order inside a session | Due cards sorted easy → hard (English level), bonus cards stay last | The first card is a win. |
| English first | "🇬🇧 Ôn Tiếng Anh" card on the kid menu, English-only session (owner, 2026-12-01) | The mixed queue puts wrong Math cards first. |
| Skips in an English-only session | Consume only English skips | A Math skip waits for the next normal session. |
| Session size | Keep `MAX_CARDS = 5` | The child can start another session. |
| Prompt file names | Keep `_v1` for changed prompts; new `grade_review_en_v1` | My choice. No old/new comparison planned. |

## Files

`app/...` = `app/src/main/kotlin/com/dong/homeworkbuddy`.

| Path | Change |
|---|---|
| `app/.../core/text/SpokenText.kt` | New. Parse markup; display text, speech parts, choice options, `answerLang`, `englishLevel`. |
| `app/.../feature/review/EnglishAnswer.kt` | New. `normalize`, `matches` (`\|` alternatives, `*`, 80% rule for VOICE). |
| `app/.../ui/Speaker.kt` | `speak(parts: List<SpeechPart>)`; load vi-VN and en-US. |
| `app/.../ui/SpeechInput.kt` | `language` parameter instead of the hardcoded `LANGUAGE_TAG = "vi-VN"` (L65). |
| `app/.../feature/review/ReviewScreen.kt` | Markup rendering, 🎧 button, choice buttons, mic language per card, typing field for English. |
| `app/.../feature/review/ReviewViewModel.kt` | `onChoice()`, local grading before `ai.gradeReview`, `answerSource` in the input, `subject` filter. |
| `app/.../feature/review/ReviewContract.kt` | `AnswerSource.CHOICE`; `openSession`/`availability`/`consumeSkips` get `subject: Subject?`. |
| `app/.../feature/review/ReviewScheduler.kt` | `selectReview`: sort the due part by `englishLevel`. |
| `app/.../feature/review/RoomLessonRepository.kt`, `core/data/dao/ReviewItemDao.kt` | `consumeSkips(profileId, subject)`. |
| `app/.../core/ai/LessonSchemas.kt` (`ReviewGradeInput`), `core/ai/AiRequests.kt` (`GradeReviewRequest`), `core/ai/HomeworkAi.kt` | `answerSource` (VOICE / TYPED). |
| `app/.../feature/profile/KidMenuScreen.kt`, `navigation/AppNavigation.kt`, `MainActivity.kt`, `AppContainer.kt` | English card, `Review(profileId, subject)` route, view model key. |
| `server/src/shared/api.ts` | `AnswerSource` + `CHOICE`; `GradeReviewRequest.answerSource` optional. |
| `server/src/worker/ai/task-defs.ts`, `tasks.ts` | `TaskDef.text(template, req, ctx)`; `GRADE_REVIEW_EN_TASK`; `gradeReviewTaskFor`. |
| `server/src/worker/ai/prompts.ts`, `prompt-text.ts` | `grade_review_en_v1` in `PROMPT_NAMES`; `{{ENGLISH_FOCUS}}`, `{{ANSWER_SOURCE}}`. |
| `server/src/worker/ai/prompts/grade_review_en_v1.md` | New. English grading rules. |
| `server/src/worker/ai/prompts/extract_lesson_v1.md`, `generate_review_items_v1.md`, `similar_item_v1.md` | English section. |
| `server/src/worker/env.ts`, `server/wrangler.jsonc` | Var `ENGLISH_FOCUS` (`SPEAKING`). |
| `server/src/shared/review-preview.ts`, `server/src/worker/web/routes.ts` (review-queue query) | Same easy-first order; the query also selects `answer`. |
| `server/src/shared/english-level.ts` | New. `englishLevel(question, answer)` (same rule as the tablet). |
| `server/src/web/format.ts` + pages that show questions | `stripMarkup()`; editor help line. |
| `server/CONTRACT.md` | New §19; one line in §17 and §18. |
| `docs/plans/plan-english.md` | Replaced by this plan. |
| `docs/decisions/english-review.md` | New. Owner choices + my choices. |

## Steps

### 1. Markup format (contract §19)

Phase 2 (skills) items, level 1 → 4:

```text
L1  🎧 Em nghe được từ nào? {nghe:Monday} {chon:Monday|Sunday|Friday}         answer: Monday
L1  "Thứ Hai" tiếng Anh là gì? {chon:Monday|Tuesday|Sunday}                     answer: Monday
L2  {en:Monday} nghĩa là gì?                                                    answer: thứ Hai
L3  "Thứ Hai" tiếng Anh là từ gì?                                               answer: Monday   hint: M _ _ _ _ _
L3  Nghe và viết lại từ em nghe được: {nghe:Monday}                              answer: Monday
L4  Chọn từ đúng: {en:I play football ___ Sundays.} {chon:on|in|at}             answer: on
L4  Sắp xếp thành câu: {en:time / it / What / is}                               answer: What time is it
```

Phase 1 (speaking) items, S1 → S5:

```text
S1  Nghe rồi đọc to câu này: {nghe:I get up at six o'clock.} {en:I get up at six o'clock.}   answer: I get up at six o'clock
S2  🎧 Cô hỏi: {nghe:What time do you get up?} Em chọn câu trả lời đúng:
    {chon:I get up at six o'clock.|I'm nine years old.|It's Monday.}                     answer: I get up at six o'clock.
S3  🎧 Cô hỏi: {nghe:What time do you get up?} Em trả lời theo mẫu: {en:I get up at ___.}  answer: I get up at *
S4  🎧 Cô hỏi: {nghe:What time do you get up?} Em trả lời.                                answer: I get up at *   hint: {en:I get up at ___.}
S5  Nói 2–3 câu về chủ đề {en:My daily routine}:
    {en:I get up at ___. I go to school at ___. I go to bed at ___.}                      answer: I get up at * I go to school at * I go to bed at *
```

Rules:

- `{en:text}` — shown in another color, spoken in en-US.
- `{nghe:text}` — not shown. A big "🎧 Nghe" button speaks it in en-US.
- `{chon:a|b|c}` — 2 to 4 options, big buttons, shuffled once per card (seed = item id). `answer` is one option.
- Text outside braces is Vietnamese.
- Markup is allowed in `question`, `hint`, `messageForKid`. `answer` has no markup.
- `*` in `answer` = one or more words. Only in speaking items.
- A brace that does not match the format stays plain text. No crash.
- Level: `{chon:}` → 1; Vietnamese answer → 2; English answer → 3; English answer with 3+ words → 4.

### 2. `SpokenText.kt` (new, pure Kotlin)

```kotlin
enum class SpokenLang { VI, EN }
data class SpeechPart(val text: String, val lang: SpokenLang)

sealed interface TextPart {
    data class Plain(val text: String) : TextPart
    data class English(val text: String) : TextPart
    data class Listen(val text: String) : TextPart
    data class Choice(val options: List<String>) : TextPart
}

fun parseSpoken(text: String): List<TextPart>
fun displayText(parts: List<TextPart>): String              // leaves out Listen and Choice
fun speechParts(parts: List<TextPart>): List<SpeechPart>     // Listen + English → EN, Plain → VI, Choice not spoken
fun choiceOptions(parts: List<TextPart>): List<String>?      // null = no {chon:}
fun answerLang(answer: String): SpokenLang                   // VI when any Vietnamese letter or tone mark
fun englishLevel(question: String, answer: String): Int      // 1..4
```

### 3. `Speaker.kt`

```kotlin
interface Speaker {
    fun speak(text: String)                 // unchanged: Vietnamese
    fun speak(parts: List<SpeechPart>)      // new; default impl in SilentSpeaker = no-op
}
```

- `TtsSpeaker`: check vi-VN and en-US on init. Per part: `setLanguage`, `setSpeechRate` (vi 0.9f as today, en 0.8f),
  then `speak` (`QUEUE_FLUSH` for the first part, `QUEUE_ADD` after).
- A part whose voice is missing is skipped.
- Real tablet check needed: Samsung may not keep the language per utterance. Fallback: `setVoice()` per part.

### 4. `SpeechInput.kt`

```kotlin
@Composable
fun rememberVoiceInput(language: String = "vi-VN", onFinal: (String) -> Unit): VoiceInput
class SpeechInput(context: Context, private val language: String = "vi-VN")
```

- Replace `LANGUAGE_TAG` (L65) with `language` in `recognizerIntent()` (L371).
- `isVietnamese(tag)` (L379) → `matchesLanguage(tag, language)`. `downloadVietnameseModel` → `downloadModel`.
- Error text says "tiếng Anh" for `en-US`.
- `rememberVoiceInput` is keyed on `language`, so a new recognizer is made when the card language changes.

### 5. Review screen (`ReviewScreen.kt`)

```kotlin
val english = entry.subject == Subject.TIENG_ANH
val micLang = if (english && answerLang(entry.shown.answer) == SpokenLang.EN) "en-US" else "vi-VN"
val voice = rememberVoiceInput(language = micLang, onFinal = actions::onHeard)
```

- `rememberVoiceInput` moves inside the card scope (today it is at L124, once per screen).
- `QuestionCard` (L325): English → `displayText`, `{en:}` in another color, one "🎧 Nghe" button per `{nghe:}`,
  🔊 speaks `speechParts`.
- Choice card: `AskPanel` (L396) shows 2–4 big buttons instead of the mic and typing. Tap → `actions.onChoice(option)`.
  "Mình chưa nhớ" stays. On the second try the wrong option is greyed out.
- `HintCard` (L371), `FeedbackPanel` (L662): same markup rendering (`messageForKid` can hold `{en:}`).
- `HeardPanel` (L553), `AnswerCard` (L723): speak in en-US when the text is English.
- `TypingField` (L482): for English, `KeyboardCapitalization.None` and `autoCorrectEnabled = false`.
  - Why: autocorrect would hide spelling mistakes.
- Non-English lessons: no change. The markup parser is not called for them.

### 6. Local grading (`ReviewViewModel.grade()`, L176)

```kotlin
if (entry.subject == Subject.TIENG_ANH) {
    val expected = entry.shown.answer
    if (EnglishAnswer.matches(answer, expected, source)) return onGraded(entry, answer, source, LOCAL_CORRECT)
    if (EnglishAnswer.isPersonal(expected)) return onGraded(entry, answer, source, LOCAL_INCORRECT)  // has *
}
// else: ai.gradeReview(input.copy(answerSource = source))
```

```kotlin
object EnglishAnswer {
    fun normalize(s: String): String        // lower case, trim, drop . , ! ? and quotes, collapse spaces
    fun isPersonal(expected: String): Boolean
    fun matches(answer: String, expected: String, source: AnswerSource): Boolean
}
```

- `answer` may list alternatives with `|` (not for choice items).
- `*` matches one or more words. `*` items never call the AI. No match → INCORRECT, the hint (sentence frame),
  second try, as today.
- VOICE, 4+ expected words: match when at least 80% of the expected words appear in order.
  - Why: the recognizer often drops "a" or "the" from a child's voice.
- Vietnamese expected answer: drop "nghĩa là" / "là" at the start. No exact match → AI.
  - Why: "quả táo", "táo", "trái táo" are all right; only the AI can judge that.
- `onChoice(option)`: right → CORRECT, wrong → INCORRECT. Source `CHOICE`. Never calls the AI.
- A local verdict makes no `ai_call_logs` row. This is expected.
- The rest stays as today: `misses`, hint, second try, `saveAttempt` with §18 schedule and `variantId` (null).
- `LOCAL_CORRECT.messageForKid` = a short Vietnamese praise; `LOCAL_INCORRECT.messageForKid` = "" (the hint shows).

### 7. Server: answer source and grading prompt

```ts
// api.ts
export const AnswerSource = z.enum(["VOICE", "TYPED", "DONT_KNOW", "CHOICE"]);
// GradeReviewRequest
answerSource: z.enum(["VOICE", "TYPED"]).optional(),   // missing = older app → prompt says "không rõ"
```

```ts
// task-defs.ts
export interface TaskDef<Req, Res> { /* ... */ text: (template: string, req: Req, ctx: PromptContext) => string }
export interface PromptContext { englishFocus: "SPEAKING" | "SKILLS" }

export function gradeReviewTaskFor(req: GradeReviewInput) {
  if (req.subject === "TIENG_ANH") return GRADE_REVIEW_EN_TASK;     // prompt grade_review_en_v1
  return req.similar === true ? GRADE_REVIEW_SIMILAR_TASK : GRADE_REVIEW_TASK;
}
```

- `tasks.ts:192`: `def.text(PROMPT_TEXT[def.prompt], req, promptContext(env))`.
  `promptContext(env)`: `ENGLISH_FOCUS` = `SPEAKING` or `SKILLS`; missing or other value → `SKILLS`.
- The cron task `REVIEW_VARIANTS` also goes through `TaskDef.text`; it ignores `ctx`.
- `grade_review_en_v1.md` rules (in Vietnamese, same JSON schema as GRADE_REVIEW):
  - The child's answer must be in the language of the expected answer.
  - Vietnamese expected answer: accept the same meaning.
  - English expected answer, TYPED: one wrong letter = INCORRECT; `messageForKid` shows the right spelling in `{en:}`.
  - VOICE: ignore spelling, capitals, punctuation; judge the words.
  - Small grammar variants only if `criteria` allows them.
  - Be kind; `messageForKid` in simple Vietnamese, English words inside `{en:}`.
- `ANSWER_SOURCE` placeholder: "giọng nói" / "gõ phím" / "không rõ".

### 8. Server: lesson prompts

- `extract_lesson_v1.md`, `generate_review_items_v1.md`, `similar_item_v1.md`: add a section
  "Nếu là sách Tiếng Anh (Global Success 4)":
  - Copy English text exactly into `sourceText`.
  - 8 items for English (the normal rule is 4–6).
  - `{{ENGLISH_FOCUS}}` = `SPEAKING`: 2 S1, 2 S2, 2 S3, 1 S4, 1 S5. `*` for personal answers.
    No "What's your name?" item.
  - `SKILLS`: 3 choice (2 with `{nghe:}`), 2 English → Vietnamese, 2 Vietnamese → English (hint `M _ _ _ _ _`),
    1 sentence pattern (choice or word order with all words given).
  - No free sentence writing. No reading text longer than 3 short sentences.
  - Only words and patterns printed on the pages. Full Vietnamese tone marks in answers.
- `extractLessonText`, `similarItemText` and the inline `GENERATE_REVIEW_ITEMS_TASK` fill get `ENGLISH_FOCUS` from `ctx`.
- `wrangler.jsonc` vars: `"ENGLISH_FOCUS": "SPEAKING"`. `env.ts`: `ENGLISH_FOCUS?: string`.
  Local dev reads the same var from `wrangler.jsonc`.

### 9. Easy cards first

`ReviewScheduler.selectReview()` (L147):

```kotlin
val due = available.take(ReviewLimits.MAX_CARDS).map(::entryOf)          // as today
val ordered = due.sortedBy { if (it.subject == Subject.TIENG_ANH) englishLevel(it.shown.question, it.shown.answer) else 0 }
val entries = (ordered + bonus).take(ReviewLimits.MAX_CARDS)              // bonus cards stay last
```

- Which cards are picked does not change. Only their order.
- `sortedBy` is stable: Math and other subjects keep today's order.
- `server/src/shared/english-level.ts` has the same `englishLevel` rule. `previewReviewQueue` sorts the due cards
  that get positions 1–5 the same way. `PreviewCandidate` gets `answer` (input only, not in the web answer).
  The review-queue SQL in `web/routes.ts` selects `review_items.answer`.
- Why a copy and not shared code: the tablet is Kotlin, the server is TypeScript. A test on each side uses the same
  examples, so they stay the same.

### 10. "Ôn Tiếng Anh" (English-only session)

`ReviewContract.kt`:

```kotlin
suspend fun availability(profileId: String, today: LocalDate, subject: Subject? = null): ReviewAvailability =
    selectReview(pool(profileId, today).only(subject), today).availability

suspend fun openSession(profileId: String, today: LocalDate, at: Instant, subject: Subject? = null): ReviewOpening? {
    val selection = selectReview(pool(profileId, today).only(subject), today)
    if (selection.entries.isEmpty() && !selection.availability.allSkipped) return null
    if (selection.hasSkips) consumeSkips(profileId, subject)            // null = all, as today
    val sessionId = if (selection.entries.isEmpty()) null else startSession(profileId, at)
    return ReviewOpening(sessionId, selection.entries)
}

fun ReviewPool.only(subject: Subject?): ReviewPool =
    if (subject == null) this else copy(entries = entries.filter { it.subject == subject })
```

- `answeredToday` stays for all subjects. It only changes bonus slots, and English has no bonus cards.
- `ReviewItemDao`: new query, run in the same write transaction as today (`RoomLessonRepository` L344):

```sql
UPDATE review_items SET skippedRevision = skipRevision
WHERE profileId = :profileId AND retired = 0 AND skippedRevision < skipRevision
  AND lessonId IN (SELECT id FROM lessons WHERE subject = :subject)
```

- Navigation: `data class Review(val profileId: String, val subject: Subject? = null)`. `AiNotice` carries the subject.
  View model key `review-$profileId-${subject ?: "all"}`. `AppContainer.reviewViewModel(profileId, subject)`.
- `KidMenuScreen`: a second card "🇬🇧 Ôn Tiếng Anh" with "Hôm nay có N câu" (N ≤ 5), shown only when the English
  count > 0 or all English cards are skipped. The normal "Ôn bài" card stays as today.
- `MainActivity`: `loadEnglishAvailability = { availability(profileId, today, Subject.TIENG_ANH) }`, same reload as today.
- The web "Ôn hôm nay" tab still shows the normal (all subjects) session.

### 11. Web

- `format.ts`: `stripMarkup(text)`: `{en:x}` → `x`, `{nghe:x}` → `🎧 x`, `{chon:a|b}` → `[a / b]`.
- Use it where a review question or hint is shown as text: "Ôn hôm nay", review sessions, help page, stats.
- The lesson editor keeps the raw text and shows one help line under "Câu hỏi" with the 3 formats.

### 12. Contract and docs

- `server/CONTRACT.md` §19 "English lessons": markup, levels, answer language, local grading, `CHOICE`,
  `answerSource`, `grade_review_en_v1`, `ENGLISH_FOCUS`, easy-first order (tablet + preview), English-only session.
- §17: one line: an English-only session consumes only English skips.
- §18: one line: English keeps the 3-day schedule; no variants means no bonus cards for English.
- `docs/plans/plan-english.md` ← this plan. `docs/decisions/english-review.md` ← owner choices + my choices.

## Tests

- `SpokenTextTest`: plain text; mixed `{en:}` / `{nghe:}`; broken brace → plain; `displayText` hides `{nghe:}`;
  `speechParts` languages; `{chon:}` with 2–4 options, 1 or 5 options → plain; `answerLang`; `englishLevel` per level.
- `EnglishAnswerTest`: case, spaces, punctuation; `|` alternatives; one wrong letter TYPED → no match;
  `*` matches "I'm nine years old" and "im 9 years old", not "I am fine"; 80% rule for VOICE only.
- `ReviewViewModelTest`:
  - English exact match → CORRECT, `gradeReview` not called.
  - English no match → `gradeReview` called with `answerSource`.
  - `*` item, no match → INCORRECT locally with hint, no AI call.
  - Choice right → CORRECT, source CHOICE, no AI call; choice wrong → hint and second try.
  - Math → as today.
- `ReviewSchedulerTest`: English due cards sorted by level; Math order unchanged; picked set unchanged;
  bonus cards still after due cards.
- `ReviewRepository` fake test: `openSession(subject = TIENG_ANH)` picks only English; consumes English skips
  only; `subject = null` → same as today. `availability(subject)` counts only English.
- `RoomLessonRepositoryTest` (instrumented): `consumeSkips(profileId, TIENG_ANH)` leaves Math rows unchanged.
- KidMenu: English card shows only with English items (Compose UI test or a pure function test of the card state).
- Server:
  - `prompts.test.ts`: `PROMPT_NAMES` has 11; `ENGLISH_FOCUS` SPEAKING and SKILLS fill the placeholder;
    missing → SKILLS; `grade_review_en_v1` has `ANSWER_SOURCE`.
  - task-defs: `TIENG_ANH` → `grade_review_en_v1`; other subjects and `similar` unchanged.
  - `routes.test.ts`: `answerSource` missing (old app) is valid.
  - `push.test.ts`: `source = CHOICE` accepted.
  - `review-preview.test.ts` + `english-level.test.ts`: same order and levels as the Kotlin test examples.
  - `format.test.ts`: `stripMarkup`.

## Verification

1. `./gradlew assembleDebug testDebugUnitTest spotlessCheck`
2. `./gradlew connectedDebugAndroidTest` on the emulator (the Room skip query). It uninstalls the app at the end.
3. `cd server && npm run verify`
4. Emulator `Galaxy_Tab_S10_FE` + `tools/mock_claude_server.py` + local Worker (commands in `CLAUDE.md`):
   - Add an English lesson through the web editor with the markup examples from step 1. Approve it.
   - Kid menu shows "Ôn Tiếng Anh". Open it: only English cards, easy first.
   - Choice card: buttons; wrong tap → hint, option greyed out.
   - Right typed answer → no request in the mock log. Wrong spelling → one `grade-review` request.
   - 🎧 button and the 🔊 button make no crash (the emulator may have no en-US voice; checked on the real tablet later).
   - Screenshots of each step.
5. Real API test (allowed, about $0.10): local Worker with the real key in `server/.dev.vars`.
   - Needs 3 photos of Global Success 4 pages from the owner (the test folder has none). Without photos I run only
     the grading part (about 10 `GRADE_REVIEW` calls) and say so.
   - Check: English copied exactly, 8 items, valid markup, the SPEAKING mix, `*` only on personal answers.
6. Close the emulator, the mock server, the local Worker and the Gradle daemons I started.
7. Stop and ask the owner before: Worker deploy, tablet install, any change on the real tablet.

## Timeline

| Day | Work |
|---|---|
| 2/12 | Approve this plan. |
| 3/12 | Server (steps 7, 8, 11, 12) and tablet (steps 2–6, 9, 10). Tests. Emulator check. Real API test. |
| 4/12 | Owner: deploy the Worker, then install on the tablet. Check the en-US voice and the en-US mic with the child. |
| 4–6/12 | The child photographs the dialogue and sentence pattern pages of every semester 1 Unit (one lesson per Unit). |
| 5–11/12 | Owner approves about 2 Units a day, not all at once. Why: with the 3-day schedule an item is done 3 days after approval; spreading approvals keeps English practice going until 13/12. |
| 14/12 | Speaking exam. Set `ENGLISH_FOCUS = SKILLS` and deploy. |
| 15/12 → written exam | The child photographs vocabulary and reading pages. Skills practice. |

## Risks

- **3-day schedule and the exam.** All Units approved early → no English cards left after about 3 days.
  Mitigation: approve Units over several days. If it is still too short, a different English schedule is its own change.
- **English-only session and the §17 skip rules.** A wrong filter could consume Math skips. The instrumented test covers it.
- **Speaker/recognizer per card.** Moving `rememberVoiceInput` into the card scope could leave an old recognizer
  running. `cancel()` and `release()` must run when the language changes; a test with a fake covers it.
- **TTS language switch** may not work per utterance on Samsung. Fallback: `setVoice()` per part.
- **No en-US voice or recognizer** on the tablet. Fallback: Google TTS / Google speech in Settings; the child types.
- **The recognizer may not understand the child's English.** Biggest risk for 14/12. Check on 4/12. If it fails often,
  S1/S3/S4 fall back to typing, and speaking practice becomes "read aloud to the owner".
- **Markup errors from Claude.** A broken brace shows as plain text; the owner fixes it in the editor before approval.
- **Old app + new server.** An old tablet shows `{en:...}` as raw text and cannot send `CHOICE`.
  Order: deploy the Worker, install the new app, then approve English lessons.
- **`ENGLISH_FOCUS` is global.** It also changes English lessons of the grade 2 child. Today there are none.
- **Too easy for the exam.** Mostly words and patterns, on purpose. The owner can add harder items in the editor.
- **`answerLang` guesses wrong** for Vietnamese without tone marks ("ba"). The prompt asks for full tone marks.
- **Choice cards are guessable** (1 in 3). Only FIRST_TRY counts as correct, as today.
- **Exam Units unknown.** Semester 1 is usually Units 1–10. The owner should confirm with the teacher.
