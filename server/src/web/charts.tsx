// Charts and number figures for the stats and AI usage pages.
// Rules (dataviz skill):
// - One question per chart. A single series uses one hue (--series-1) and needs no legend box.
// - Correct rate by subject = small multiples (one small line chart per subject), so color never
//   has to carry the subject name. The title of each small chart names it.
// - Thin marks: 2px lines, dots r=4 with a 2px surface ring, bars at most 24px with 4px round tops.
// - Hairline solid grid. Text uses text colors, never the series color.
// - Every chart has a table view ("Xem bảng số liệu"), so no value is only in a tooltip.

import type { ReactNode } from "react";
import { Bar, BarChart, CartesianGrid, Line, LineChart, Tooltip, XAxis, YAxis } from "recharts";
import type { TooltipContentProps } from "recharts";
import { addDays, formatDay, formatPercent, subjectLabel, SUBJECTS } from "./format";
import type { SubjectValue } from "./format";

const AXIS_TICK = { fill: "var(--chart-muted)", fontSize: 12 };
const GRID_STROKE = "var(--chart-grid)";
const SERIES = "var(--series-1)";
const SURFACE = "var(--card)";

type ContentProps = TooltipContentProps;

/** The data row under the pointer, or null when the tooltip is hidden. */
function hoveredRow<T>(props: ContentProps): T | null {
  if (!props.active || props.payload.length === 0) return null;
  return (props.payload[0]?.payload as T | undefined) ?? null;
}

function TooltipBox({ title, value, lines }: { title: string; value: string; lines?: readonly string[] }) {
  return (
    <div className="chart-tooltip">
      <div className="chart-tooltip-value">{value}</div>
      <div className="chart-tooltip-title">{title}</div>
      {lines?.map((line) => (
        <div key={line} className="chart-tooltip-line">
          {line}
        </div>
      ))}
    </div>
  );
}

export function TableView({ caption, children }: { caption: string; children: ReactNode }) {
  return (
    <details className="table-view">
      <summary>Xem bảng số liệu</summary>
      <div className="table-scroll">
        <table>
          <caption className="sr-only">{caption}</caption>
          {children}
        </table>
      </div>
    </details>
  );
}

// ---------- Stat tiles and meters ----------

export function StatTile({ label, value, note }: { label: string; value: ReactNode; note?: ReactNode }) {
  return (
    <div className="stat-tile">
      <div className="stat-label">{label}</div>
      <div className="stat-value">{value}</div>
      {note && <div className="stat-note">{note}</div>}
    </div>
  );
}

/**
 * One ratio against a limit. The fill turns to warning at 80% and critical at 100%,
 * always with a text label, never color alone.
 */
export function Meter({ label, value, max, valueText }: { label: string; value: number; max: number; valueText: string }) {
  const ratio = max > 0 ? value / max : 0;
  const level = ratio >= 1 ? "critical" : ratio >= 0.8 ? "warning" : "normal";
  const width = `${Math.min(100, Math.max(0, ratio * 100))}%`;
  return (
    <div className={`meter meter-${level}`}>
      <div className="meter-head">
        <span className="meter-label">{label}</span>
        <span className="meter-value">{valueText}</span>
      </div>
      <div
        className="meter-track"
        role="meter"
        aria-label={label}
        aria-valuemin={0}
        aria-valuemax={max}
        aria-valuenow={value}
        aria-valuetext={valueText}
      >
        <div className="meter-fill" style={{ width }} />
      </div>
      {level !== "normal" && (
        <div className="meter-status">
          <span aria-hidden="true">⚠</span> {level === "critical" ? "Đã tới giới hạn" : "Gần tới giới hạn"}
        </div>
      )}
    </div>
  );
}

export interface MeterRow {
  key: string;
  name: string;
  detail?: string;
  /** 0..1 */
  ratio: number;
  figure: string;
}

/** Several ratios, one per named row (for example the wrong rate of each question type). */
export function MeterList({ rows, label }: { rows: readonly MeterRow[]; label: string }) {
  return (
    <ul className="meter-list" aria-label={label}>
      {rows.map((row) => (
        <li key={row.key} className="meter-row">
          <div className="meter-row-head">
            <span className="meter-row-name">
              {row.name}
              {row.detail && <small> · {row.detail}</small>}
            </span>
            <span className="meter-row-figure">{row.figure}</span>
          </div>
          <div className="meter-row-track" aria-hidden="true">
            <div className="meter-row-fill" style={{ width: `${Math.min(100, Math.max(0, row.ratio * 100))}%` }} />
          </div>
        </li>
      ))}
    </ul>
  );
}

// ---------- Correct rate by subject and week (small multiples) ----------

export interface WeeklyRow {
  week: string;
  subject: SubjectValue;
  firstTry: number;
  afterHelp: number;
  byParent: number;
  wrong: number;
}

interface WeekPoint {
  week: string;
  /** Percent 0..100, null when there was no question that week. */
  rate: number | null;
  correct: number;
  total: number;
  firstTry: number;
  afterHelp: number;
  byParent: number;
  wrong: number;
}

/** Correct = right first time, right after a hint, or marked right by the parent. */
function correctOf(row: { firstTry: number; afterHelp: number; byParent: number }): number {
  return row.firstTry + row.afterHelp + row.byParent;
}

/** Points per subject over the same list of weeks (a week without questions has rate null). */
export function weeklySeries(rows: readonly WeeklyRow[]): { subject: SubjectValue; points: WeekPoint[] }[] {
  const weeks = [...new Set(rows.map((row) => row.week))].sort();
  return SUBJECTS.filter((subject) => rows.some((row) => row.subject === subject)).map((subject) => ({
    subject,
    points: weeks.map((week) => {
      const row = rows.find((r) => r.subject === subject && r.week === week);
      const correct = row ? correctOf(row) : 0;
      const total = row ? correct + row.wrong : 0;
      return {
        week,
        rate: total > 0 ? Math.round((correct / total) * 100) : null,
        correct,
        total,
        firstTry: row?.firstTry ?? 0,
        afterHelp: row?.afterHelp ?? 0,
        byParent: row?.byParent ?? 0,
        wrong: row?.wrong ?? 0,
      };
    }),
  }));
}

function WeekTooltip(props: ContentProps) {
  const point = hoveredRow<WeekPoint>(props);
  if (point === null) return null;
  if (point.rate === null) return <TooltipBox title={`Tuần từ ${formatDay(point.week)}`} value="Không có câu nào" />;
  return (
    <TooltipBox
      title={`Tuần từ ${formatDay(point.week)} · ${point.correct}/${point.total} câu đúng`}
      value={`${point.rate}%`}
      lines={[
        `Đúng ngay: ${point.firstTry}`,
        `Đúng sau gợi ý: ${point.afterHelp}`,
        `Anh/chị chấm đúng: ${point.byParent}`,
        `Sai: ${point.wrong}`,
      ]}
    />
  );
}

export function WeeklyRateCharts({ rows }: { rows: readonly WeeklyRow[] }) {
  const series = weeklySeries(rows);
  return (
    <div className="small-multiples">
      {series.map(({ subject, points }) => {
        const last = [...points].reverse().find((point) => point.rate !== null);
        return (
          <figure key={subject} className="chart-card">
            <figcaption className="chart-head">
              <span className="chart-title">{subjectLabel(subject)}</span>
              {last && (
                <span className="chart-aside">
                  Tuần {formatDay(last.week)}: <strong>{last.rate}%</strong> ({last.correct}/{last.total})
                </span>
              )}
            </figcaption>
            <LineChart
              responsive
              style={{ width: "100%", height: 150 }}
              data={points}
              margin={{ top: 8, right: 12, bottom: 0, left: 0 }}
              accessibilityLayer
            >
              <CartesianGrid vertical={false} stroke={GRID_STROKE} />
              <XAxis
                dataKey="week"
                tickFormatter={(week: string) => formatDay(week)}
                tick={AXIS_TICK}
                tickLine={false}
                axisLine={{ stroke: "var(--chart-axis)" }}
                minTickGap={16}
              />
              <YAxis
                domain={[0, 100]}
                ticks={[0, 50, 100]}
                tickFormatter={(value: number) => `${value}%`}
                tick={AXIS_TICK}
                tickLine={false}
                axisLine={false}
                width={40}
              />
              <Tooltip content={WeekTooltip} cursor={{ stroke: "var(--chart-axis)", strokeWidth: 1 }} isAnimationActive={false} />
              <Line
                type="linear"
                dataKey="rate"
                stroke={SERIES}
                strokeWidth={2}
                strokeLinecap="round"
                strokeLinejoin="round"
                connectNulls={false}
                dot={{ r: 4, fill: SERIES, stroke: SURFACE, strokeWidth: 2 }}
                activeDot={{ r: 6, fill: SERIES, stroke: SURFACE, strokeWidth: 2 }}
                isAnimationActive={false}
              />
            </LineChart>
          </figure>
        );
      })}
      <TableView caption="Tỉ lệ làm đúng theo tuần và môn">
        <thead>
          <tr>
            <th scope="col">Tuần</th>
            <th scope="col">Môn</th>
            <th scope="col">Đúng ngay</th>
            <th scope="col">Sau gợi ý</th>
            <th scope="col">Anh/chị chấm đúng</th>
            <th scope="col">Sai</th>
            <th scope="col">Tỉ lệ đúng</th>
          </tr>
        </thead>
        <tbody>
          {[...rows]
            .sort((a, b) => (a.week === b.week ? SUBJECTS.indexOf(a.subject) - SUBJECTS.indexOf(b.subject) : a.week < b.week ? 1 : -1))
            .map((row) => {
              const total = correctOf(row) + row.wrong;
              return (
                <tr key={`${row.week}:${row.subject}`}>
                  <td>{formatDay(row.week)}</td>
                  <td>{subjectLabel(row.subject)}</td>
                  <td className="num">{row.firstTry}</td>
                  <td className="num">{row.afterHelp}</td>
                  <td className="num">{row.byParent}</td>
                  <td className="num">{row.wrong}</td>
                  <td className="num">{total > 0 ? formatPercent(correctOf(row) / total) : "–"}</td>
                </tr>
              );
            })}
        </tbody>
      </TableView>
    </div>
  );
}

// ---------- Daily columns (study minutes, AI cost) ----------

/** [days] values from [from] to [to] (both "YYYY-MM-DD"), with 0 for the missing days. */
export function fillDays<T extends { day: string }>(rows: readonly T[], from: string, to: string, empty: (day: string) => T): T[] {
  const byDay = new Map(rows.map((row) => [row.day, row]));
  const out: T[] = [];
  for (let day = from; day <= to; day = addDays(day, 1)) out.push(byDay.get(day) ?? empty(day));
  return out;
}

const WEEKDAYS = ["Chủ nhật", "Thứ Hai", "Thứ Ba", "Thứ Tư", "Thứ Năm", "Thứ Sáu", "Thứ Bảy"];

/** "Thứ Hai 09/11". */
export function dayTitle(day: string): string {
  const [y, m, d] = day.split("-").map(Number);
  const weekday = new Date(Date.UTC(y ?? 1970, (m ?? 1) - 1, d ?? 1)).getUTCDay();
  return `${WEEKDAYS[weekday] ?? ""} ${formatDay(day)}`;
}

export function DailyBars<T extends { day: string }>({
  data,
  valueOf,
  axisFormat,
  tooltipValue,
  tooltipLines,
  height = 180,
}: {
  data: readonly T[];
  valueOf: (row: T) => number;
  axisFormat: (value: number) => string;
  tooltipValue: (row: T) => string;
  tooltipLines?: (row: T) => string[];
  height?: number;
}) {
  const points = data.map((row) => ({ row, day: row.day, value: valueOf(row) }));
  const interval = points.length > 21 ? 6 : points.length > 10 ? 2 : 0;
  return (
    <BarChart
      responsive
      style={{ width: "100%", height }}
      data={points}
      margin={{ top: 8, right: 4, bottom: 0, left: 0 }}
      barCategoryGap={2}
      accessibilityLayer
    >
      <CartesianGrid vertical={false} stroke={GRID_STROKE} />
      <XAxis
        dataKey="day"
        tickFormatter={(day: string) => formatDay(day)}
        tick={AXIS_TICK}
        tickLine={false}
        axisLine={{ stroke: "var(--chart-axis)" }}
        interval={interval}
      />
      <YAxis
        tickFormatter={axisFormat}
        tick={AXIS_TICK}
        tickLine={false}
        axisLine={false}
        width={48}
        allowDecimals={false}
      />
      <Tooltip
        isAnimationActive={false}
        cursor={{ fill: "var(--hover-wash)" }}
        content={(props: ContentProps) => {
          const point = hoveredRow<{ row: T; day: string }>(props);
          if (point === null) return null;
          return (
            <TooltipBox title={dayTitle(point.day)} value={tooltipValue(point.row)} lines={tooltipLines?.(point.row)} />
          );
        }}
      />
      <Bar dataKey="value" fill={SERIES} radius={[4, 4, 0, 0]} maxBarSize={24} isAnimationActive={false} />
    </BarChart>
  );
}

