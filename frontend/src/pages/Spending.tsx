// 지출 분석: 최근 6개월 구독 지출을 월별(카테고리별로 쌓은 막대)과 카테고리별 합계·서비스로 보여준다
import { useEffect, useMemo, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { Bar, BarChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { ApiError, apiGet } from '../api/client';
import { CATEGORY_COLORS, type MonthTotal, OTHER, colorOf, groupOf, monthLabel, shortWon, won } from './spendingData';
import './Overview.css';
import './Spending.css';

type ServiceTotal = { name: string; amount: number; payments: number };

type CategoryTotal = { category: string; amount: number; share: number; services: ServiceTotal[] };

type Spending = {
  from: string;
  to: string;
  months: MonthTotal[];
  categories: CategoryTotal[];
  total: number;
  monthlyAverage: number;
  unknownAmountPayments: number;
  foreign: Record<string, number>;
  exchangeRates: Record<string, number>;
  exchangeRateDate: string | null;
};

type Row = { label: string; total: number; current: boolean; remaining: number } & Record<string, number | string | boolean>;

function ym(value: string) {
  return `${value.slice(0, 4)}년 ${Number(value.slice(5, 7))}월`;
}

export default function Spending() {
  const navigate = useNavigate();
  const [data, setData] = useState<Spending | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [open, setOpen] = useState<string | null>(null);

  useEffect(() => {
    apiGet<Spending>('/api/dashboard/spending')
      .then(setData)
      .catch((e) => {
        if (e instanceof ApiError && e.status === 401) navigate('/login', { replace: true });
        setError(e instanceof Error ? e.message : '불러오지 못했습니다.');
      });
  }, [navigate]);

  // 차트에 쓰는 묶음: 색이 정해진 8개 카테고리 + 그 외. 실제로 금액이 있는 것만, 정해진 순서대로 쌓는다
  const groups = useMemo(() => {
    const used = new Set(data?.months.flatMap((m) => Object.keys(m.byCategory).map(groupOf)) ?? []);
    return [...CATEGORY_COLORS.map(([c]) => c), OTHER].filter((g) => used.has(g));
  }, [data]);

  const rows = useMemo<Row[]>(
    () =>
      (data?.months ?? []).map((m) => {
        const row: Row = { label: monthLabel(m), total: m.total, current: m.current, remaining: m.remaining };
        for (const g of groups) row[g] = 0;
        for (const [category, amount] of Object.entries(m.byCategory)) {
          const g = groupOf(category);
          row[g] = (row[g] as number) + amount;
        }
        return row;
      }),
    [data, groups],
  );

  const foreign = Object.entries(data?.foreign ?? {});
  const rates = Object.entries(data?.exchangeRates ?? {});
  const top = data?.categories[0];
  const maxCategory = data?.categories[0]?.amount ?? 0;

  return (
    <div>
      <div className="page-title">지출 분석</div>

      {error && <div className="card error-text">{error}</div>}
      {!error && !data && <div className="card muted">불러오는 중...</div>}

      {data && data.total === 0 && (
        <div className="card muted">
          최근 6개월 동안 금액이 확인된 구독 결제가 없습니다. <Link to="/mail">메일 수집</Link>이나{' '}
          <Link to="/transactions">거래내역</Link>에서 영수증·CSV를 가져오면 월별·카테고리별 지출을 보여드립니다.
        </div>
      )}

      {data && data.total > 0 && (
        <>
          <div className="stat-row">
            <div className="card stat-card">
              <div className="stat-label">최근 6개월 구독 지출</div>
              <div className="stat-value">{won(data.total)}</div>
              <div className="stat-sub">
                {ym(data.from)} ~ {ym(data.to)} (이번 달은 남은 예정 포함)
              </div>
            </div>
            <div className="card stat-card">
              <div className="stat-label">월 평균</div>
              <div className="stat-value">{won(data.monthlyAverage)}</div>
              <div className="stat-sub">6개월 합계 ÷ 6</div>
            </div>
            {top && (
              <div className="card stat-card">
                <div className="stat-label">가장 많이 쓴 카테고리</div>
                <div className="stat-value">{top.category}</div>
                <div className="stat-sub">
                  {won(top.amount)} · 전체의 {top.share}%
                </div>
              </div>
            )}
          </div>

          <div className="card spending-card">
            <div className="card-title">월별 구독 지출</div>
            {/* 범례는 쌓는 순서(아래부터) 그대로, 글자는 기본 글자색 */}
            <ul className="chart-legend">
              {groups.map((g) => (
                <li key={g}>
                  <span className="swatch" style={{ background: colorOf(g) }} />
                  {g}
                </li>
              ))}
            </ul>
            <div className="spending-chart">
              <ResponsiveContainer width="100%" height={320}>
                <BarChart data={rows} margin={{ top: 8, right: 8, left: 0, bottom: 0 }} barCategoryGap="28%">
                  <CartesianGrid vertical={false} stroke="#e1e0d9" />
                  <XAxis dataKey="label" tickLine={false} axisLine={{ stroke: '#c3c2b7' }} tick={{ fill: '#5c6b7a', fontSize: 13 }} />
                  <YAxis
                    tickFormatter={shortWon}
                    tickLine={false}
                    axisLine={false}
                    width={48}
                    tick={{ fill: '#898781', fontSize: 12 }}
                  />
                  <Tooltip
                    cursor={{ fill: 'rgba(6, 90, 130, 0.06)' }}
                    content={({ active, payload, label }) => {
                      if (!active || !payload?.length) return null;
                      const row = payload[0].payload as Row;
                      return (
                        <div className="spending-tooltip">
                          <strong>{label}</strong>
                          <div className="spending-tooltip-total">{won(row.total)}</div>
                          {[...payload]
                            .reverse()
                            .filter((p) => Number(p.value) > 0)
                            .map((p) => (
                              <div key={String(p.dataKey)} className="spending-tooltip-row">
                                <span className="swatch" style={{ background: colorOf(String(p.dataKey)) }} />
                                <span>{String(p.dataKey)}</span>
                                <span>{won(Number(p.value))}</span>
                              </div>
                            ))}
                          {row.current && row.remaining > 0 && (
                            <div className="muted spending-tooltip-note">남은 결제 예정 {won(row.remaining)} 포함</div>
                          )}
                        </div>
                      );
                    }}
                  />
                  {groups.map((g, i) => (
                    <Bar
                      key={g}
                      dataKey={g}
                      stackId="month"
                      fill={colorOf(g)}
                      stroke="#fff"
                      strokeWidth={2}
                      radius={i === groups.length - 1 ? [4, 4, 0, 0] : 0}
                      maxBarSize={56}
                    />
                  ))}
                </BarChart>
              </ResponsiveContainer>
            </div>
            <p className="muted spending-note">
              막대에 마우스를 올리면 카테고리별 금액이 보입니다. 이번 달은 대시보드처럼 결제 완료 금액에 이번 달 안에 남은 결제 예정을
              더한 값입니다.
            </p>
          </div>

          <div className="card spending-card">
            <div className="card-title">카테고리별 지출 (6개월)</div>
            <ul className="category-list">
              {data.categories.map((c) => (
                <li key={c.category}>
                  <button
                    type="button"
                    className="category-row"
                    aria-expanded={open === c.category}
                    onClick={() => setOpen(open === c.category ? null : c.category)}
                  >
                    <span className="swatch" style={{ background: colorOf(groupOf(c.category)) }} />
                    <span className="category-name">
                      {c.category}
                      {groupOf(c.category) === OTHER && c.category !== OTHER && <span className="muted"> (차트에서는 {OTHER})</span>}
                    </span>
                    <span className="category-bar">
                      <span
                        style={{
                          width: `${maxCategory > 0 ? (c.amount / maxCategory) * 100 : 0}%`,
                          background: colorOf(groupOf(c.category)),
                        }}
                      />
                    </span>
                    <span className="category-amount">{won(c.amount)}</span>
                    <span className="category-share muted">{c.share}%</span>
                    <span className="category-toggle muted">{open === c.category ? '▴' : '▾'}</span>
                  </button>
                  {open === c.category && (
                    <ul className="service-list">
                      {c.services.map((s) => (
                        <li key={s.name}>
                          <span>{s.name}</span>
                          <span className="muted">{s.payments > 0 ? `결제 ${s.payments}건` : '이번 달 결제 예정'}</span>
                          <span>{won(s.amount)}</span>
                        </li>
                      ))}
                      <li className="service-more">
                        <Link to="/subscriptions">구독 목록에서 자세히 보기 →</Link>
                      </li>
                    </ul>
                  )}
                </li>
              ))}
            </ul>
            <p className="muted spending-note">
              카테고리는 구독 서비스 사전 기준이고, 사전에 없는 서비스는 '기타'입니다. 줄을 누르면 서비스별 금액이 보입니다.
              {data.unknownAmountPayments > 0 && ` 금액을 모르는 결제 ${data.unknownAmountPayments}건은 합계에 넣지 않았습니다.`}
              {foreign.length > 0 &&
                ` 환율을 받지 못한 외화 결제(${foreign.map(([cur, amount]) => `${cur} ${amount.toFixed(2)}`).join(', ')})는 빠져 있습니다.`}
              {rates.length > 0 &&
                ` 외화는 오늘 환율(${rates.map(([cur, rate]) => `1 ${cur} = ${rate.toLocaleString('ko-KR')}원`).join(', ')}${
                  data.exchangeRateDate ? `, ${data.exchangeRateDate} 기준` : ''
                })로 원화로 바꿔 넣었습니다.`}
            </p>
          </div>
        </>
      )}
    </div>
  );
}
