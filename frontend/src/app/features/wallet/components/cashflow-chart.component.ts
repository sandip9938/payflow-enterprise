import { Component, Input, computed, signal } from '@angular/core';
import { CashflowDayPoint } from '../models/wallet.models';

interface ChartPoint {
  x: number;
  y: number;
  value: number;
  label: string;
}

const VIEW_W = 640;
const VIEW_H = 220;
const PAD_X = 44;
const PAD_TOP = 18;
const PAD_BOTTOM = 34;

function buildSmoothPath(points: ChartPoint[]): string {
  if (points.length === 0) {
    return '';
  }
  if (points.length === 1) {
    return `M ${points[0].x} ${points[0].y}`;
  }
  let d = `M ${points[0].x.toFixed(1)} ${points[0].y.toFixed(1)}`;
  for (let i = 0; i < points.length - 1; i++) {
    const p0 = points[i];
    const p1 = points[i + 1];
    const midX = (p0.x + p1.x) / 2;
    d += ` C ${midX.toFixed(1)} ${p0.y.toFixed(1)}, ${midX.toFixed(1)} ${p1.y.toFixed(1)}, ${p1.x.toFixed(1)} ${p1.y.toFixed(1)}`;
  }
  return d;
}

function buildAreaPath(linePath: string, points: ChartPoint[]): string {
  if (!linePath || points.length === 0) {
    return '';
  }
  const baseY = VIEW_H - PAD_BOTTOM;
  const last = points[points.length - 1];
  const first = points[0];
  return `${linePath} L ${last.x.toFixed(1)} ${baseY} L ${first.x.toFixed(1)} ${baseY} Z`;
}

@Component({
  selector: 'pf-cashflow-chart',
  standalone: true,
  template: `
    <div class="chart-wrap">
      <div class="chart-head">
        <div>
          <span class="pill mono">7-DAY CASHFLOW</span>
          <h3>Inflow vs Outflow</h3>
        </div>
        <div class="legend mono">
          <span class="legend-item"><i class="swatch inflow"></i>Inflow: ₹{{ totalInflow().toLocaleString('en-IN', { minimumFractionDigits: 2, maximumFractionDigits: 2 }) }}</span>
          <span class="legend-item"><i class="swatch outflow"></i>Outflow: ₹{{ totalOutflow().toLocaleString('en-IN', { minimumFractionDigits: 2, maximumFractionDigits: 2 }) }}</span>
        </div>
      </div>

      <div class="svg-box">
        <svg [attr.viewBox]="'0 0 ' + viewW + ' ' + viewH" preserveAspectRatio="xMidYMid meet" role="img" aria-label="7-day cashflow area spline chart">
          <defs>
            <linearGradient id="pfInflowGrad" x1="0" y1="0" x2="0" y2="1">
              <stop offset="0%" style="stop-color: var(--accent-secondary); stop-opacity: 0.36" />
              <stop offset="100%" style="stop-color: var(--accent-secondary); stop-opacity: 0.02" />
            </linearGradient>
            <linearGradient id="pfOutflowGrad" x1="0" y1="0" x2="0" y2="1">
              <stop offset="0%" style="stop-color: var(--accent-primary); stop-opacity: 0.3" />
              <stop offset="100%" style="stop-color: var(--accent-primary); stop-opacity: 0.02" />
            </linearGradient>
          </defs>

          @for (grid of gridLines(); track grid.y) {
            <line
              [attr.x1]="padX"
              [attr.x2]="viewW - 14"
              [attr.y1]="grid.y"
              [attr.y2]="grid.y"
              class="grid-line"
            />
            <text [attr.x]="padX - 8" [attr.y]="grid.y + 4" text-anchor="end" class="axis-text mono">
              {{ grid.label }}
            </text>
          }

          <path [attr.d]="inflowArea()" fill="url(#pfInflowGrad)" />
          <path [attr.d]="outflowArea()" fill="url(#pfOutflowGrad)" />
          <path [attr.d]="inflowLine()" class="line inflow-line" fill="none" />
          <path [attr.d]="outflowLine()" class="line outflow-line" fill="none" />

          @for (pt of inflowPoints(); track pt.label; let idx = $index) {
            <text [attr.x]="pt.x" [attr.y]="viewH - 10" text-anchor="middle" class="axis-text mono">
              {{ pt.label }}
            </text>
            <circle
              [attr.cx]="pt.x"
              [attr.cy]="pt.y"
              [attr.r]="activeIndex() === idx ? 5 : 3.2"
              class="point inflow-point"
            />
            <circle
              [attr.cx]="outflowPoints()[idx].x"
              [attr.cy]="outflowPoints()[idx].y"
              [attr.r]="activeIndex() === idx ? 5 : 3.2"
              class="point outflow-point"
            />
            <rect
              [attr.x]="pt.x - hitWidth() / 2"
              [attr.y]="padTop"
              [attr.width]="hitWidth()"
              [attr.height]="viewH - padTop - padBottom"
              fill="transparent"
              class="hit-zone"
              tabindex="0"
              (mouseenter)="activeIndex.set(idx)"
              (mouseleave)="activeIndex.set(null)"
              (focus)="activeIndex.set(idx)"
              (blur)="activeIndex.set(null)"
              (click)="activeIndex.set(idx)"
            />
          }
        </svg>

        @if (activeDay(); as day) {
          <div class="tooltip glass-panel mono">
            <strong>{{ day.label }}</strong>
            <span class="in">+₹{{ day.inflow.toFixed(2) }} in</span>
            <span class="out">-₹{{ day.outflow.toFixed(2) }} out</span>
          </div>
        }
      </div>
    </div>
  `,
  styles: `
    .chart-wrap {
      display: flex;
      flex-direction: column;
      gap: 0.9rem;
    }
    .chart-head {
      display: flex;
      flex-wrap: wrap;
      justify-content: space-between;
      align-items: flex-end;
      gap: 0.75rem;
    }
    h3 {
      margin: 0.45rem 0 0;
      font-size: 1.05rem;
    }
    .legend {
      display: flex;
      flex-wrap: wrap;
      gap: 0.85rem;
      font-size: 0.74rem;
      color: var(--text-secondary);
    }
    .legend-item {
      display: inline-flex;
      align-items: center;
      gap: 0.38rem;
    }
    .swatch {
      width: 10px;
      height: 10px;
      border-radius: 3px;
      display: inline-block;
    }
    .swatch.inflow {
      background: var(--accent-secondary);
    }
    .swatch.outflow {
      background: var(--accent-primary);
    }
    .svg-box {
      position: relative;
      width: 100%;
    }
    svg {
      width: 100%;
      height: auto;
      display: block;
    }
    .grid-line {
      stroke: var(--glass-border);
      stroke-dasharray: 3 4;
      stroke-width: 1;
    }
    .axis-text {
      fill: var(--text-muted);
      font-size: 10px;
    }
    .line {
      stroke-width: 2.4;
      stroke-linecap: round;
    }
    .inflow-line {
      stroke: var(--accent-secondary);
    }
    .outflow-line {
      stroke: var(--accent-primary);
    }
    .inflow-point {
      fill: var(--accent-secondary);
      stroke: var(--bg-canvas);
      stroke-width: 1.5;
    }
    .outflow-point {
      fill: var(--accent-primary);
      stroke: var(--bg-canvas);
      stroke-width: 1.5;
    }
    .hit-zone {
      cursor: crosshair;
    }
    .tooltip {
      position: absolute;
      top: 0.25rem;
      right: 0.5rem;
      padding: 0.45rem 0.7rem;
      display: flex;
      align-items: center;
      gap: 0.65rem;
      font-size: 0.72rem;
      pointer-events: none;
    }
    .tooltip .in {
      color: var(--status-success-fg);
    }
    .tooltip .out {
      color: var(--accent-primary);
    }
  `,
})
export class CashflowChartComponent {
  readonly viewW = VIEW_W;
  readonly viewH = VIEW_H;
  readonly padX = PAD_X;
  readonly padTop = PAD_TOP;
  readonly padBottom = PAD_BOTTOM;

  private readonly dataSig = signal<CashflowDayPoint[]>([]);
  readonly activeIndex = signal<number | null>(null);

  @Input() set data(value: CashflowDayPoint[]) {
    this.dataSig.set(value ?? []);
  }

  readonly totalInflow = computed(() =>
    this.dataSig().reduce((sum, pt) => sum + pt.inflow, 0)
  );
  readonly totalOutflow = computed(() =>
    this.dataSig().reduce((sum, pt) => sum + pt.outflow, 0)
  );

  private readonly maxVal = computed(() => {
    let max = 0;
    for (const d of this.dataSig()) {
      max = Math.max(max, d.inflow, d.outflow);
    }
    return max > 0 ? max * 1.15 : 1000;
  });

  readonly inflowPoints = computed<ChartPoint[]>(() => this.mapPoints((d) => d.inflow));
  readonly outflowPoints = computed<ChartPoint[]>(() => this.mapPoints((d) => d.outflow));
  readonly inflowLine = computed(() => buildSmoothPath(this.inflowPoints()));
  readonly outflowLine = computed(() => buildSmoothPath(this.outflowPoints()));
  readonly inflowArea = computed(() => buildAreaPath(this.inflowLine(), this.inflowPoints()));
  readonly outflowArea = computed(() => buildAreaPath(this.outflowLine(), this.outflowPoints()));

  readonly gridLines = computed(() => {
    const max = this.maxVal();
    const chartH = VIEW_H - PAD_TOP - PAD_BOTTOM;
    return [0, 0.5, 1].map((ratio) => {
      const value = max * ratio;
      return {
        y: PAD_TOP + chartH * (1 - ratio),
        label: value >= 1000 ? `${(value / 1000).toFixed(1)}k` : `${Math.round(value)}`,
      };
    });
  });

  readonly activeDay = computed(() => {
    const idx = this.activeIndex();
    const items = this.dataSig();
    return idx !== null && items[idx] ? items[idx] : null;
  });

  readonly hitWidth = computed(() => {
    const items = this.dataSig();
    const usableW = VIEW_W - PAD_X - 18;
    return items.length > 1 ? Math.max(24, usableW / (items.length - 1)) : 56;
  });

  private mapPoints(selector: (d: CashflowDayPoint) => number): ChartPoint[] {
    const items = this.dataSig();
    if (items.length === 0) {
      return [];
    }
    const max = this.maxVal();
    const usableW = VIEW_W - PAD_X - 18;
    const usableH = VIEW_H - PAD_TOP - PAD_BOTTOM;
    const step = items.length > 1 ? usableW / (items.length - 1) : 0;

    return items.map((d, idx) => {
      const val = selector(d);
      return {
        x: PAD_X + step * idx,
        y: PAD_TOP + usableH * (1 - Math.min(val / max, 1)),
        value: val,
        label: d.label,
      };
    });
  }
}
