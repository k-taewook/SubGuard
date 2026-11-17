// 대시보드: 구독 후보로 계산한 이번 달 구독 지출·구독 개수·전월 대비 변화, 최근 6개월 추이와 다가오는 결제를 보여준다
import { useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { Bar, BarChart, CartesianGrid, Cell, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { ApiError, apiGet } from '../api/client';
import { type MonthTotal, monthLabel as trendLabel, shortWon } from './spendingData';
import './Overview.css';
import './Spending.css';

type Cycle = 'WEEKLY' | 'MONTHLY' | 'QUARTERLY' | 'YEARLY';

type Upcoming = {
  name: string;
  date: string;
  amount: number | null;
  currency: string | null;
  estimated: boolean;
  cycle: Cycle | null;
};

// 전월 대비 변동 근거(구독별 지난달 → 이번 달 금액과 이유)
type ChangeReason = 'CANCELLED' | 'NEW' | 'RESUMED' | 'NOT_YET' | 'CHANGED';

type ChangeItem = {
  name: string;
  lastMonth: number;
  thisMonth: number;
  diff: number;
  reason: ChangeReason;
  cancelledOn: string | null;
  nextBillingOn: string | null;
};

// 이상결제 알림(ai-service가 구독별 결제 시계열로 찾음). detail에 판단 근거가 들어 있다
type Severity = 'HIGH' | 'MEDIUM' | 'LOW';

type Alert = {
  name: string;
  type: string;
  severity: Severity;
  date: string;
  title: string;
  detail: string;
  amount: number | null;
  previousAmount: number | null;
  currency: string | null;
};

const SEVERITY_LABEL: Record<Severity, string> = { HIGH: '확인 필요', MEDIUM: '주의', LOW: '알림' };

type Summary = {
  month: string;
  paidThisMonth: number;
  remainingThisMonth: number;
  expectedThisMonth: number;
  lastMonth: number;
  change: number;
  changeRate: number | null;
  foreignThisMonth: Record<string, number>;
  convertedThisMonth: Record<string, number>;
  exchangeRates: Record<string, number>;
  exchangeRateDate: string | null;
  unknownAmountPayments: number;
  activeCount: number;
  cancellingCount: number;
  monthlyEquivalent: number;
  upcoming: Upcoming[];
  changes: ChangeItem[];
  alerts: Alert[];
  trend: MonthTotal[]; // 이번 달을 포함한 최근 6개월(지출 분석 화면과 같은 계산)
  recommendationCount: number; // 해지 추천 건수(구독 목록에서 자세히)
};

const CYCLE_LABEL: Record<Cycle, string> = { WEEKLY: '매주', MONTHLY: '매월', QUARTERLY: '3개월마다', YEARLY: '매년' };

function won(amount: number) {
  return `${Math.round(amount).toLocaleString('ko-KR')}원`;
}

// 외화는 환율이 있으면 원화 환산 금액을 함께 쓴다("USD 22.00 (≈29,156원)")
function money(amount: number | null, currency: string | null, rates: Record<string, number> = {}) {
  if (amount === null) return '금액 미확인';
  if (!currency || currency === 'KRW') return won(amount);
  const rate = rates[currency];
  return `${currency} ${amount.toFixed(2)}${rate ? ` (≈${won(amount * rate)})` : ''}`;
}

function changeReason(c: ChangeItem) {
  switch (c.reason) {
    case 'CANCELLED':
      return `구독 해지${c.cancelledOn ? ` (${c.cancelledOn} 종료)` : ''}`;
    case 'NEW':
      return '새 구독';
    case 'RESUMED':
      return '지난달에는 결제 없음';
    case 'NOT_YET':
      return `이번 달 결제 없음${c.nextBillingOn ? ` (다음 결제 ${c.nextBillingOn})` : ''}`;
    default:
      return '금액 변경';
  }
}

function signedWon(amount: number) {
  return `${amount > 0 ? '+' : amount < 0 ? '−' : ''}${won(Math.abs(amount))}`;
}

// 오늘 기준 며칠 남았는지(날짜 문자열은 YYYY-MM-DD)
function daysLeft(date: string) {
  const today = new Date();
  const start = Date.UTC(today.getFullYear(), today.getMonth(), today.getDate());
  const [y, m, d] = date.split('-').map(Number);
  const diff = Math.round((Date.UTC(y, m - 1, d) - start) / 86400000);
  return diff === 0 ? '오늘' : `${diff}일 후`;
}

export default function Overview() {
  const navigate = useNavigate();
  const [summary, setSummary] = useState<Summary | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [showChanges, setShowChanges] = useState(false);

  useEffect(() => {
    apiGet<Summary>('/api/dashboard/summary')
      .then(setSummary)
      .catch((e) => {
        if (e instanceof ApiError && e.status === 401) navigate('/login', { replace: true });
        setError(e instanceof Error ? e.message : '불러오지 못했습니다.');
      });
  }, [navigate]);

  const monthLabel = summary ? `${Number(summary.month.slice(5, 7))}월` : '이번 달';
  const foreign = Object.entries(summary?.foreignThisMonth ?? {});
  const converted = Object.entries(summary?.convertedThisMonth ?? {});
  const rates = summary?.exchangeRates ?? {};
  const empty = summary !== null && summary.activeCount === 0 && summary.cancellingCount === 0;
  const direction = summary === null || summary.change === 0 ? 'same' : summary.change > 0 ? 'up' : 'down';

  return (
    <div>
      <div className="page-title">대시보드</div>

      {error && <div className="card error-text">{error}</div>}
      {!error && !summary && <div className="card muted">불러오는 중...</div>}

      {summary && (
        <>
          {!empty && (
            <div className="card alert-card">
              <div className="card-title">
                이상결제 알림{summary.alerts.length > 0 ? ` ${summary.alerts.length}건` : ''}
              </div>
              {summary.alerts.length === 0 ? (
                <p className="muted alert-none">최근 60일 동안 평소와 다른 결제가 없습니다.</p>
              ) : (
                <ul className="alert-list">
                  {summary.alerts.map((a) => (
                    <li key={`${a.name}-${a.type}-${a.date}`} className={`alert-item alert-${a.severity.toLowerCase()}`}>
                      <span className="alert-badge">{SEVERITY_LABEL[a.severity]}</span>
                      <div className="alert-body">
                        <strong>
                          {a.title} · {a.name}
                        </strong>
                        <div className="muted">{a.detail}</div>
                        {a.type === 'NEW_RECURRING' && (
                          <Link className="alert-link" to="/subscriptions">
                            구독 목록에서 어떤 서비스인지 지정 →
                          </Link>
                        )}
                      </div>
                      <div className="alert-date muted">{a.date}</div>
                    </li>
                  ))}
                </ul>
              )}
            </div>
          )}

          <div className="stat-row">
            <div className="card stat-card">
              <div className="stat-label">{monthLabel} 구독 지출 (예상)</div>
              <div className="stat-value">{won(summary.expectedThisMonth)}</div>
              <div className="stat-sub">
                결제 완료 {won(summary.paidThisMonth)} · 남은 예정 {won(summary.remainingThisMonth)}
                {converted.map(([currency, amount]) => ` · ${currency} ${amount.toFixed(2)} 원화 환산 포함`)}
                {foreign.map(([currency, amount]) => ` · ${currency} ${amount.toFixed(2)} 별도`)}
                {summary.unknownAmountPayments > 0 && ` · 금액 모름 ${summary.unknownAmountPayments}건`}
              </div>
              {Object.keys(rates).length > 0 && (
                <div className="stat-sub stat-rate">
                  환율{' '}
                  {Object.entries(rates)
                    .map(([currency, rate]) => `1 ${currency} = ${rate.toLocaleString('ko-KR')}원`)
                    .join(', ')}
                  {summary.exchangeRateDate && ` (${summary.exchangeRateDate} 기준)`}
                </div>
              )}
            </div>
            <div className="card stat-card">
              <div className="stat-label">이용 중인 구독</div>
              <div className="stat-value">{summary.activeCount}개</div>
              <div className="stat-sub">
                월 환산 {won(summary.monthlyEquivalent)}
                {summary.cancellingCount > 0 && ` · 해지 예정 ${summary.cancellingCount}개`}
              </div>
            </div>
            <div className="card stat-card">
              <div className="stat-label">전월 대비</div>
              <div className={`stat-value stat-change-${direction}`}>
                {direction === 'same' ? '변화 없음' : `${direction === 'up' ? '+' : '−'}${won(Math.abs(summary.change))}`}
              </div>
              <div className="stat-sub">
                지난달 {won(summary.lastMonth)}
                {summary.changeRate !== null && summary.change !== 0 && ` · ${summary.changeRate > 0 ? '+' : ''}${summary.changeRate}%`}
              </div>
              {summary.changes.length > 0 && (
                <button type="button" className="change-toggle" onClick={() => setShowChanges(!showChanges)}>
                  변동 근거 {summary.changes.length}건 {showChanges ? '접기 ▴' : '보기 ▾'}
                </button>
              )}
            </div>
          </div>

          {showChanges && summary.changes.length > 0 && (
            <div className="card overview-next">
              <div className="card-title">전월 대비 변동 근거</div>
              <ul className="change-list">
                {summary.changes.map((c) => (
                  <li key={c.name}>
                    <div className="change-name">
                      <strong>{c.name}</strong>
                      <span className="muted">{changeReason(c)}</span>
                    </div>
                    <div className="change-flow muted">
                      지난달 {won(c.lastMonth)} → 이번 달 {won(c.thisMonth)}
                    </div>
                    <div className={`change-diff stat-change-${c.diff > 0 ? 'up' : 'down'}`}>{signedWon(c.diff)}</div>
                  </li>
                ))}
              </ul>
              <p className="muted overview-hint">
                구독마다 지난달 결제 금액과 이번 달 금액(결제 완료 + 이번 달 안에 남은 결제 예정)을 비교했습니다. 모두 더하면 전월 대비
                금액({signedWon(summary.change)})이 됩니다.
              </p>
            </div>
          )}

          {summary.recommendationCount > 0 && (
            <div className="card overview-next rec-banner">
              <span>
                <strong>해지 추천 {summary.recommendationCount}건</strong>
                <span className="muted"> · 거의 안 쓰거나 겹치는 구독이 있습니다.</span>
              </span>
              <Link to="/subscriptions">구독 목록에서 보기 →</Link>
            </div>
          )}

          {!empty && summary.trend.some((m) => m.total > 0) && (
            <div className="card overview-next">
              <div className="trend-head">
                <div className="card-title">최근 6개월 구독 지출</div>
                <Link to="/spending">지출 분석 보기 →</Link>
              </div>
              <ResponsiveContainer width="100%" height={180}>
                <BarChart data={summary.trend.map((m) => ({ ...m, label: trendLabel(m) }))} margin={{ top: 8, right: 8, left: 0, bottom: 0 }}>
                  <CartesianGrid vertical={false} stroke="#e1e0d9" />
                  <XAxis dataKey="label" tickLine={false} axisLine={{ stroke: '#c3c2b7' }} tick={{ fill: '#5c6b7a', fontSize: 12 }} />
                  <YAxis tickFormatter={shortWon} tickLine={false} axisLine={false} width={44} tick={{ fill: '#898781', fontSize: 12 }} />
                  <Tooltip
                    cursor={{ fill: 'rgba(6, 90, 130, 0.06)' }}
                    content={({ active, payload, label }) => {
                      if (!active || !payload?.length) return null;
                      const m = payload[0].payload as MonthTotal;
                      return (
                        <div className="spending-tooltip">
                          <strong>{label}</strong>
                          <div className="spending-tooltip-total">{won(m.total)}</div>
                          {m.current && m.remaining > 0 && (
                            <div className="muted spending-tooltip-note">남은 결제 예정 {won(m.remaining)} 포함</div>
                          )}
                        </div>
                      );
                    }}
                  />
                  <Bar dataKey="total" radius={[4, 4, 0, 0]} maxBarSize={44}>
                    {/* 이번 달은 아직 예상이라 옅게 */}
                    {summary.trend.map((m) => (
                      <Cell key={m.month} fill={m.current ? '#86b6ef' : '#2a78d6'} />
                    ))}
                  </Bar>
                </BarChart>
              </ResponsiveContainer>
            </div>
          )}

          {empty ? (
            <div className="card overview-next">
              <div className="card-title">시작하기</div>
              <p className="muted">
                <Link to="/mail">메일 수집</Link> 화면에서 Gmail·네이버 메일의 영수증을 가져오고, <Link to="/transactions">거래내역</Link>{' '}
                화면에서 은행·카드사 CSV를 올리면, 구독 서비스와 결제 주기·다음 결제일을 자동으로 찾아 이곳에 보여줍니다.
              </p>
            </div>
          ) : (
            <div className="card overview-next">
              <div className="card-title">다가오는 결제 (30일 안)</div>
              {summary.upcoming.length === 0 ? (
                <p className="muted">30일 안에 예정된 결제가 없습니다.</p>
              ) : (
                <ul className="upcoming-list">
                  {summary.upcoming.map((u) => (
                    <li key={u.name}>
                      <span className="upcoming-icon">{u.name.slice(0, 1)}</span>
                      <div className="upcoming-name">
                        <strong>{u.name}</strong>
                        <span className="muted">{u.cycle ? CYCLE_LABEL[u.cycle] : '주기 미확인'}</span>
                      </div>
                      <div className="upcoming-date">
                        <div>
                          {u.date}
                          {u.estimated && <span className="upcoming-estimated">예상</span>}
                        </div>
                        <div className="muted">{daysLeft(u.date)}</div>
                      </div>
                      <div className="upcoming-amount">{money(u.amount, u.currency, rates)}</div>
                    </li>
                  ))}
                </ul>
              )}
              <p className="muted overview-hint">
                전체 목록과 감지 근거는 <Link to="/subscriptions">구독 목록</Link>에서 볼 수 있습니다. 이번 달 예상은 결제 완료 금액에 이번 달
                안에 남은 결제 예정 금액을 더한 값이고, 외화 결제는 오늘 환율로 원화로 바꿔 포함합니다(환율을 받지 못하면 따로 표시).
              </p>
            </div>
          )}
        </>
      )}
    </div>
  );
}
