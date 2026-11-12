# Plan v1: homework-buddy — app kiểm tra và ôn bài trên tablet (đã xong)

## Context

- Bạn (anh/chị) đang tự kiểm tra bài tập hằng ngày của 2 em (lớp 2 và lớp 4, sách Kết nối tri thức). Việc này tốn công.
- Ý tưởng gốc: `~/Downloads/y-tuong-app-kiem-tra-va-on-bai-android.md`.
- Hôm nay (2026-11-11) đã test đọc chữ viết tay:
  - Claude Haiku 5.5 đọc ngang gpt-6-luna. Trên dataset: CER 3.3% so với 3.9%, Haiku không đọc sai số nào.
  - AI tự báo "không chắc" chỉ bắt được dưới 50% lỗi đọc.
  - Kết quả: `~/MyApps/homework-checker-test/results/`. Quyết định: `~/MyApps/homework-checker-test/DECISIONS.md`.
- Kết quả mong muốn: các em tự kiểm tra bài và ôn bài trên tablet. App chỉ gọi bạn khi nó không xử lý được.

## Goal

- Tạo app Android mới `homework-buddy` (Kotlin + Jetpack Compose) cho 1 Samsung Galaxy Tab S10 FE dùng chung, có 2 hồ sơ.
- Làm theo thứ tự đã chọn:
  - M0: emulator tablet + setup + Claude client + eval.
  - M1: kiểm tra bài.
  - M2: gọi anh/chị (popup + Telegram + chế độ anh/chị).
  - M3: ôn bài + giọng nói.
  - M4: nhân vật 3D + streak.
- Ngoài phạm vi v1:
  - Backend, đồng bộ dữ liệu, app trên điện thoại.
  - Chấm khi không có mạng. Gemini/OpenAI. iOS. Bán app.
  - Chấm liên tục lúc em đang viết. Khoanh vùng chữ khó đọc trên ảnh (bounding box).

## Decisions

| Câu hỏi | Quyết định | Vì sao |
|---|---|---|
| Model AI | `claude-haiku-5-5`. Effort chọn bằng eval ở M0.4, bắt đầu với `LOW` | Điều khoản cho trẻ em và chi phí (`DECISIONS.md`) |
| Cách gọi API | SDK chính thức `com.anthropic:anthropic-java:3.8.0`. Chạy thử trên tablet ở M0.2. Nếu lỗi thì đổi hẳn sang raw HTTP (OkHttp + kotlinx) | Bạn chọn. SDK viết cho JVM, chưa được test trên Android |
| API key | `local.properties` → `BuildConfig`. Không commit. Nạp ít tiền, đặt giới hạn chi tiêu nếu Console có | App gia đình. Đây là ngoại lệ có chủ ý so với quy tắc của Remna ("không để key AI ở client") |
| Backend | Không có | Bạn xử lý mọi việc trên tablet |
| Push lên điện thoại | Telegram Bot API `sendMessage`. Chỉ gửi chữ: không ảnh, không tên thật | Không cần backend. Ảnh của em không rời khỏi tablet, trừ khi gửi cho Claude |
| Nơi bạn duyệt và sửa | Chế độ anh/chị trên tablet, có PIN | Bạn chọn |
| Xác nhận chữ app đọc | Em xác nhận **mọi câu** trước khi chấm. Có nút 🔊 đọc to | Lỗi đọc không bị tính thành lỗi của em |
| Chấm phép tính, điền số, so sánh | Code Kotlin (`ArithmeticChecker`), không dùng AI | Với số, code luôn đúng 100%. AI có thể tính sai |
| Chấm toán lời văn và Tiếng Việt | Haiku với structured output. Có trạng thái `CANNOT_GRADE` | Câu mở cần AI. `CANNOT_GRADE` thì chuyển cho bạn, không đoán |
| Sửa bài | Toán: bàn phím số lớn. Tiếng Việt: sửa trên vở rồi chụp lại câu đó | Bạn chọn |
| Lưu dữ liệu | Room3 3.0.3 + ảnh trong `filesDir`. Không backup lên cloud | Không có backend |
| DI và điều hướng | DI thủ công (`AppContainer`) + Navigation 3, giống lexio-compose | App nhỏ. Giống các app khác của bạn |
| Ảnh gửi Claude | CameraX. Resize để ≤ 4,784 visual tokens và cạnh dài ≤ 2,576 px | Giới hạn của high-resolution tier. Ảnh lớn hơn thì API tự thu nhỏ |
| Streak | Ngày có ≥1 buổi kiểm tra hoặc ôn đã xong. Chỉ T2–T6 là bắt buộc. Giờ `Asia/Ho_Chi_Minh`. Tính từ các buổi đã xong, không lưu bộ đếm | Bạn chọn. Bài học từ buổi design streak trước: lưu sự kiện, tính ra con số |
| Ôn bài | Em thêm bài, bạn duyệt. Lịch Leitner 3 hộp: 1, 3, 7 ngày | Bạn chọn. Leitner đơn giản, dễ test |
| Giọng nói | Android `SpeechRecognizer`, `vi-VN`. Dùng bản on-device nếu tablet có | Bạn chọn: có giọng nói trong v1 |
| 3D | **Đổi 2026-11-11:** cú mèo 2D vẽ bằng Compose (5 mood có animation), không dùng Blender/SceneView | Bạn chọn: nhẹ, miễn phí, không cần file GLB |
| An toàn cho trẻ em (Anthropic AUP) | Màn hình "Mình là trợ lý AI" ở đầu mỗi buổi. Không có chat tự do. System prompt an toàn. Log mọi lần gọi AI | Điều kiện bắt buộc của Anthropic cho sản phẩm có trẻ em dùng |
| Thiết bị test | Emulator mới `Galaxy_Tab_S10_FE` (profile `pixel_tablet`, sửa thành 2304×1440, image Android 37.1 có sẵn). Xóa `Pixel_API_28` và image android-28. Test cuối cùng trên tablet thật | Bạn chọn. Không có profile Samsung. Ổ đĩa chỉ còn 16 GB trống |
| Ảnh test trên emulator | Bản debug có nút "Chọn ảnh từ thư viện" bên cạnh nút chụp | Camera emulator là camera giả. Cách này dùng được ảnh vở thật và ảnh dataset |
| Kiểm tra "done" mỗi milestone | `./gradlew assembleDebug testDebugUnitTest spotlessCheck` + skill `verify-change-android` | Giống Remna |

## Files

Dự án mới: `/Users/thanh/MyApps/homework-buddy`. Package: `com.dong.homeworkbuddy`. Gọi `app/src/main/kotlin/com/dong/homeworkbuddy/` là `src/`.

| Path | Thay đổi |
|---|---|
| `settings.gradle.kts`, `build.gradle.kts`, `gradle/libs.versions.toml` | Tạo mới. Lấy version từ lexio-compose |
| `app/build.gradle.kts` | Tạo mới. `minSdk 26`, BuildConfig cho secrets, Spotless |
| `CLAUDE.md`, `.gitignore`, `.editorconfig`, `README.md` | Quy tắc dự án, cách setup Telegram |
| `src/HomeworkBuddyApp.kt`, `src/AppContainer.kt` | Application + DI thủ công |
| `src/core/common/AppResult.kt` | `AppResult<T>`: lỗi là giá trị, không throw qua các layer |
| `src/core/ai/` | `ClaudeClient.kt`, `ImagePreparer.kt`, `Schemas.kt`, `PromptStore.kt`, `AiCallLogger.kt` |
| `app/src/main/assets/prompts/` | `system_child_safety.md`, `read_v1.md`, `read_single_v1.md`, `grade_v1.md`, `extract_lesson_v1.md`, `grade_review_v1.md` |
| `src/core/data/` | `AppDatabase.kt`, entities, DAOs |
| `src/core/time/AppClock.kt` | Giờ hiện tại và ngày theo `Asia/Ho_Chi_Minh` |
| `src/feature/profile/` | Chọn hồ sơ, màn hình "Mình là trợ lý AI" |
| `src/feature/check/` | Chụp, đọc, xác nhận, chấm, sửa: `CheckFlowViewModel.kt`, `CheckRepository.kt`, `ArithmeticChecker.kt`, các screen |
| `src/feature/help/` | `HelpRepository.kt`, `TelegramNotifier.kt`, `NotifyWorker.kt`, `HelpPopup.kt` |
| `src/feature/parent/` | PIN, danh sách cần xem, duyệt bài, log AI |
| `src/feature/review/` | Thêm bài, buổi ôn, `ReviewScheduler.kt`, `SpeechInput.kt` |
| `src/feature/character/` | `CharacterView.kt`, `StreakCalculator.kt` |
| `app/src/main/assets/models/character.glb` | Nhân vật 3D từ Blender |
| `app/src/test/...` | Unit test và `eval/ReadingEvalTest.kt` |

## Steps

### M0.0 — Emulator tablet (làm đầu tiên, sau khi bạn duyệt plan)

Xóa emulator cũ. Bạn đã đồng ý xóa cả AVD và system image:

```bash
SDK=~/Library/Android/sdk
$SDK/cmdline-tools/latest/bin/avdmanager delete avd -n Pixel_API_28                              # 3.2 GB
$SDK/cmdline-tools/latest/bin/sdkmanager --uninstall "system-images;android-28;google_apis;arm64-v8a"  # 2.6 GB
```

Tạo emulator giống Galaxy Tab S10 FE (dùng image đã có, không tải thêm):

```bash
$SDK/cmdline-tools/latest/bin/avdmanager create avd -n Galaxy_Tab_S10_FE \
  -k "system-images;android-37.1;google_apis_playstore_ps16k;arm64-v8a" -d pixel_tablet
```

Sửa `~/.android/avd/Galaxy_Tab_S10_FE.avd/config.ini`:

```ini
hw.lcd.width=2304
hw.lcd.height=1440
hw.lcd.density=280
hw.camera.back=virtualscene
hw.camera.front=webcam0
disk.dataPartition.size=8G
```

- Màn hình 10.9 inch. Độ phân giải lấy theo Tab S9 FE, vì S10 FE dùng cùng màn hình. Density 280 là con số gần đúng.
- Tablet thật chạy Android 15 (One UI 7) hoặc bản mới hơn. Emulator chạy Android 37.1. Vì vậy vẫn phải test trên tablet thật.
- Kiểm tra: `emulator -avd Galaxy_Tab_S10_FE` khởi động được, và `adb devices` thấy emulator.
- Không xóa 2 emulator `Pixel_10_Pro` và `Pixel_10_Pro_XL`.

### M0.1 — Tạo project

`gradle/libs.versions.toml` (version lấy từ lexio-compose; version mới thì chọn bản stable lúc làm và ghi vào catalog):

```toml
[versions]
agp = "9.3.2"
kotlin = "2.3.21"
ksp = "2.3.11"
composeBom = "2026.08.00"
navigation3 = "1.1.7"
room3 = "3.0.3"
workManager = "2.12.0"
datastore = "1.3.0"
okhttp = "5.5.0"
kotlinxSerialization = "1.11.0"
anthropic = "3.8.0"
# mới, chọn lúc làm: camerax, sceneview, spotless (Remna dùng 8.9.0)
```

`app/build.gradle.kts`:

```kotlin
val secrets = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use(::load)
}
android {
    namespace = "com.dong.homeworkbuddy"
    defaultConfig {
        minSdk = 26          // Jackson trong anthropic-java cần API 26+
        targetSdk = 37
        buildConfigField("String", "CLAUDE_API_KEY", "\"${secrets.getProperty("claude.apiKey", "")}\"")
        buildConfigField("String", "TELEGRAM_BOT_TOKEN", "\"${secrets.getProperty("telegram.botToken", "")}\"")
        buildConfigField("String", "TELEGRAM_CHAT_ID", "\"${secrets.getProperty("telegram.chatId", "")}\"")
    }
    buildTypes { release { isMinifyEnabled = false } }  // giống các app khác của bạn
}
```

- Tạo `CLAUDE.md` với các quy tắc: `AppResult<T>`, không commit secrets, viết test cho hành vi mới, Conventional Commits, kiểm tra done.
- Why: R8 tắt trong release giống Remna và Lexio. Vì vậy rủi ro R8 làm hỏng SDK là thấp.

### M0.2 — `ClaudeClient` + chạy thử SDK trên tablet

`src/core/ai/ClaudeClient.kt`:

```kotlin
class ClaudeClient(
    private val client: AnthropicClient,        // AnthropicOkHttpClient.builder().apiKey(BuildConfig.CLAUDE_API_KEY).maxRetries(3).build()
    private val logger: AiCallLogger,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    suspend fun <T> structured(
        kind: AiCallKind,                       // READ, READ_SINGLE, GRADE, EXTRACT_LESSON, GRADE_REVIEW
        system: String,
        images: List<PreparedImage>,
        text: String,
        schema: JsonSchema,
        effort: OutputConfig.Effort,
        maxTokens: Long,
        decode: (String) -> T,                  // kotlinx-serialization
    ): AppResult<T>
}
```

Phần tạo request (tên class lấy từ docs và source của SDK):

```kotlin
val params = MessageCreateParams.builder()
    .model("claude-haiku-5-5")
    .maxTokens(maxTokens)
    .system(system)
    .addUserMessageOfContentBlockParams(
        images.map { img ->
            ContentBlockParam.ofImage(ImageBlockParam.builder()
                .source(Base64ImageSource.builder().data(img.base64)
                    .mediaType(Base64ImageSource.MediaType.IMAGE_JPEG).build())
                .build())
        } + ContentBlockParam.ofText(TextBlockParam.builder().text(text).build()))
    .outputConfig(OutputConfig.builder()
        .effort(effort)
        .format(JsonOutputFormat.builder().schema(schema.toSdk()).build())
        .build())
    .build()
```

- Gọi `client.messages().create(params)` trên `io`.
- Kiểm tra `stopReason()` trước khi đọc nội dung:
  - `refusal` → `AppResult.Error(AiError.Refused)`.
  - `max_tokens` → `AiError.Truncated`.
- Chỉ đọc block `text`. Bỏ qua block `thinking`, vì Haiku 5.5 bật thinking mặc định.
- Bắt lỗi theo thứ tự: `RateLimitException` → `InternalServerException` → `AnthropicServiceException` → `AnthropicIoException`. Đổi mỗi lỗi thành `AiError`.
- `AiCallLogger` lưu: kind, model, input/output tokens, chi phí ước tính, thời gian, JSON trả về.
- Không gửi `temperature`, `top_p`, `top_k`. API version `2026-10-21` trả 400 nếu có.
- Chưa xác nhận: cách truyền schema thủ công vào `JsonOutputFormat` và tên getter của usage tokens. Kiểm tra bằng `javap` và lỗi compiler khi build.
- Chạy thử: màn hình debug "AI test" gửi 1 ảnh và hiện JSON trả về. Chạy trên tablet bằng cả bản debug và release.
- Điều kiện để đổi sang raw HTTP: crash, `ClassNotFound`, hoặc lỗi Jackson trên tablet. Khi đổi: dùng `POST /v1/messages` với header `x-api-key` và `anthropic-version: 2026-10-21`. Giữ nguyên interface `ClaudeClient`.

### M0.3 — `ImagePreparer`

`src/core/ai/ImagePreparer.kt`:

```kotlin
object ImagePreparer {
    const val MAX_EDGE = 2576
    const val MAX_VISUAL_TOKENS = 4784
    fun visualTokens(w: Int, h: Int): Int = ceil(w / 28.0).toInt() * ceil(h / 28.0).toInt()
    fun targetSize(w: Int, h: Int): Size        // giảm scale đến khi đạt cả 2 giới hạn; không phóng to
    fun prepare(file: File): PreparedImage      // xoay theo EXIF, resize, JPEG quality 85, base64
}
```

- Ví dụ: ảnh 3024×4032 → 1659×2212 = 4,740 visual tokens.

### M0.4 — Eval để chọn effort

`app/src/test/kotlin/com/dong/homeworkbuddy/eval/ReadingEvalTest.kt`:

```kotlin
@Test fun readAll() {
    val key = System.getenv("CLAUDE_EVAL_KEY") ?: return   // không có key thì bỏ qua
    // đọc ảnh ở ~/MyApps/homework-checker-test/{photos-real,dataset}
    // gọi ClaudeClient thật với read_v1.md, effort lấy từ env CLAUDE_EVAL_EFFORT
    // ghi results/app-v1-<effort>/<name>.txt theo format của prompt-dataset.md
}
```

- Sau đó chấm điểm bằng script đã có: `python3 -I ~/MyApps/homework-checker-test/scoring/score.py ...`.
- Chọn effort thấp nhất mà CER không cao hơn mức tốt nhất quá 1 điểm %.
- Ghi kết quả vào `DECISIONS.md`.
- Why: dùng đúng code và prompt của app, và dùng lại script chấm điểm đã viết hôm nay.

### M1.1 — Data model

`src/core/data/entities/`:

```kotlin
@Entity data class Profile(@PrimaryKey val id: String, val nickname: String, val grade: Int)
@Entity data class CheckSession(@PrimaryKey val id: String, val profileId: String,
    val startedAt: Instant, val completedAt: Instant?)
@Entity data class Photo(@PrimaryKey val id: String, val sessionId: String,
    val kind: PhotoKind /* TASK, ANSWER, FIX */, val path: String)
@Entity data class Question(@PrimaryKey val id: String, val sessionId: String, val index: Int,
    val label: String, val type: QuestionType, val taskText: String,
    val readAnswer: String, val confirmedAnswer: String?, val readFixedByKid: Boolean,
    val status: QuestionStatus, val outcome: Outcome?, val helpLevel: Int)
@Entity data class Attempt(@PrimaryKey val id: String, val questionId: String,
    val answer: String, val source: AttemptSource /* PHOTO, KEYPAD */, val correct: Boolean?, val at: Instant)
@Entity data class AiCallLog(@PrimaryKey val id: String, val kind: AiCallKind, val model: String,
    val inputTokens: Long, val outputTokens: Long, val costMicroUsd: Long, val ok: Boolean, val at: Instant)

enum class QuestionStatus { READ, CONFIRMED, CORRECT, INCORRECT, NEEDS_HELP }
enum class Outcome { FIRST_TRY, AFTER_HINT, AFTER_GUIDANCE, BY_PARENT }
```

- `readFixedByKid` cho biết app đọc sai bao nhiêu lần khi dùng thật. Chế độ anh/chị hiện con số này.
- `Outcome` phân biệt: đúng ngay, đúng sau gợi ý, đúng sau nhiều hướng dẫn (lấy từ file ý tưởng).

### M1.2 — Hồ sơ + "Mình là trợ lý AI"

`src/feature/profile/ProfileChooserScreen.kt`, `AiNoticeScreen.kt`:

```kotlin
@Composable fun AiNoticeScreen(onContinue: () -> Unit)
// "Mình là trợ lý AI, không phải người thật. Mình có thể đọc sai,
//  nên em kiểm tra giúp mình nhé!" + nút 🔊 + nút "Bắt đầu"
```

- Hiện ở đầu mỗi buổi kiểm tra và mỗi buổi ôn.
- Hồ sơ (biệt danh, lớp) được tạo trong chế độ anh/chị (M2). Ở M1, tạo 2 hồ sơ mẫu.

### M1.3 — Chụp ảnh

`src/feature/check/CaptureScreen.kt`:

```kotlin
@Composable fun CaptureScreen(step: CaptureStep /* TASK, ANSWER */, onCaptured: (File) -> Unit)
// CameraX ImageCapture, CAPTURE_MODE_MAXIMIZE_QUALITY; xem lại ảnh; nút "Chụp lại"; thêm trang nếu cần
```

- Lưu ảnh ở `filesDir/photos/<sessionId>/<photoId>.jpg`.
- Thứ tự chụp: trang đề trong sách, rồi trang bài làm trong vở. Mỗi loại có thể có nhiều trang.
- Chỉ trong bản debug: nút "Chọn ảnh từ thư viện" (`PickVisualMedia`).
  - Đưa ảnh vào emulator: `adb push photo.jpg /sdcard/Pictures/`.
- Camera sau của tablet là 13 MP, nên ảnh luôn được `ImagePreparer` thu nhỏ trước khi gửi.

### M1.4 — Gọi AI đọc bài

`app/src/main/assets/prompts/read_v1.md` lấy các quy tắc từ `prompt-doc-chu.md`: chép chính xác, không sửa lỗi, ghi chỗ không chắc.

`src/core/ai/Schemas.kt`:

```kotlin
@Serializable data class ReadResult(
    val imageQuality: ImageQuality,          // CLEAR, BLURRY, UNREADABLE
    val passageText: String,                 // đoạn đọc (bài đọc hiểu), "" nếu không có
    val questions: List<ReadQuestion>,
)
@Serializable data class ReadQuestion(
    val label: String,                       // "Bài 2a"
    val type: QuestionType,                  // ARITHMETIC, FILL_BLANK, COMPARE, WORD_PROBLEM, READING, OTHER
    val taskText: String,                    // đề (chữ in)
    val answerLines: List<String>,           // bài làm, chép nguyên văn
    val math: MathItem,                      // các trường "" nếu không phải toán tính
    val unsure: List<String>,
)
@Serializable data class MathItem(val left: String, val op: String, val right: String, val result: String)
```

- Mọi field đều là `required`, mọi object có `additionalProperties: false`. Không dùng `minimum`/`maxLength`.
- Why: structured output không hỗ trợ các ràng buộc đó. Schema phẳng thì ít lỗi hơn.
- `UNREADABLE` → app bảo em chụp lại. Sau 2 lần vẫn không đọc được → tạo yêu cầu gọi anh/chị.

### M1.5 — Em xác nhận mọi câu

`src/feature/check/ConfirmScreen.kt`:

```kotlin
@Composable fun ConfirmScreen(
    photo: File,                              // ảnh, phóng to được bằng 2 ngón tay
    item: ConfirmItem,                        // "App đọc được: 27 + 18 = 35"
    onCorrect: () -> Unit,                    // "Đúng rồi"
    onWrong: (WrongAction) -> Unit,           // RETAKE, EDIT_NUMBERS (chỉ toán), CALL_PARENT
    onSpeak: () -> Unit,                      // 🔊 TextToSpeech vi-VN
)
```

- Mỗi câu một thẻ, chữ lớn.
- Khi em sửa số → lưu `readFixedByKid = true`.

### M1.6 — Chấm bài

`src/feature/check/ArithmeticChecker.kt`:

```kotlin
sealed interface MathVerdict {
    data object Correct : MathVerdict
    data class Incorrect(val expected: String) : MathVerdict
    data object CannotParse : MathVerdict     // → chấm bằng AI
}
object ArithmeticChecker {
    fun check(item: MathItem, type: QuestionType): MathVerdict
    // + − × :  so sánh > < =  điền số; số nguyên (BigInteger); bỏ dấu chấm ngăn nghìn "1.250"
}
```

`app/src/main/assets/prompts/grade_v1.md` + schema:

```kotlin
@Serializable data class GradeResult(
    val verdict: Verdict,                    // CORRECT, INCORRECT, CANNOT_GRADE
    val messageForKid: String,               // ngắn, cụ thể, thân thiện
    val hints: List<String>,                 // 3 mức: nhẹ → ví dụ tương tự
    val cannotGradeReason: String,           // "" nếu chấm được
)
```

- Mỗi câu không phải phép tính sẽ có 1 lần gọi AI. Input: đề, đoạn đọc, câu trả lời đã được em xác nhận. Không gửi lại ảnh.
- Toán có lời văn: chỉ `CORRECT` khi đúng cả phép tính, đáp số và đơn vị. Nếu đọc được phép tính cuối, `ArithmeticChecker` kiểm tra thêm phép tính đó.
- Câu hỏi mở ("Em thích nhân vật nào? Vì sao?"): chấm theo ý và căn cứ trong bài, không theo câu mẫu.
- Why: chấm bằng chữ đã xác nhận, nên lỗi đọc không lọt vào bước chấm.

### M1.7 — Kết quả + sửa bài

`src/feature/check/ResultScreen.kt`, `FixMathScreen.kt`, `CheckFlowViewModel.kt`:

```kotlin
data class CheckUiState(val step: CheckStep, val questions: List<QuestionUi>, val busy: Boolean, val error: UiError?)
sealed interface CheckEvent { data class ShowHelpPopup(val questionId: String) : CheckEvent }

class CheckFlowViewModel(...) : ViewModel() {
    val uiState: StateFlow<CheckUiState>
    val events: Flow<CheckEvent>              // Channel → Flow, giống Remna
    fun onConfirm(questionId: String, ok: Boolean)
    fun onMathFix(questionId: String, answer: String)
    fun onRetakeAnswer(questionId: String, photo: File)   // read_single_v1 → xác nhận → chấm
    fun onHint(questionId: String)                        // helpLevel 0 → 3
    fun onCallParent(questionId: String)
}
```

- Đúng → lời khen ngắn và cụ thể.
- Sai → gợi ý mức 1. Em có thể mở mức 2 và 3.
  - Gợi ý cho phép tính lấy từ mẫu có sẵn theo phép tính (ví dụ: "Em kiểm tra phần nhớ nhé"). Không cần gọi AI.
- Toán: em nhập lại bằng `NumberPad`, `ArithmeticChecker` chấm ngay.
- Tiếng Việt: em sửa trên vở, chụp lại câu đó, xác nhận, rồi app chấm lại.
- Sai 3 lần, hoặc đã dùng hết gợi ý mức 3 → app hiện nút "Gọi anh/chị".
- Cuối buổi: tổng kết số câu đúng ngay, đúng sau gợi ý, và số câu cần anh/chị. Lưu `completedAt`.

### M2.1 — Yêu cầu gọi anh/chị + popup

`src/feature/help/HelpRepository.kt`:

```kotlin
@Entity data class HelpRequest(@PrimaryKey val id: String, val questionId: String?, val lessonId: String?,
    val profileId: String, val reason: HelpReason /* CANNOT_GRADE, TOO_MANY_TRIES, KID_ASKED, UNREADABLE, LESSON_REVIEW */,
    val status: HelpStatus /* OPEN, RESOLVED */, val createdAt: Instant, val resolvedAt: Instant?)

class HelpRepository(...) {
    suspend fun open(req: HelpRequest): AppResult<Unit>   // lưu DB rồi enqueue NotifyWorker
}
```

- `HelpPopup`: "Câu này mình chưa chấm được. Em gọi anh/chị nhé! Mình đã nhắn cho anh/chị rồi."
- Em vẫn làm tiếp được các câu khác.

### M2.2 — Telegram

`src/feature/help/TelegramNotifier.kt`, `NotifyWorker.kt`:

```kotlin
class TelegramNotifier(private val http: OkHttpClient, private val token: String, private val chatId: String) {
    suspend fun send(text: String): AppResult<Unit>   // POST https://api.telegram.org/bot<token>/sendMessage
}                                                     // {chat_id, text}; kiểm tra "ok": true; 429 → retry_after

WorkManager.getInstance(ctx).enqueueUniqueWork(
    "help-${req.id}", ExistingWorkPolicy.KEEP,
    OneTimeWorkRequestBuilder<NotifyWorker>()
        .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
        .setInputData(workDataOf("helpId" to req.id)).build())
```

- Tin nhắn: "🔔 Bé <biệt danh> cần anh/chị xem 1 câu (Toán, Bài 2a). Mở tablet → Chế độ anh/chị."
- Why: tên work là duy nhất cho mỗi yêu cầu. Nếu em bấm 2 lần, bạn chỉ nhận 1 tin. Nếu mất mạng, tin được gửi khi có mạng lại.
- Setup một lần (ghi trong `README.md`):
  1. Tạo bot bằng BotFather.
  2. Gửi `/start` cho bot.
  3. Lấy `chat_id` từ `getUpdates`.
  4. Điền vào `local.properties`.

### M2.3 — Chế độ anh/chị

`src/feature/parent/`:

```kotlin
class PinStore(dataStore: DataStore<Preferences>) {
    suspend fun set(pin: String)                // salt + PBKDF2, không lưu PIN gốc
    suspend fun verify(pin: String): Boolean    // sai 5 lần → khóa 1 phút
}
@Composable fun ParentHomeScreen(...)   // danh sách cần xem, hồ sơ, tỷ lệ app đọc sai, chi phí AI tháng này
@Composable fun HelpReviewScreen(...)   // ảnh, chữ app đọc, chữ em xác nhận, các lần thử, lý do
// Hành động: "Đúng", "Sai + ghi chú cho em", "Sửa chữ rồi chấm lại" → cập nhật Question, RESOLVED
```

- Vào chế độ anh/chị: giữ logo 3 giây, rồi nhập PIN.
- Lần tới em mở hồ sơ, em thấy kết quả bạn đã xem.
- Màn hình log AI: mỗi lần gọi AI và chi phí. Đây là phần "theo dõi" mà guidelines của Anthropic yêu cầu.

### M3.1 — Thêm bài và duyệt

`src/feature/review/`, prompt `extract_lesson_v1.md`:

```kotlin
@Entity data class Lesson(@PrimaryKey val id: String, val profileId: String, val subject: Subject,
    val title: String, val pages: String, val sourceText: String, val status: LessonStatus /* PENDING_REVIEW, READY, REJECTED */)
@Entity data class ReviewItem(@PrimaryKey val id: String, val lessonId: String, val question: String,
    val criteria: String, val sourceQuote: String, val origin: Origin /* BOOK, GENERATED */,
    val box: Int, val dueDate: LocalDate, val approved: Boolean)
```

- Em bấm "Thêm bài hôm nay" và chụp 1–4 trang.
- AI trả về: tên bài, nội dung, câu hỏi có sẵn trong sách, và câu hỏi thêm. Mỗi câu hỏi thêm phải có tiêu chí chấm và câu trích từ bài làm căn cứ.
  - Câu không có căn cứ thì bỏ.
- Bài ở trạng thái `PENDING_REVIEW`. App gửi Telegram "cần duyệt" (dùng lại `NotifyWorker`).
- Bạn sửa hoặc xóa câu trong `LessonReviewScreen`, rồi bấm duyệt → `READY`.

### M3.2 — Buổi ôn + giọng nói

`src/feature/review/ReviewScheduler.kt`, `SpeechInput.kt`:

```kotlin
object ReviewScheduler {
    fun pick(items: List<ReviewItem>, today: LocalDate, max: Int = 5): List<ReviewItem>  // câu sai trước, rồi câu mới, rồi câu cũ
    fun next(item: ReviewItem, correct: Boolean, today: LocalDate): ReviewItem            // đúng: hộp+1 (1/3/7 ngày); sai: hộp 1, ôn lại ngày mai
}
class SpeechInput(ctx: Context) {
    fun listen(): Flow<SpeechEvent>   // on-device nếu có (API 31+), nếu không thì SpeechRecognizer mặc định; "vi-VN"
}
```

- Mỗi buổi khoảng 3–5 phút.
- Em trả lời bằng giọng nói. App hiện chữ nghe được, em xác nhận (cùng quy tắc với M1.5), rồi `grade_review_v1` chấm.
- Nếu tablet không nhận dạng giọng nói được, em gõ câu trả lời.

### M4.1 — Nhân vật 3D

> **Đổi 2026-11-11 (bạn chọn):** không dùng Blender và SceneView. Nhân vật là cú mèo 2D vẽ bằng code Compose (`feature/character/OwlCharacter.kt`), vẫn 5 mood. Menu: cú lớn + streak. Trong lúc làm bài: cú nhỏ ở góc. CHEER khi xong buổi đầu tiên trong ngày, lời khen đặc biệt ở mốc 5/10/20/30/50/100 ngày. Contract: `feature/character/CharacterContract.kt`. Phần bên dưới là kế hoạch cũ.

`src/feature/character/CharacterView.kt`, `app/src/main/assets/models/character.glb`:

```kotlin
enum class Mood { IDLE, HAPPY, CHEER, THINK, ENCOURAGE }
@Composable fun CharacterView(mood: Mood, modifier: Modifier = Modifier)
// SceneView: tải GLB, chạy animation có tên trùng với mood; tên API của SceneView kiểm tra lúc làm
```

- File từ Blender:
  - Một file GLB có 5 animation, tên trùng với `Mood`.
  - Dưới khoảng 20k tam giác, texture tối đa 1024 px.
- Cách đổi mood:
  - Đúng → `HAPPY`.
  - Đang đọc ảnh → `THINK`.
  - Đạt mốc streak → `CHEER`.
  - Sai → `ENCOURAGE`.

### M4.2 — Streak

`src/feature/character/StreakCalculator.kt`:

```kotlin
object StreakCalculator {
    /** doneDays: các ngày (giờ VN) có ≥1 buổi kiểm tra hoặc ôn đã xong. */
    fun current(doneDays: Set<LocalDate>, today: LocalDate): Int
}
```

- Đi lùi từ hôm nay:
  - Hôm nay chưa xong → bắt đầu đếm từ hôm qua. Hôm nay chưa kết thúc nên không làm đứt streak.
  - T2–T6 không làm → dừng đếm.
  - T7/CN không làm → bỏ qua, không đứt. T7/CN có làm → vẫn cộng 1.
- `doneDays` lấy từ `completedAt` của các buổi, đổi sang `LocalDate` bằng `AppClock` (`Asia/Ho_Chi_Minh`). Mỗi em có streak riêng.

## Tests

- `ImagePreparerTest` → 3024×4032 thành 1659×2212 và ≤ 4,784 tokens; ảnh ngang; ảnh nhỏ thì không phóng to.
- `ArithmeticCheckerTest` → `27 + 18 = 35` là sai (đúng là 45); trừ có nhớ; × và :; điền số `35 + _ = 50`; so sánh `45 > 38`; số lớn của lớp 4; "1.250"; input lạ → `CannotParse`.
- `ClaudeClientTest` (MockWebServer, đổi base URL của SDK) → request có model, các block ảnh, `output_config.effort` và `format`; `refusal` → `Refused`; `max_tokens` → `Truncated`; bỏ qua block thinking; 429 → retry rồi báo lỗi; có ghi log usage.
- `SchemaDecodeTest` → JSON đúng thì parse được; thiếu field → `AppResult.Error`.
- `CheckFlowViewModelTest` (Turbine, fake repo):
  - Đọc → xác nhận hết → chấm → sửa toán → `AFTER_HINT`.
  - `CANNOT_GRADE` → 1 `HelpRequest` và event popup.
- `TelegramNotifierTest` (MockWebServer) → body đúng; `ok:false` → lỗi; 429 → dùng `retry_after`.
- `NotifyWorkerTest` (work-testing) → bấm "Gọi anh/chị" 2 lần thì chỉ có 1 work.
- `PinStoreTest` → đúng/sai PIN; khóa sau 5 lần sai.
- `ReviewSchedulerTest` → di chuyển giữa các hộp; ngày đến hạn theo giờ VN.
- `StreakCalculatorTest` → T7/CN bỏ qua; hôm nay chưa xong; thiếu T3 thì đứt; buổi lúc 23:30 và 00:30 giờ VN rơi vào 2 ngày khác nhau; 2 buổi cùng ngày tính 1 lần.
- DAO tests (instrumented) → cập nhật trạng thái `Question` và `HelpRequest`.
- `ReadingEvalTest` → chỉ chạy bằng tay khi có `CLAUDE_EVAL_KEY`.

## Verification

1. `./gradlew assembleDebug testDebugUnitTest spotlessCheck` sau mỗi milestone.
2. M0.0: `emulator -list-avds` có `Galaxy_Tab_S10_FE` và không còn `Pixel_API_28`. Emulator khởi động ở màn hình ngang 2304×1440.
3. M0.2: chạy app trên emulator tablet, rồi trên Galaxy Tab S10 FE thật. Màn hình "AI test" gửi 1 ảnh → hiện JSON. Làm lại với bản release.
3. M0.4:
   - `CLAUDE_EVAL_KEY=… CLAUDE_EVAL_EFFORT=low ./gradlew testDebugUnitTest --tests '*ReadingEvalTest'`, rồi chạy `score.py`.
   - Làm lại với `medium`. Ghi CER của mỗi mức vào `DECISIONS.md`.
4. M1 trên tablet, với một trang vở toán có lỗi cố ý (`27 + 18 = 35`):
   - Em xác nhận chữ app đọc.
   - App báo ❌ và hiện gợi ý.
   - Em nhập 45.
   - App báo ✅ và lưu outcome `AFTER_HINT`.
5. M1 với một câu đọc hiểu: chấm đúng một câu trả lời hợp lý nhưng khác câu mẫu.
6. M2:
   - Dùng ảnh mờ, hoặc câu không chấm được → popup hiện, và Telegram tới điện thoại trong vòng 1 phút.
   - Tắt Wi-Fi rồi bấm "Gọi anh/chị" → tin tới sau khi bật lại Wi-Fi.
7. M2: PIN sai thì bị từ chối. Xử lý một yêu cầu → em thấy kết quả.
8. M3: em thêm bài → Telegram "cần duyệt" → bạn duyệt → buổi ôn có giọng nói chạy được.
9. M4: các animation chạy đúng mood. Streak đúng với các tình huống trong test.
10. Chi phí: so tổng tiền tháng trong màn hình log AI với Usage trên Claude Console.
11. Chạy skill `verify-change-android` cho mỗi milestone.

## Risks

- Haiku đọc chữ của hai em kém hơn dataset.
  - Đo bằng ảnh vở thật ở M0.4.
  - Nếu CER cao: cải thiện prompt, effort, cách chụp và bước em xác nhận chữ. Không đổi model: người dùng chốt chỉ dùng Haiku 5.5 (2026-11-11).
- Em bấm "Đúng rồi" mà không xem kỹ → lỗi đọc lọt qua.
  - Có nút 🔊 đọc to.
  - Theo dõi tỷ lệ `readFixedByKid`.
  - Bạn xem lại vài buổi mỗi tuần.
- `anthropic-java` lỗi trên Android → đổi sang raw HTTP, giữ interface. Mất thêm khoảng 1 ngày.
- API key và Telegram token nằm trong APK, có thể bị lấy ra.
  - Nạp ít tiền, đặt giới hạn chi tiêu, không chia sẻ APK.
  - Đổi key hoặc token nếu nghi bị lộ.
- Thinking tokens tính như output → chi phí cao hơn ước tính $0.57/tháng. `AiCallLog` ghi chi phí thật.
- Dữ liệu trẻ em:
  - Ảnh chỉ lưu trên tablet. Anthropic xóa dữ liệu API trong 30 ngày.
  - Telegram không có ảnh hay tên thật.
  - Nên xin bố mẹ hai em đồng ý.
- Guidelines của Anthropic yêu cầu ghi việc tuân thủ luật (như COPPA) trên trang công khai. App gia đình không có trang công khai, nên phần này chưa rõ. Giữ: thông báo AI, prompt an toàn, log.
- `SpeechRecognizer`: tablet có thể không có bản on-device, khi đó âm thanh được gửi tới dịch vụ của Google. Cần kiểm tra trên tablet thật.
- SceneView/Filament có thể chậm trên tablet, hoặc file GLB quá nặng.
  - Đo FPS ở M4.
  - Nếu chậm, dùng animation 2D thay thế.
- Lớp 4 có phân số và số thập phân. `ArithmeticChecker` v1 chưa hỗ trợ → `CannotParse` → chấm bằng AI.
- AI ghép sai đề với bài làm khi đề và bài ở 2 ảnh khác nhau → em thấy sai ở bước xác nhận → chụp lại hoặc gọi anh/chị.
- Emulator không giống hẳn Galaxy Tab S10 FE: khác One UI, camera, GPU, phiên bản Android. Lỗi SDK, camera hay 3D có thể chỉ xuất hiện trên tablet thật → test trên tablet thật ở M0.2 và cuối mỗi milestone.
- Ổ đĩa gần đầy: còn khoảng 22 GB sau khi xóa. Emulator và Gradle cache có thể dùng hết chỗ trống → kiểm tra `df -h` trước khi build.
- Streak chưa xử lý ngày lễ (Tết, nghỉ hè). Thêm "ngày nghỉ" trong chế độ anh/chị sau v1, nếu cần.
