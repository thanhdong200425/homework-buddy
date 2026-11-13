# Plan: Phần thưởng theo streak (rewards)

## Context

- Bạn muốn các em học đều mỗi ngày. Streak hiện tại chỉ là con số, nên chưa đủ động lực.
- Bạn đã chọn các điều sau (qua 3 lượt câu hỏi):
  - Chỉ gia đình mình dùng, không thu tiền.
  - Anh/chị tạo và sửa phần thưởng **chỉ trên web**. Phần thưởng gồm emoji + tên.
  - Mỗi em có **nhiều mốc**. Hai em có thể có phần thưởng khác nhau cho cùng mốc.
  - Em nhận **1 lần mỗi chuỗi streak**. ~~Chỉ **chuỗi mới** (bắt đầu sau khi tạo phần thưởng) mới được tính.~~
    - **Đổi ngày 2026-11-13 (bạn chọn):** chuỗi đang có cũng được tính, kể cả các ngày trước khi tạo phần thưởng.
      Điều kiện: chuỗi có ít nhất 1 ngày học từ ngày tạo phần thưởng trở đi (giờ VN). Xem `server/CONTRACT.md` §15.
    - Lý do: với luật cũ, em đang có chuỗi thì phải nghỉ 1 ngày học (T2–T6) rồi mới nhận được.
  - Phần thưởng **ẩn** đến khi đạt mốc. Khi nhận: **popup chúc mừng** và nút "🎁 Phần thưởng (n)".
  - Em bấm "Dùng" → confirm dialog → hết. **Không có nút hoàn lại.**
  - Khi em dùng: Worker gửi **Telegram** cho anh/chị.
  - Sửa hoặc xoá phần thưởng trên web **không đổi** phần thưởng em đã nhận.
  - Web có lịch sử đã dùng / chưa dùng của từng em.
- Bạn chọn `skip-design`, nên plan này là spec.

## Goal

- Web: thêm tab "Phần thưởng" ở trang của em, để tạo, sửa, xoá phần thưởng và xem lịch sử.
- Server: tự tạo 1 "lượt nhận" (grant) khi một chuỗi mới đạt mốc (từ 2026-11-13: cả chuỗi đang có, xem Context), rồi gửi xuống tablet qua `change_feed`.
- Tablet: popup + nút ở KidMenu, màn hình "Phần thưởng", confirm dialog, dùng 1 lần.
- Ngoài scope:
  - Hoàn lại, hết hạn, ảnh phần thưởng.
  - Telegram lúc em nhận phần thưởng.
  - Hiện phần thưởng sắp tới.
  - Sửa phần thưởng trên tablet.
  - PIN riêng cho từng em.

## Decisions

| Câu hỏi | Quyết định | Lý do |
|---|---|---|
| Ai tạo grant? | Server, ngay sau mỗi push có buổi học đã xong. **Từ 2026-11-13:** cũng chạy ngay khi anh/chị tạo hoặc sửa phần thưởng trên web (lỗi chỉ ghi log, câu trả lời HTTP không đổi). Xoá thì không chạy | Server có toàn bộ lịch sử, kể cả sau khi cài lại app. Chỉ 1 nơi ghi nên unique index chặn được trùng. Kiểm tra lúc tạo/sửa: chuỗi đã đủ thì có grant ngay, tablet thấy sau lần pull tiếp theo (khoảng 15 s). |
| "Chuỗi mới" là gì? | ~~Chuỗi có ngày đầu ≥ ngày tạo phần thưởng (giờ VN)~~ **Đổi ngày 2026-11-13:** chuỗi mới nhất, tính cả các ngày trước khi tạo phần thưởng, nhưng phải có ít nhất 1 ngày học ≥ ngày tạo (giờ VN). `earned_on` = ngày muộn hơn giữa `days[streak_days - 1]` và ngày học đầu tiên ≥ ngày tạo | ~~Bạn chọn "chỉ chuỗi mới". Chuỗi bắt đầu đúng ngày tạo vẫn được tính.~~ Bạn đổi luật: với luật cũ, chuỗi 11-11, 11-12, 11-13 và phần thưởng 3 ngày tạo ngày 11-12 → không có grant. Chuỗi kết thúc trước ngày tạo thì vẫn không được tính. |
| Chuỗi nào được xét? | Chỉ **chuỗi mới nhất** của em. **Từ 2026-11-13:** chuỗi đó phải **còn sống hôm nay** (giờ VN, cùng luật T7/CN như `currentStreak`, hàm `runIsAlive()`). Chuỗi đã đứt thì không bao giờ có grant (push, tạo, sửa) | Sửa mốc nhỏ lại không được tạo grant cho các chuỗi cũ. Buổi học cần AI (cần mạng), nên push đến ngay sau đó. Từ khi tạo/sửa trên web cũng kiểm tra, chuỗi mới nhất có thể đã đứt, nên cần thêm điều kiện "còn sống". |
| 1 lần mỗi chuỗi | Unique index `(reward_id, run_start)` | Push chạy lại hoặc 2 push cùng lúc vẫn chỉ ra 1 grant. |
| Sửa sau khi nhận | Grant lưu bản chụp `emoji, title, streakDays` | Bạn chọn giữ nguyên. Lịch sử luôn đúng với cái em thật sự nhận. |
| Xoá phần thưởng | `archived_at` (xoá mềm) | Grant cũ vẫn dùng được. |
| Dùng phần thưởng | Decision `reward.use` qua `POST /api/device/decisions`, **cần mạng** | Giống các decision khác: first wins, retry an toàn, Telegram gửi ngay. Tablet đã cần mạng để chấm bài. |
| Tablet lưu gì? | Bảng Room `reward_grants`, **không có sync trigger** | Server là nguồn đúng. Dữ liệu đến từ pull và bootstrap. Server không đọc bảng này. |
| Tablet có biết định nghĩa phần thưởng? | Không | Bạn chọn "bất ngờ". |
| Web CRUD có qua decision không? | Không. Dùng route web thường, với id do browser tạo | Tablet không cần định nghĩa phần thưởng, nên không cần `change_feed`. Tạo lại với cùng id thì an toàn. |
| `seenByKid` | Chỉ trên tablet | Chỉ dùng để biết lúc nào hiện popup. |
| Làm ở đâu? | Git worktree `../homework-buddy-rewards`, branch `feat/rewards` | Session kia đang sửa cùng working tree. |

## Files

| Path | Thay đổi |
|---|---|
| `server/src/worker/db/schema.ts` | Thêm bảng `rewards`, `rewardGrants` |
| `server/drizzle/0001_rewards.sql` + `meta/` | Tạo bằng `npm run db:generate -- --name rewards` |
| `server/src/worker/stats/streak.ts` | Thêm `streakRuns()` |
| `server/src/worker/rewards/grants.ts` (mới) | `grantRewards()` |
| `server/src/worker/rewards/routes.ts` (mới) | Web: GET lịch sử, POST, PATCH, DELETE |
| `server/src/worker/decisions.ts` | Thêm `reward.use`. Export `writeFeed`, `publishHead` |
| `server/src/worker/sync/push.ts`, `sync/routes.ts` | Trả về các em có buổi xong. Gọi `grantRewards` sau commit |
| `server/src/worker/sync/bootstrap.ts` | Thêm `grants` |
| `server/src/worker/notify/telegram.ts`, `texts.ts` | Thêm kind `REWARD_USED` và text |
| `server/src/shared/api.ts` | Thêm `reward.use`, `REWARD_EARNED`, `REWARD_USED`, `BootstrapAnswer.grants` |
| `server/src/shared/web-api.ts` | Thêm các shape của phần thưởng |
| `server/src/worker/index.ts` | `app.route("/api/web", rewardWebRoutes)` |
| `server/CONTRACT.md` | Thêm §15 Rewards. Thêm vài dòng ở §6, §7, §9, §10 |
| `server/src/web/api.ts`, `pages/KidPage.tsx`, `pages/KidRewards.tsx` (mới), `mock/*`, `styles.css` | Tab "Phần thưởng" |
| `app/.../core/data/entities/RewardGrantEntity.kt`, `dao/RewardGrantDao.kt` (mới) | Bảng Room |
| `app/.../core/data/AppDatabase.kt`, `Migrations.kt`, `app/schemas/.../5.json` | Version 5, `MIGRATION_4_5` |
| `app/.../core/sync/SyncDtos.kt`, `RoomSyncStore.kt` | Change, Decision và bootstrap mới |
| `app/.../feature/reward/*` (mới) | Contract, repository, ViewModel, màn hình |
| `app/.../feature/profile/KidMenuScreen.kt`, `navigation/AppNavigation.kt`, `MainActivity.kt`, `AppContainer.kt` | Nút, popup, route |
| Tests | Xem mục Tests |

## Steps

### 0. Worktree và phối hợp

```bash
git worktree add ../homework-buddy-rewards -b feat/rewards
cp local.properties ../homework-buddy-rewards/          # không có trong git
cd ../homework-buddy-rewards/server && npm ci           # server/.dev.vars: nhờ bạn copy nếu hook chặn
```

- Session kia đang sửa `index.ts`, `sync/routes.ts`, `sync/pull.ts` và `CONTRACT.md` §2 §8. Commit dự kiến sau 15–20 phút.
- Mình làm các phần không trùng trước: schema, rewards module, web UI, Android data/feature.
- Rebase lên main sau khi họ commit, rồi mới sửa `index.ts`, `sync/routes.ts`, `CONTRACT.md`.
- Không dùng `emulator-5554` và DB `hb-pg-dev` khi họ đang test. Hỏi họ trước khi chạy migration trên DB local.

### 1. Server: schema + migration

`server/src/worker/db/schema.ts`:

```ts
/** A reward the parent made on the web for one child. Never deleted: archived_at hides it. */
export const rewards = pgTable("rewards", {
  id: uuid("id").primaryKey(),                       // made by the browser, so a retry is safe
  profileId: text("profile_id").notNull().references(() => profiles.id, { onDelete: "cascade" }),
  emoji: text("emoji").notNull(),
  title: text("title").notNull(),
  streakDays: integer("streak_days").notNull(),
  createdAt: ts("created_at").notNull(),
  updatedAt: ts("updated_at").notNull(),
  archivedAt: ts("archived_at"),
}, (t) => [index("rewards_profile_idx").on(t.profileId)]);

/** One earned reward. Server-only; the tablet gets a copy through change_feed and bootstrap. */
export const rewardGrants = pgTable("reward_grants", {
  id: uuid("id").primaryKey().defaultRandom(),
  rewardId: uuid("reward_id").notNull().references(() => rewards.id, { onDelete: "cascade" }),
  profileId: text("profile_id").notNull().references(() => profiles.id, { onDelete: "cascade" }),
  runStart: date("run_start", { mode: "string" }).notNull(),  // first done day of the streak run (VN)
  earnedOn: date("earned_on", { mode: "string" }).notNull(),  // the day the run reached streakDays
  emoji: text("emoji").notNull(),                             // copy at earn time
  title: text("title").notNull(),
  streakDays: integer("streak_days").notNull(),
  earnedAt: ts("earned_at").notNull(),
  usedAt: ts("used_at"),
  usedBy: text("used_by"),                                    // device id
  decisionId: uuid("decision_id"),
}, (t) => [
  uniqueIndex("reward_grants_run_idx").on(t.rewardId, t.runStart),
  index("reward_grants_profile_idx").on(t.profileId, t.earnedAt),
]);
```

- Chạy `npm run db:generate -- --name rewards` để tạo `drizzle/0001_rewards.sql`.
- Thêm 2 bảng vào danh sách `TRUNCATE` trong `server/test/sync/support.ts:26-29`.

### 2. Server: chuỗi streak

`server/src/worker/stats/streak.ts`:

```ts
/** One streak run: done days with no missed Monday–Friday between them. days[0] = start. */
export interface StreakRun { start: string; days: string[] }

/** All runs, oldest first. Same rules as currentStreak (Saturday/Sunday not done = skipped). */
export function streakRuns(doneDays: ReadonlySet<string>): StreakRun[]
```

- Dùng lại `epochDay()` và `isWeekend()` trong cùng file.
- Thêm `streakRuns` vào `server/test/sync/fakes/streak.ts` (re-export bản thật), vì `web.test` và `decisions.test` mock module này.

### 3. Server: tạo grant

`server/src/worker/rewards/grants.ts`:

```ts
/** Makes the new grants of these kids. Safe to run many times (unique reward_id + run_start). */
export async function grantRewards(deps: Deps, profileIds: readonly string[]): Promise<void>
```

Với mỗi em:
1. Đọc `rewards` của em với `archived_at IS NULL`. Nếu không có → dừng (không query thêm).
2. `last = streakRuns(doneDaysByProfile(db, id).get(id)).at(-1)`. Dùng `doneDaysByProfile` có sẵn ở `stats/queries.ts:131`.
   - **Thêm ngày 2026-11-13:** nếu `!runIsAlive(last, vnDay(now))` → bỏ qua em này (chuỗi đã đứt).
3. Chọn reward `r` có ~~`last.start >= vnDay(r.createdAt)`~~ và `last.days.length >= r.streakDays`.
   - **Đổi ngày 2026-11-13:** thay `last.start >= vnDay(r.createdAt)` bằng "`last.days` có ít nhất 1 ngày `>= vnDay(r.createdAt)`" (`earnedDay()` trong `grants.ts`).
4. Mở 1 transaction:
   - `INSERT … ON CONFLICT (reward_id, run_start) DO NOTHING RETURNING *`, với ~~`earnedOn = last.days[r.streakDays - 1]`~~ `earnedOn` = ngày muộn hơn giữa `last.days[r.streakDays - 1]` và ngày đầu tiên `>= vnDay(r.createdAt)` (đổi ngày 2026-11-13).
   - Mỗi dòng mới → `writeFeed(tx, { decisionId: crypto.randomUUID(), targetId: grant.id, source: "server", change: REWARD_EARNED })`.
5. Sau commit, gọi `publishHead(env, maxSeq)`.

- Why `writeFeed`: nó có sẵn advisory lock, nên `seq` luôn commit theo đúng thứ tự (`decisions.ts:494`).

### 4. Server: push gọi grant

- `server/src/worker/sync/push.ts`: thêm vào `PushResult` trường `sessionProfiles: string[]`. Đó là các profile có dòng `check_sessions` / `review_sessions` hợp lệ với `completedAt` khác null.
- `server/src/worker/sync/routes.ts` (sau `sendNotifications`):

```ts
try {
  await grantRewards(depsOf(c), result.sessionProfiles);
} catch (err) {
  console.error("reward_grant_failed", errorName(err)); // the push is saved; the next finished session tries again
}
```

### 5. Server: decision `reward.use`

`server/src/shared/api.ts`:

```ts
// Decision
z.object({ kind: z.literal("reward.use"), decisionId: DecisionId, grantId: z.uuid() }),
// Change
z.object({ kind: z.literal("REWARD_EARNED"), grantId: z.string(), profileId: z.string(), emoji: z.string(),
  title: z.string(), streakDays: z.number().int(), earnedOn: z.number().int() /* epoch day */, earnedAt: z.number().int() }),
z.object({ kind: z.literal("REWARD_USED"), grantId: z.string(), usedAt: z.number().int() }),
// BootstrapAnswer
grants: z.array(RewardGrantDto), // REWARD_EARNED fields + usedAt: number | null
```

`server/src/worker/decisions.ts`:

```ts
async function useReward(deps: Deps, d: RewardUseDecision, source: string): Promise<DecisionResult> {
  const now = deps.now();
  const entry = await deps.db.transaction(async (tx) => {
    const [row] = await tx.update(rewardGrants)
      .set({ usedAt: now, usedBy: source, decisionId: d.decisionId })
      .where(and(eq(rewardGrants.id, d.grantId), isNull(rewardGrants.usedAt)))
      .returning({ id: rewardGrants.id });
    if (!row) return null;
    const change: Change = { kind: "REWARD_USED", grantId: d.grantId, usedAt: now.getTime() };
    return writeFeed(tx, { decisionId: d.decisionId, targetId: d.grantId, source, change, now });
  });
  if (!entry) return lost(deps.db, await grantDecision(deps.db, d.grantId), d.decisionId);
  await publishHead(deps.env, entry.seq);
  await notifyRewardUsed(deps, d.grantId); // queueNotification; errors are logged only
  return applied(entry);
}
```

- Dùng lại `lost()`: retry với cùng decisionId → `applied`. decisionId khác → `already_decided` + winner. Grant không có → `not_found`.
- Web không có route nào tạo `reward.use`.

### 6. Server: Telegram

- `telegram.ts`: `NotificationKind` thêm `"REWARD_USED"`, `targetId = grantId`. Unique index đảm bảo mỗi grant chỉ có 1 tin.
- `messageFor` → `rewardText(db, grantId)`, link `${origin}/kids/${profileId}?tab=rewards`.
- `texts.ts`:

```ts
/** Text when a child uses a reward. The title is the parent's text, cut to stay short. */
export function rewardUsedMessage(nickname: string, emoji: string, title: string): string {
  return `🎁 Bé ${shortName(nickname)} vừa dùng phần thưởng: ${emoji} ${title.trim().slice(0, MAX_TITLE_LENGTH)}`;
}
```

### 7. Server: web API

`server/src/shared/web-api.ts`:

```ts
export const RewardDto = z.object({ id: z.uuid(), profileId: z.string(), emoji: z.string(), title: z.string(),
  streakDays: z.number().int(), createdAt: Iso, updatedAt: Iso });
export const RewardGrantRow = z.object({ id: z.uuid(), rewardId: z.uuid(), emoji: z.string(), title: z.string(),
  streakDays: z.number().int(), runStart: Day, earnedOn: Day, earnedAt: Iso, usedAt: Iso.nullable() });
/** GET /api/web/kids/:profileId/rewards — active rewards + every grant, newest first */
export const KidRewards = z.object({ rewards: z.array(RewardDto), grants: z.array(RewardGrantRow) });
/** POST /api/web/rewards → 200 RewardDto. The same id again → the saved row. */
export const WebRewardCreate = z.object({ id: z.uuid(), profileId: z.string(),
  emoji: z.string().min(1).max(16), title: z.string().min(1).max(60), streakDays: z.number().int().min(1).max(100) });
/** PATCH /api/web/rewards/:id → 200 RewardDto */
export const WebRewardUpdate = WebRewardCreate.pick({ emoji: true, title: true, streakDays: true });
// DELETE /api/web/rewards/:id → 204 (sets archived_at; grants stay)
```

`server/src/worker/rewards/routes.ts`:
- Dùng `bodyOf` / `fail` giống `web/routes.ts`.
- Server trim emoji và title. Còn rỗng → `400 INVALID_BODY`.
- Profile không có → `404`. Reward không có hoặc đã archive → `404` (cho PATCH).
- Mount trong `index.ts`. Middleware session và CSRF của `/api/web/*` đã áp dụng sẵn.

### 8. Web UI

- `KidPage.tsx:20`: thêm tab `{ key: "rewards", label: "Phần thưởng" }` → `<KidRewards profileId />`.
- `pages/KidRewards.tsx` (mới), có 2 `Section`:
  - **Phần thưởng**: mỗi dòng `🍦 Ăn kem · chuỗi 3 ngày` với nút [Sửa] [Xoá].
    - Form thêm/sửa gồm: emoji (ô nhập + chọn nhanh 🎁 🍦 🍕 🧸 🎮 📺 📚 ⚽), tên, số ngày.
    - Xoá → `ConfirmDialog` tone `danger`: "Xoá phần thưởng này?" / "Phần thưởng em đã nhận mà chưa dùng vẫn giữ nguyên."
  - **Lịch sử**: mỗi dòng có emoji, tên, `Chip` "Chưa dùng" (accent) hoặc "Đã dùng" (neutral), "Nhận dd/mm · chuỗi N ngày", "Dùng dd/mm HH:mm".
- `api.ts`: thêm `kidRewards`, `createReward`, `updateReward` (`writeChecked`) và `deleteReward` (`writeNoContent`).
- Giữ cùng 1 id khi tạo lại sau lỗi mạng: lưu bằng `useRef(crypto.randomUUID())`.
- `mock/fixtures.ts` + `mockApi.ts`: thêm `rewards` và `grants` cho p1/p2, cùng các handler mới.

### 9. Android: dữ liệu

`core/data/entities/RewardGrantEntity.kt`:

```kotlin
/** A reward the child earned. Written only from server changes (pull, decision answer, bootstrap). Not synced. */
@Entity(
    tableName = "reward_grants",
    foreignKeys = [ForeignKey(ProfileEntity::class, ["id"], ["profileId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("profileId")],
)
data class RewardGrantEntity(
    @PrimaryKey val id: String,
    val profileId: String,
    val emoji: String,
    val title: String,
    val streakDays: Int,
    val earnedOn: LocalDate,
    val earnedAt: Instant,
    val usedAt: Instant?,
    val seenByKid: Boolean,
)
```

`core/data/dao/RewardGrantDao.kt`:

```kotlin
@Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertIfNew(grant: RewardGrantEntity): Long
@Query("UPDATE reward_grants SET usedAt = :usedAt WHERE id = :id AND usedAt IS NULL")
suspend fun markUsed(id: String, usedAt: Instant): Int
@Query("SELECT * FROM reward_grants WHERE profileId = :profileId ORDER BY earnedAt DESC, id")
suspend fun forProfile(profileId: String): List<RewardGrantEntity>
@Query("UPDATE reward_grants SET seenByKid = 1 WHERE profileId = :profileId AND seenByKid = 0")
suspend fun markSeen(profileId: String): Int
```

- `AppDatabase.kt`: `version = 5`, thêm entity và `abstract fun rewardGrantDao()`.
- `Migrations.kt`:

```kotlin
/** Adds the empty table reward_grants (rewards). No sync triggers: the server owns this data. */
val MIGRATION_4_5 = object : Migration(4, 5) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL("CREATE TABLE IF NOT EXISTS `reward_grants` (…)") // copy exactly from 5.json
        connection.createIndexes("reward_grants", "profileId")
    }
}
internal val ALL_MIGRATIONS = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
```

- Không thêm bảng này vào `SYNC_TABLES`.
- Build 1 lần để Room tạo `5.json`, rồi copy SQL từ file đó.

### 10. Android: sync

`core/sync/SyncDtos.kt`:

```kotlin
@Serializable @SerialName("REWARD_EARNED")
data class RewardEarned(val grantId: String, val profileId: String, val emoji: String, val title: String,
    val streakDays: Int, val earnedOn: Long, val earnedAt: Long) : Change
@Serializable @SerialName("REWARD_USED")
data class RewardUsed(val grantId: String, val usedAt: Long) : Change
@Serializable @SerialName("reward.use")
data class RewardUse(override val decisionId: String, val grantId: String) : Decision
// BootstrapAnswer: val grants: List<RewardGrantDto> = emptyList()   (old server = no field)
```

`core/sync/RoomSyncStore.kt` (`applyOne`, `kindOf`, `restore`):

```kotlin
is Change.RewardEarned -> db.rewardGrantDao().insertIfNew(change.toEntity(seenByKid = false))
is Change.RewardUsed -> db.rewardGrantDao().markUsed(change.grantId, Instant.ofEpochMilli(change.usedAt))
```

- `restore()`: thêm grants của các profile đã biết, với `seenByKid = true`. Why: sau khi cài lại app, không hiện popup cho phần thưởng cũ.
- Thêm nhánh mới vào các `when` của fake: `ParentSyncFakes.kt` (`FakeDecisionSender`, `FakeChangeSink`).

### 11. Android: feature/reward

`feature/reward/RewardContract.kt`:

```kotlin
data class RewardGrant(val id: String, val emoji: String, val title: String, val streakDays: Int,
    val earnedOn: LocalDate, val usedAt: Instant?)
/** For KidMenu: the button shows [unused]; it is hidden when [total] = 0. [newOnes] → the popup. */
data class RewardMenuInfo(val unused: Int, val total: Int, val newOnes: List<RewardGrant>)
interface RewardRepository {
    suspend fun grants(profileId: String): List<RewardGrant>
    suspend fun menuInfo(profileId: String): RewardMenuInfo
    suspend fun markSeen(profileId: String)
}
data class RewardsUiState(val loading: Boolean = true, val unused: List<RewardGrant> = emptyList(),
    val used: List<RewardGrant> = emptyList(), val confirm: RewardGrant? = null,
    val busy: Boolean = false, val message: String? = null)
```

- `RoomRewardRepository(db)` implement interface trên.
- `RewardsViewModel(profileId, repo, decisions: DecisionSender, changes: ChangeSink)`:
  - `onUse(grant)` → `confirm = grant`. `onCancel()` → `confirm = null`.
  - `onConfirm()`: gửi `RewardUse`. Giữ cùng decisionId cho grant đó cho đến khi có answer (giống `ParentViewModel.send`, L419). Một `Mutex` chặn double tap.
  - Answer `Ok` → `changes.apply(answer.change)` → reload → "Em đã dùng 🍦 Ăn kem!"
  - `ALREADY_DECIDED` → apply winner (`SyncApi.winnerOf`) → reload → "Phần thưởng này đã được dùng rồi."
  - `NOT_FOUND` → "Không tìm thấy phần thưởng này."
  - Network / busy → "Chưa gửi được, kiểm tra mạng rồi thử lại." Giữ decisionId để retry.
  - Rejected khác → "Có lỗi, em thử lại nhé."
- `RewardsScreen.kt`:
  - Card lớn cho phần thưởng chưa dùng: emoji, tên, "Nhận ngày dd/mm · chuỗi N ngày", nút [Dùng].
  - Phía dưới: danh sách "Đã dùng" màu nhạt.
  - Confirm dialog:

```kotlin
AlertDialog(
    onDismissRequest = onCancel,
    title = { Text("Dùng phần thưởng này?") },
    text = { Text("${g.emoji} ${g.title}\nDùng rồi thì phần thưởng sẽ hết nhé.") },
    confirmButton = { TextButton(onClick = onConfirm, enabled = !busy) { Text("Dùng") } },
    dismissButton = { TextButton(onClick = onCancel) { Text("Để sau") } },
)
```

### 12. Android: KidMenu + navigation

- `KidMenuScreen(...)` thêm `rewards: RewardMenuInfo?`, `onRewards`, `onNewRewardsSeen`.
  - Nút "🎁 Phần thưởng (n)" nằm trong `OwlPanel`, dưới streak. Chỉ hiện khi `total > 0`.
  - Popup khi `newOnes` không rỗng:
    - Tiêu đề "🎉 Em nhận được phần thưởng!" + danh sách `🍦 Ăn kem (chuỗi 3 ngày)`.
    - Nút [Xem phần thưởng] [Đóng]. Cả hai đều gọi `onNewRewardsSeen` (`markSeen`).
- `AppNavigation.kt`:
  - Thêm NavKey `@Serializable data class Rewards(val profileId: String)`.
  - Thêm lambda `loadRewards`, load bằng `loadAndReloadOnChanges` (giống streak, L243). Popup sẽ hiện khi pull mang grant tới.
- `MainActivity.kt`: thêm `RewardsRoute`, với `viewModel(key = "rewards-$profileId")`.
- `AppContainer.kt`: thêm `rewardRepository` và `rewardsViewModel(profileId)`, dùng `decisions = syncApi`, `changes = pullApplier`.

### 13. CONTRACT.md

- §15 Rewards: luật grant (chuỗi mới nhất, ~~`start >= ngày tạo`~~ có ít nhất 1 ngày `>= ngày tạo` (đổi ngày 2026-11-13), unique), bản chụp, archive, `reward.use`, Telegram, bootstrap, không có trigger trên tablet. Từ 2026-11-13: kiểm tra grant ngay khi tạo/sửa trên web.
- §6: sau commit, push gọi `grantRewards(sessionProfiles)`.
- §7: thêm dòng `reward.use` vào bảng.
- §9: thêm `grants`.
- §10: thêm text `REWARD_USED`.

## Tests

Server (`npm run verify`):
- `test/sync/streak-runs.test.ts`:
  - Chuỗi bị cắt khi thiếu một ngày T2–T6.
  - Chuỗi không bị cắt qua T7/CN.
  - Với mọi case trong `streak-cases.json` có `expected > 0`: chuỗi cuối dài đúng `expected`.
- `test/rewards/grants.test.ts` (PGlite, push thật):
  - Chuỗi mới 3 ngày → 1 grant + 1 `REWARD_EARNED` (source "server").
  - Push lại, hoặc ngày thứ 4 → vẫn 1 grant.
  - Đứt rồi có chuỗi mới 3 ngày → grant thứ 2.
  - ~~Chuỗi bắt đầu trước ngày tạo → không có grant. Chuỗi sau → có grant.~~ Đổi ngày 2026-11-13:
    - Chuỗi bắt đầu trước ngày tạo, có 1 ngày ≥ ngày tạo → có grant, `earnedOn` đúng. Chuỗi sau → grant thứ 2.
    - Chuỗi kết thúc trước ngày tạo → không có grant.
    - Chuỗi đủ dài nhưng chưa có ngày ≥ ngày tạo → không có grant, cho đến khi em học tiếp.
    - Ngày tạo nằm giữa chuỗi; `streakDays` lớn hơn chuỗi → không có grant.
    - Chuỗi đã đứt (push trễ của buổi cũ, hoặc sửa mốc nhỏ lại sau khi đứt) → không có grant.
    - Chuỗi còn sống qua T7/CN trống → vẫn được tính. Thiếu T2 → đứt.
  - Archive → không có grant mới. Grant cũ vẫn còn.
  - 2 reward (3 và 5 ngày) → `earnedOn` đúng, bản chụp đúng.
  - Sửa mốc nhỏ lại → chỉ chuỗi hiện tại được grant.
  - T6, T2, T3 → chuỗi 3 ngày.
  - 2 push cùng lúc → 1 grant.
  - Push không có buổi xong → không query `rewards`.
  - `grantRewards` lỗi → push vẫn 200 và được ack.
- `test/sync/decisions.test.ts`:
  - `reward.use` → `used_at` được ghi, có `REWARD_USED`.
  - Cùng decisionId → cùng answer.
  - decisionId khác → 409 + winner.
  - Grant không có → 404.
  - Notification `REWARD_USED` chỉ 1 lần.
- `test/sync/pull.test.ts`: `REWARD_EARNED` đến tablet. `REWARD_USED` của chính device bị bỏ qua.
- `test/rewards/web.test.ts`:
  - POST: cùng id gọi 2 lần → 1 dòng.
  - 400 khi: title chỉ có dấu cách, `streakDays` 0 hoặc 101, emoji quá dài.
  - Profile không có → 404.
  - PATCH, DELETE (archive).
  - GET trả reward đang dùng + mọi grant, mới nhất trước.
  - Từ 2026-11-13: POST và PATCH tạo grant ngay (grant + `REWARD_EARNED` + KV head). Grant lỗi → vẫn 200. DELETE không tạo grant.
- `test/core/bootstrap.test.ts`: có `grants`.
- `test/core/telegram.test.ts`: `rewardUsedMessage` + link.
- `test/web/rewards.test.tsx`:
  - Hiện danh sách và lịch sử.
  - Tạo: POST có `X-HB` + id dạng UUID.
  - Báo lỗi khi nhập sai.
  - Xoá: có confirm.
- `test/web/mock.test.tsx`: GET mới khớp schema (test có sẵn tự kiểm tra).

Android:
- `RewardsViewModelTest` (JVM):
  - Chia đúng chưa dùng / đã dùng.
  - Ok → change được apply, grant chuyển sang "đã dùng".
  - Network → message, retry dùng cùng decisionId.
  - `ALREADY_DECIDED` → apply winner + message.
  - `NOT_FOUND` → message.
  - Double tap → chỉ 1 lần gửi.
- `SyncDtosTest` / `SyncApiTest`:
  - JSON của `reward.use`.
  - Decode `REWARD_EARNED` / `REWARD_USED`.
  - Bootstrap không có `grants` vẫn decode được.
- androidTest `RoomSyncStoreTest`:
  - Insert grant. Grant trùng thì bị bỏ qua.
  - `RewardUsed` ghi `usedAt`.
  - `restore` ghi `seenByKid = true`.
  - Grant của profile không có → skipped.
- androidTest `MigrationTest`: `migrate4To5` tạo bảng. Dữ liệu cũ còn. Không có trigger mới, `nextSeq` không đổi.
- androidTest `SyncTriggersTest`: ghi `reward_grants` không tạo dòng outbox nào.
- androidTest `RoomRewardRepositoryTest`: `menuInfo` (unused, total, newOnes) và `markSeen`.

## Verification

1. `cd server && npm run verify`
2. `./gradlew assembleDebug testDebugUnitTest lintDebug spotlessCheck`
3. Sau khi session kia trả emulator: `./gradlew connectedDebugAndroidTest`, rồi `./gradlew installDebug` lại.
4. Thử end-to-end trên máy local (hỏi session kia trước khi đụng DB):
   - `DATABASE_URL=<local hb-pg-dev> npm run db:migrate`, mock Claude `:8788`, `npm run dev`, cài app với `-PserverUrl=http://10.0.2.2:8787`.
   - Web: tạo phần thưởng 1 ngày cho 1 em. Thử 3 ngày bằng cách thêm buổi đã xong cho 2 ngày trước vào DB dev.
   - Tablet: làm xong 1 buổi → popup → "Xem phần thưởng" → Dùng → confirm → chuyển sang "Đã dùng".
   - Web: lịch sử hiện "Đã dùng". Có 1 dòng `notifications` kind `REWARD_USED`.
   - Tắt mạng → Dùng → "Chưa gửi được…". Bật lại → Dùng được.
5. Thứ tự lên production:
   - Migrate Neon (`dev` rồi `main`).
   - Cài app mới lên tablet.
   - `npm run deploy`.
   - Sau đó mới tạo phần thưởng đầu tiên.
6. Merge: rebase `feat/rewards` lên main, báo session kia, rồi fast-forward main. Chỉ commit khi bạn đồng ý.

## Risks

- **App cũ + server mới:** app cũ không decode được Change kind lạ, nên pull lỗi và tablet ngừng sync. Vì vậy phải cài app mới trước khi tạo phần thưởng đầu tiên (Verification bước 5).
- **Cài lại app:** streak trên tablet tính từ dữ liệu local (có thể về 0). Phần thưởng thì theo streak trên server. Em có thể thấy "streak 1" nhưng vẫn nhận phần thưởng 3 ngày.
- **`grantRewards` lỗi:** grant sẽ được tạo ở buổi học xong tiếp theo, có thể trễ 1 ngày. Log có `reward_grant_failed`.
- **Không có PIN cho từng em:** một em có thể mở hồ sơ của em kia và dùng phần thưởng. Việc này ngoài scope.
- **Dùng cần mạng:** offline thì em không dùng được.
- **Conflict với session kia:** họ đang sửa `index.ts`, `sync/routes.ts`, `CONTRACT.md`. Mình làm trong worktree và rebase sau commit của họ.
