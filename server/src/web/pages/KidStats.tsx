// The "Thống kê" tab of one child (GET /api/web/kids/:id/stats?weeks=8).
// One chart or figure per question:
// - Streak and app reliability → stat tiles.
// - Correct rate by subject and week → small multiples of line charts.
// - Weak question types, weak lessons → meter lists (wrong rate per row).
// - Top 5 wrong → a plain list.
// - Study minutes per day → columns.

import { api } from "../api";
import type { Stats } from "../../shared/web-api";
import { DailyBars, MeterList, StatTile, TableView, WeeklyRateCharts, dayTitle, fillDays } from "../charts";
import { addDays, formatPercent, formatWhen, subjectLabel, typeTitle, vnToday } from "../format";
import { useLoad } from "../hooks";
import { Empty, LoadView, Section } from "../ui";

const WEEKS = 8;

export function KidStats({ profileId }: { profileId: string }) {
  const [state, reload] = useLoad(() => api.stats(profileId, WEEKS), [profileId]);
  return (
    <LoadView state={state} onRetry={reload}>
      {(stats) => <StatsBody stats={stats} />}
    </LoadView>
  );
}

function StatsBody({ stats }: { stats: Stats }) {
  const { reliability } = stats;
  const today = vnToday();
  const days = fillDays(stats.studyMinutesDaily, addDays(today, -(WEEKS * 7 - 1)), today, (day) => ({ day, minutes: 0 }));
  const last7 = days.slice(-7).reduce((sum, day) => sum + day.minutes, 0);
  const studyDays = days.filter((day) => day.minutes > 0);
  const average = studyDays.length > 0 ? Math.round(studyDays.reduce((s, d) => s + d.minutes, 0) / studyDays.length) : 0;

  const weakTypes = [...stats.weakTypes].filter((row) => row.total > 0).sort(byWrongRate);
  const weakLessons = [...stats.weakLessons].filter((row) => row.total > 0).sort(byWrongRate);

  return (
    <>
      <div className="tile-row">
        <StatTile
          label="Chuỗi ngày học"
          value={stats.streakDays > 0 ? `🔥 ${stats.streakDays} ngày` : "0 ngày"}
          note="Thứ Bảy, Chủ nhật nghỉ không bị mất chuỗi."
        />
        <StatTile label="Học 7 ngày qua" value={`${last7} phút`} note={`Trung bình ${average} phút mỗi ngày có học`} />
      </div>

      <Section title="Tỉ lệ làm đúng mỗi tuần">
        <p className="section-note">
          Đúng = đúng ngay, đúng sau gợi ý, hoặc anh/chị chấm đúng. Mỗi môn một biểu đồ, {WEEKS} tuần gần nhất.
        </p>
        {stats.weekly.length === 0 ? <Empty>Chưa có câu nào trong {WEEKS} tuần qua.</Empty> : <WeeklyRateCharts rows={stats.weekly} />}
      </Section>

      <Section title="Số phút học mỗi ngày">
        <p className="section-note">Tính từ lúc bắt đầu tới lúc xong một buổi, mỗi buổi tối đa 60 phút.</p>
        {studyDays.length === 0 ? (
          <Empty>Chưa có buổi học nào xong trong {WEEKS} tuần qua.</Empty>
        ) : (
          <figure className="chart-card">
            <DailyBars
              data={days}
              valueOf={(day) => day.minutes}
              axisFormat={(value) => String(value)}
              tooltipValue={(day) => `${day.minutes} phút`}
            />
            <TableView caption="Số phút học mỗi ngày">
              <thead>
                <tr>
                  <th scope="col">Ngày</th>
                  <th scope="col">Phút</th>
                </tr>
              </thead>
              <tbody>
                {[...studyDays].reverse().map((day) => (
                  <tr key={day.day}>
                    <td>{dayTitle(day.day)}</td>
                    <td className="num">{day.minutes}</td>
                  </tr>
                ))}
              </tbody>
            </TableView>
          </figure>
        )}
      </Section>

      <Section title="Dạng bài hay sai">
        <p className="section-note">Bài kiểm tra: số câu sai trên số câu của từng dạng.</p>
        {weakTypes.length === 0 ? (
          <Empty>Chưa có dữ liệu.</Empty>
        ) : (
          <MeterList
            label="Tỉ lệ sai theo dạng bài"
            rows={weakTypes.map((row) => ({
              key: row.type,
              name: typeTitle(row.type),
              ratio: row.wrong / row.total,
              figure: `${row.wrong}/${row.total} sai (${formatPercent(row.wrong / row.total)})`,
            }))}
          />
        )}
      </Section>

      <Section title="Bài học hay sai">
        <p className="section-note">Ôn bài: số lần sai trên số lần trả lời của từng bài học.</p>
        {weakLessons.length === 0 ? (
          <Empty>Chưa có dữ liệu.</Empty>
        ) : (
          <MeterList
            label="Tỉ lệ sai theo bài học"
            rows={weakLessons.map((row) => ({
              key: row.lessonId,
              name: row.title.trim() === "" ? "(chưa có tên bài)" : row.title,
              detail: subjectLabel(row.subject),
              ratio: row.wrong / row.total,
              figure: `${row.wrong}/${row.total} sai (${formatPercent(row.wrong / row.total)})`,
            }))}
          />
        )}
      </Section>

      <Section title="5 câu sai nhiều lần nhất">
        {stats.topWrong.length === 0 ? (
          <Empty>Không có câu nào sai.</Empty>
        ) : (
          <ol className="list top-wrong">
            {stats.topWrong.map((row, index) => (
              <li key={`${row.kind}:${index}`} className="list-row">
                <div className="row-main">
                  <div className="row-title">{row.text.trim() === "" ? "(không có chữ)" : row.text}</div>
                  <div className="row-sub">
                    {row.kind === "CHECK" ? "Kiểm tra bài" : "Ôn bài"} · sai {row.wrongAttempts} lần · lần cuối{" "}
                    {formatWhen(row.lastAt)}
                  </div>
                </div>
              </li>
            ))}
          </ol>
        )}
      </Section>

      <Section title="Độ tin cậy của app">
        <p className="section-note">Tổng số câu kiểm tra bài: {reliability.questions}.</p>
        <div className="tile-row">
          <StatTile
            label="Em phải sửa chữ app đọc"
            value={reliability.readFixedByKid}
            note={reliability.questions > 0 ? formatPercent(reliability.readFixedByKid / reliability.questions) : undefined}
          />
          <StatTile label="App không chấm được" value={reliability.cannotGrade} />
          <StatTile label="App không đọc được ảnh" value={reliability.unreadable} />
        </div>
      </Section>
    </>
  );
}

function byWrongRate(a: { wrong: number; total: number }, b: { wrong: number; total: number }): number {
  return b.wrong / b.total - a.wrong / a.total || b.wrong - a.wrong;
}
