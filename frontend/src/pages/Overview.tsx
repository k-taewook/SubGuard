// 대시보드: 구독 후보로 계산한 이번 달 구독 지출·구독 개수·전월 대비 변화와 다가오는 결제를 보여준다
import { useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { ApiError, apiGet } from '../api/client';
import './Overview.css';

type Cycle = 'WEEKLY' | 'MONTHLY' | 'QUARTERLY' | 'YEARLY';

type Upcoming = {
  name: string;
  date: string;
  amount: number | null;
  currency: string | null;
  estimated: boolean;
  cycle: Cycle | null;
};

type Summary = {
  month: string;
  paidThisMonth: number;
  remainingThisMonth: number;
  expectedThisMonth: number;
  lastMonth: number;
  change: number;
  changeRate: number | null;
  foreignThisMonth: Record<string, number>;
  unknownAmountPayments: number;
  activeCount: number;
  cancellingCount: number;
  monthlyEquivalent: number;
  upcoming: Upcoming[];
};

const CYCLE_LABEL: Record<Cycle, string> = { WEEKLY: '매주', MONTHLY: '매월', QUARTERLY: '3개월마다', YEARLY: '매년' };

function won(amount: number) {
  return `${Math.round(amount).toLocaleString('ko-KR')}원`;
}

function money(amount: number | null, currency: string | null) {
  if (amount === null) return '금액 미확인';
  return currency && currency !== 'KRW' ? `${currency} ${amount.toFixed(2)}` : won(amount);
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
  const empty = summary !== null && summary.activeCount === 0 && summary.cancellingCount === 0;
  const direction = summary === null || summary.change === 0 ? 'same' : summary.change > 0 ? 'up' : 'down';

  return (
    <div>
      <div className="page-title">대시보드</div>

      {error && <div className="card error-text">{error}</div>}
      {!error && !summary && <div className="card muted">불러오는 중...</div>}

      {summary && (
        <>
          <div className="stat-row">
            <div className="card stat-card">
              <div className="stat-label">{monthLabel} 구독 지출 (예상)</div>
              <div className="stat-value">{won(summary.expectedThisMonth)}</div>
              <div className="stat-sub">
                결제 완료 {won(summary.paidThisMonth)} · 남은 예정 {won(summary.remainingThisMonth)}
                {foreign.map(([currency, amount]) => ` · ${currency} ${amount.toFixed(2)} 별도`)}
                {summary.unknownAmountPayments > 0 && ` · 금액 모름 ${summary.unknownAmountPayments}건`}
              </div>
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
            </div>
          </div>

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
                      <div className="upcoming-amount">{money(u.amount, u.currency)}</div>
                    </li>
                  ))}
                </ul>
              )}
              <p className="muted overview-hint">
                전체 목록과 감지 근거는 <Link to="/subscriptions">구독 목록</Link>에서 볼 수 있습니다. 이번 달 예상은 결제 완료 금액에 이번 달
                안에 남은 결제 예정 금액을 더한 값이고, 외화 결제는 따로 표시합니다.
              </p>
            </div>
          )}
        </>
      )}
    </div>
  );
}
