// 메일·CSV에서 찾은 구독 후보(정규화된 서비스명·금액·다음 결제일·감지 신뢰도)와 가맹점명 정규화 전/후, 해지 추천을 보여주는 화면
import { Fragment, useCallback, useEffect, useState } from 'react';
import type { FormEvent } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { ApiError, apiGet, apiPut } from '../api/client';
import './Subscriptions.css';

type Source = 'EMAIL' | 'CSV';

type Status = 'ACTIVE' | 'CANCELLING' | 'CANCELLED';

type Cycle = 'WEEKLY' | 'MONTHLY' | 'QUARTERLY' | 'YEARLY';

// 사용자가 표시한 이용 빈도. '거의 안 씀'은 해지 추천에 올라간다
type Usage = 'OFTEN' | 'SOMETIMES' | 'RARELY';

const USAGE_LABEL: Record<Usage, string> = { OFTEN: '자주 씀', SOMETIMES: '가끔', RARELY: '거의 안 씀' };

// 캘린더에서 직접 등록한 내용(anchor부터 cycle마다 결제)
type Registration = { name: string; amount: number | null; cycle: Cycle; anchor: string; category: string | null };

// 해지 추천: 거의 안 씀 / 다른 구독에 포함 / 같은 종류 여러 개. monthlySaving은 해지하면 아낄 수 있는 월 금액(원)
type RecommendationType = 'RARELY_USED' | 'INCLUDED' | 'SAME_CATEGORY';

type Recommendation = {
  type: RecommendationType;
  title: string;
  detail: string;
  services: { name: string; category: string | null; monthlyAmount: number | null; usage: Usage | null; cancelUrl: string | null }[];
  monthlySaving: number | null;
};

const RECOMMENDATION_LABEL: Record<RecommendationType, string> = {
  RARELY_USED: '거의 안 씀',
  INCLUDED: '포함 중복',
  SAME_CATEGORY: '같은 종류',
};

type Candidate = {
  name: string;
  category: string | null;
  status: Status;
  cancelledOn: string | null;
  amount: number | null;
  amountEdited: boolean;
  currency: string | null;
  lastPaidOn: string | null;
  nextBillingOn: string | null;
  nextBillingEstimated: boolean;
  scheduledAmount: number | null;
  scheduledOn: string | null;
  confidence: number;
  reasons: string[];
  sources: Source[];
  paymentCount: number;
  rawNames: string[];
  cycle: Cycle | null;
  cycleIntervalDays: number | null;
  monthlyAmount: number | null;
  payments: { date: string; amount: number | null; currency: string | null }[];
  known: boolean;
  registration: Registration | null;
  usage: Usage | null;
};

// 미확인 결제 확인: 구독 목록의 이름(source)을 어떤 서비스(target)라고 직접 지정한 것. amount가 있으면 그 금액의 결제만
type Mapping = { source: string; amount: number | null; target: string };

type NormalizationRow = {
  raw: string;
  normalized: string;
  category: string | null;
  method: 'dictionary' | 'similarity' | 'cleaned' | 'payment' | 'user';
  count: number;
  sources: Source[];
};

type Result = {
  candidates: Candidate[];
  hidden: Candidate[];
  normalization: NormalizationRow[];
  mappings: Mapping[];
};

// 외화 1단위당 원(오늘 환율). 받지 못했으면 krwPerUnit이 비어 있다
type Rates = { krwPerUnit: Record<string, number>; date: string | null };

// 신뢰도가 낮거나 해지된 후보만 목록에서 지울 수 있다
const DELETABLE_CONFIDENCE = 60;

// App Store·Google Play 대리 결제처럼 어떤 앱의 결제인지 모르는 후보의 카테고리(ai-service 서비스 사전과 같은 이름)
const STORE_CATEGORY = '앱마켓';

const SOURCE_LABEL: Record<Source, string> = { EMAIL: '메일', CSV: 'CSV' };
const METHOD_LABEL: Record<NormalizationRow['method'], string> = {
  dictionary: '사전',
  similarity: '유사도',
  cleaned: '잡음 제거',
  payment: '같은 결제',
  user: '직접 지정',
};

function money(amount: number | null, currency: string | null) {
  if (amount === null) return '—';
  return currency === 'USD' ? `$${amount.toFixed(2)}` : `${amount.toLocaleString('ko-KR')}원`;
}

const WEEKDAYS = ['일', '월', '화', '수', '목', '금', '토'];

// 판별한 결제 주기로 다음 결제일을 읽기 쉽게 쓴다. 주기를 모르면 월 결제로 가정한다
function cycleLabel(cycle: Cycle | null, date: string) {
  const [y, m, d] = date.split('-').map(Number);
  switch (cycle) {
    case 'WEEKLY':
      return `매주 ${WEEKDAYS[new Date(y, m - 1, d).getDay()]}요일`;
    case 'QUARTERLY':
      return `3개월마다 ${d}일`;
    case 'YEARLY':
      return `매년 ${m}월 ${d}일`;
    default:
      return `매월 ${d}일`;
  }
}

export default function Subscriptions() {
  const navigate = useNavigate();
  const [result, setResult] = useState<Result | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [open, setOpen] = useState<string | null>(null);
  const [editing, setEditing] = useState<string | null>(null);
  const [draft, setDraft] = useState('');
  const [saveError, setSaveError] = useState<string | null>(null);
  const [showHidden, setShowHidden] = useState(false);
  const [assignTarget, setAssignTarget] = useState('');
  const [assignAmount, setAssignAmount] = useState('');
  const [assignError, setAssignError] = useState<string | null>(null);
  const [rates, setRates] = useState<Rates>({ krwPerUnit: {}, date: null });
  const [recommendations, setRecommendations] = useState<Recommendation[]>([]);

  const load = useCallback(() => {
    Promise.all([
      apiGet<Result>('/api/subscriptions/candidates'),
      apiGet<Recommendation[]>('/api/subscriptions/recommendations'),
    ])
      .then(([data, recs]) => {
        setResult(data);
        setRecommendations(recs);
        setError(null);
      })
      .catch((e) => {
        if (e instanceof ApiError && e.status === 401) navigate('/login', { replace: true });
        setError(e instanceof Error ? e.message : '불러오지 못했습니다.');
      });
  }, [navigate]);

  useEffect(() => {
    load();
    // 환율을 못 받으면 외화 구독료는 합계에 넣지 않고 따로 보여준다
    apiGet<Rates>('/api/dashboard/exchange-rates')
      .then(setRates)
      .catch(() => undefined);
  }, [load]);

  const startEdit = (c: Candidate) => {
    setEditing(c.name);
    setDraft(c.amount === null ? '' : String(c.amount));
    setSaveError(null);
  };

  // 금액을 비우고 저장하면 직접 입력한 값을 지우고 메일·CSV에서 찾은 금액으로 돌아간다
  const saveAmount = async (event: FormEvent, name: string) => {
    event.preventDefault();
    const text = draft.replace(/[,\s원]/g, '');
    const amount = text === '' ? null : Number(text);
    if (amount !== null && (!Number.isFinite(amount) || amount < 0)) {
      setSaveError('0 이상의 숫자를 입력하세요.');
      return;
    }
    try {
      await apiPut('/api/subscriptions/amount', { name, amount });
      setEditing(null);
      load();
    } catch (e) {
      if (e instanceof ApiError && e.status === 401) navigate('/login', { replace: true });
      setSaveError(e instanceof Error ? e.message : '저장하지 못했습니다.');
    }
  };

  // 삭제는 목록에서 숨기기만 한다(메일·거래 데이터는 그대로). 숨긴 뒤 새 결제가 들어오면 다시 나타난다
  const setHidden = async (name: string, hidden: boolean) => {
    if (hidden && !window.confirm(`'${name}'을(를) 구독 목록에서 삭제할까요?\n새 결제가 들어오면 다시 나타나고, 아래 '숨긴 항목'에서 복원할 수 있습니다.`)) {
      return;
    }
    try {
      await apiPut('/api/subscriptions/hidden', { name, hidden });
      load();
    } catch (e) {
      if (e instanceof ApiError && e.status === 401) navigate('/login', { replace: true });
      setError(e instanceof Error ? e.message : '처리하지 못했습니다.');
    }
  };

  // 어떤 서비스인지 지정한다(App Store는 금액별). 빈 이름으로 저장하면 지정을 취소한다
  const saveMapping = async (source: string, amount: number | null, target: string) => {
    try {
      await apiPut('/api/subscriptions/mapping', { source, amount, target });
      setAssignTarget('');
      setAssignError(null);
      setOpen(null);
      load();
    } catch (e) {
      if (e instanceof ApiError && e.status === 401) navigate('/login', { replace: true });
      setAssignError(e instanceof Error ? e.message : '저장하지 못했습니다.');
    }
  };

  // 이용 빈도를 표시한다. 같은 버튼을 다시 누르면 표시를 지운다
  const saveUsage = async (name: string, usage: Usage | null) => {
    try {
      await apiPut('/api/subscriptions/usage', { name, usage });
      load();
    } catch (e) {
      if (e instanceof ApiError && e.status === 401) navigate('/login', { replace: true });
      setError(e instanceof Error ? e.message : '저장하지 못했습니다.');
    }
  };

  // 사전에 없는 이름이나 App Store 결제처럼 어떤 서비스인지 확인이 필요한 후보
  const needsConfirm = (c: Candidate) => c.category === STORE_CATEGORY || !c.known;

  const openAssign = (c: Candidate) => {
    setOpen(c.name);
    setAssignTarget('');
    setAssignError(null);
    // App Store는 금액마다 다른 앱일 수 있어 최근 결제 금액을 기본으로 고른다
    setAssignAmount(c.category === STORE_CATEGORY && c.amount !== null ? String(c.amount) : '');
  };

  const candidates = result?.candidates ?? [];
  // 해지했거나 해지 예정인 구독은 합계에서 뺀다
  const active = candidates.filter((c) => c.status === 'ACTIVE');
  const ended = candidates.length - active.length;
  // 연간·주간 결제는 한 달 기준으로 바꾼 금액(monthlyAmount)으로 더한다
  // 외화 구독료는 오늘 환율로 원화로 바꿔 더하고, 환율이 없는 통화만 따로 보여준다
  let krwTotal = 0;
  const unconverted: Record<string, number> = {};
  const usedRates = new Set<string>();
  for (const c of active) {
    if (c.monthlyAmount === null) continue;
    if (!c.currency || c.currency === 'KRW') {
      krwTotal += c.monthlyAmount;
    } else if (rates.krwPerUnit[c.currency]) {
      krwTotal += Math.round(c.monthlyAmount * rates.krwPerUnit[c.currency]);
      usedRates.add(c.currency);
    } else {
      unconverted[c.currency] = (unconverted[c.currency] ?? 0) + c.monthlyAmount;
    }
  }
  const merged = (result?.normalization ?? []).filter((r) => r.raw !== r.normalized);
  // 이름이 바뀐 것부터 보여준다(발표 때 정규화 전/후 비교가 바로 보이도록)
  const rows = [...(result?.normalization ?? [])].sort(
    (a, b) => Number(a.raw === a.normalized) - Number(b.raw === b.normalized),
  );

  return (
    <div>
      <div className="page-title">구독 목록</div>

      {error && <div className="card error-text">{error}</div>}
      {!error && !result && <div className="card muted">불러오는 중...</div>}

      {result && (
        <>
          <div className="sub-summary">
            <div className="card sub-stat">
              <div className="sub-stat-value">{active.length}개</div>
              <div className="sub-stat-label">이용 중인 구독 후보{ended > 0 && ` (해지 ${ended}개 별도)`}</div>
            </div>
            <div className="card sub-stat">
              <div className="sub-stat-value">
                {krwTotal.toLocaleString('ko-KR')}원
                {Object.entries(unconverted).map(([currency, amount]) => ` + ${money(amount, currency)}`)}
              </div>
              <div className="sub-stat-label">
                월 환산 구독료 합계 (연간 결제는 12로 나눔)
                {usedRates.size > 0 &&
                  ` · 외화는 ${[...usedRates]
                    .map((cur) => `1 ${cur} = ${rates.krwPerUnit[cur].toLocaleString('ko-KR')}원`)
                    .join(', ')}${rates.date ? `(${rates.date} 기준)` : ''}으로 환산`}
              </div>
            </div>
            <div className="card sub-stat">
              <div className="sub-stat-value">{merged.length}개</div>
              <div className="sub-stat-label">정규화로 이름이 바뀐 가맹점</div>
            </div>
          </div>

          <section className="card sub-table-card">
            <div className="card-title">해지 추천{recommendations.length > 0 && ` ${recommendations.length}건`}</div>
            {recommendations.length === 0 ? (
              <p className="muted sub-desc">
                지금은 해지 추천이 없습니다. 구독을 눌러 이용 빈도를 '거의 안 씀'으로 표시하면 해지 추천에 올라가고, 같은 종류(영상·음악·클라우드·AI·도서)
                구독이 여러 개이거나 다른 구독에 포함된 구독도 찾아 드립니다.
              </p>
            ) : (
              <ul className="rec-list">
                {recommendations.map((r) => (
                  <li key={r.title} className={`rec-item rec-${r.type.toLowerCase()}`}>
                    <div className="rec-head">
                      <span className="rec-badge">{RECOMMENDATION_LABEL[r.type]}</span>
                      <strong>{r.title}</strong>
                      {r.monthlySaving !== null && <span className="rec-saving">월 {money(r.monthlySaving, 'KRW')} 절약</span>}
                    </div>
                    <div className="muted">{r.detail}</div>
                    <ul className="rec-services">
                      {r.services.map((s) => (
                        <li key={s.name}>
                          <span>
                            {s.name}
                            {s.monthlyAmount !== null && <span className="muted"> · 월 {money(s.monthlyAmount, 'KRW')}</span>}
                            {s.usage && <span className="muted"> · {USAGE_LABEL[s.usage]}</span>}
                          </span>
                          {s.cancelUrl ? (
                            <a href={s.cancelUrl} target="_blank" rel="noopener noreferrer">
                              해지 페이지 ↗
                            </a>
                          ) : (
                            <span className="muted">앱·웹의 '구독 관리'에서 해지</span>
                          )}
                        </li>
                      ))}
                    </ul>
                  </li>
                ))}
              </ul>
            )}
          </section>

          <section className="card sub-table-card">
            <div className="card-title">구독 후보</div>
            <p className="muted sub-desc">
              메일 영수증과 CSV 결제를 같은 서비스끼리 묶고, 결제 간격으로 주기(매주·매월·3개월·매년)를 판별해 다음 결제일을 예측합니다.
              행을 누르면 근거를 볼 수 있습니다.
            </p>
            {candidates.length === 0 ? (
              <p className="muted">
                아직 구독 후보가 없습니다. <Link to="/mail">메일 수집</Link>이나 <Link to="/transactions">거래내역</Link>에서 데이터를
                가져오세요.
              </p>
            ) : (
              <table className="sub-table">
                <thead>
                  <tr>
                    <th>서비스명</th>
                    <th>금액</th>
                    <th>다음 결제일</th>
                    <th>감지 신뢰도</th>
                  </tr>
                </thead>
                <tbody>
                  {candidates.map((c) => (
                    <Fragment key={c.name}>
                      <tr
                        className={`sub-row${c.status === 'ACTIVE' ? '' : ' sub-ended'}`}
                        onClick={() => setOpen(open === c.name ? null : c.name)}
                      >
                        <td>
                          <div className="sub-service">
                            <span className="sub-icon">{c.name.slice(0, 1)}</span>
                            <div>
                              <div className="sub-name">{c.name}</div>
                              {c.category && <span className="sub-category">{c.category}</span>}
                              {c.category === STORE_CATEGORY && <span className="sub-unknown">서비스 미확인</span>}
                              {c.registration && <span className="sub-registered">직접 등록</span>}
                              {c.usage === 'RARELY' && <span className="sub-rarely">거의 안 씀</span>}
                              {needsConfirm(c) && (
                                <button
                                  type="button"
                                  className="sub-assign-button"
                                  onClick={(e) => {
                                    e.stopPropagation();
                                    openAssign(c);
                                  }}
                                >
                                  서비스 지정
                                </button>
                              )}
                              {c.status !== 'ACTIVE' && (
                                <span className="sub-cancel">
                                  {c.status === 'CANCELLING' ? '해지 예정' : '해지됨'}
                                  {c.cancelledOn && ` ${c.cancelledOn}`}
                                </span>
                              )}
                            </div>
                          </div>
                        </td>
                        <td onClick={(e) => editing === c.name && e.stopPropagation()}>
                          {editing === c.name ? (
                            <form className="sub-amount-form" onSubmit={(e) => saveAmount(e, c.name)}>
                              <input
                                autoFocus
                                inputMode="decimal"
                                placeholder="금액 (비우면 원래 값)"
                                value={draft}
                                onChange={(e) => setDraft(e.target.value)}
                              />
                              <button className="btn-primary" type="submit">
                                저장
                              </button>
                              <button className="btn-secondary" type="button" onClick={() => setEditing(null)}>
                                취소
                              </button>
                              {saveError && <div className="error-text">{saveError}</div>}
                            </form>
                          ) : (
                            <div className="sub-amount">
                              {c.amount === null ? <span className="muted">금액 미확인</span> : money(c.amount, c.currency)}
                              {c.amountEdited && <span className="sub-edited">직접 입력</span>}
                              <button
                                type="button"
                                className="sub-edit-button"
                                onClick={(e) => {
                                  e.stopPropagation();
                                  startEdit(c);
                                }}
                              >
                                {c.amount === null ? '입력' : '수정'}
                              </button>
                            </div>
                          )}
                          {c.scheduledAmount !== null && (
                            <div className="sub-scheduled">
                              예정 {money(c.scheduledAmount, c.currency)}
                              {c.scheduledOn && ` (${c.scheduledOn}부터)`}
                            </div>
                          )}
                        </td>
                        <td>
                          {c.nextBillingOn ? (
                            <>
                              <div>
                                {cycleLabel(c.cycle, c.nextBillingOn)}
                                {c.cycle === null && <span className="sub-estimated">주기 미확인</span>}
                              </div>
                              <div className="muted sub-date">
                                {c.nextBillingOn}
                                {c.nextBillingEstimated && <span className="sub-estimated">예상</span>}
                              </div>
                            </>
                          ) : (
                            <span className="muted">—</span>
                          )}
                        </td>
                        <td>
                          <div className="sub-confidence-cell">
                            <span className={`sub-confidence ${c.confidence >= 70 ? 'high' : 'mid'}`}>{c.confidence}%</span>
                            {(c.confidence <= DELETABLE_CONFIDENCE || c.status !== 'ACTIVE') && (
                              <button
                                type="button"
                                className="sub-delete-button"
                                onClick={(e) => {
                                  e.stopPropagation();
                                  setHidden(c.name, true);
                                }}
                              >
                                삭제
                              </button>
                            )}
                          </div>
                        </td>
                      </tr>
                      {open === c.name && (
                        <tr className="sub-detail">
                          <td colSpan={4}>
                            <div>
                              <strong>근거</strong> {c.reasons.join(' · ')}
                            </div>
                            <div>
                              <strong>출처</strong> {[...c.sources.map((s) => SOURCE_LABEL[s]), ...(c.registration ? ['직접 등록'] : [])].join(' · ')} · 결제 {c.paymentCount}건
                              {c.lastPaidOn && ` · 마지막 결제 ${c.lastPaidOn}`}
                            </div>
                            {c.rawNames.length > 0 && (
                              <div>
                                <strong>묶인 원래 이름</strong> {c.rawNames.join(', ')}
                              </div>
                            )}
                            {c.registration && (
                              <div>
                                <strong>직접 등록</strong> {c.registration.anchor}부터 {cycleLabel(c.registration.cycle, c.registration.anchor)}
                                {c.registration.amount !== null && ` · ${money(c.registration.amount, 'KRW')}`} ·{' '}
                                <Link to="/calendar" onClick={(e) => e.stopPropagation()}>
                                  캘린더에서 수정 →
                                </Link>
                              </div>
                            )}
                            {c.status === 'ACTIVE' && (
                              <div className="sub-usage" onClick={(e) => e.stopPropagation()}>
                                <strong>이용 빈도</strong>
                                {(Object.keys(USAGE_LABEL) as Usage[]).map((u) => (
                                  <button
                                    key={u}
                                    type="button"
                                    className={`sub-usage-button${c.usage === u ? ' selected' : ''}`}
                                    aria-pressed={c.usage === u}
                                    onClick={() => saveUsage(c.name, c.usage === u ? null : u)}
                                  >
                                    {USAGE_LABEL[u]}
                                  </button>
                                ))}
                                <span className="muted">'거의 안 씀'으로 표시하면 해지 추천에 올라갑니다.</span>
                              </div>
                            )}
                            {c.category === STORE_CATEGORY && (
                              <div className="muted">
                                App Store·Google Play 대리 결제는 메일에 어떤 앱인지 적혀 있지 않아, 같은 금액·주기의 구독이 하나뿐일 때만
                                자동으로 묶습니다. 아래에서 어떤 서비스인지 직접 지정할 수 있습니다.
                              </div>
                            )}
                            {needsConfirm(c) && (
                              <form
                                className="sub-assign-form"
                                onClick={(e) => e.stopPropagation()}
                                onSubmit={(e) => {
                                  e.preventDefault();
                                  if (!assignTarget.trim()) {
                                    setAssignError('서비스 이름을 입력하거나 고르세요.');
                                    return;
                                  }
                                  saveMapping(c.name, assignAmount === '' ? null : Number(assignAmount), assignTarget);
                                }}
                              >
                                <strong>어떤 서비스인가요?</strong>
                                {c.category === STORE_CATEGORY && (
                                  <select value={assignAmount} onChange={(e) => setAssignAmount(e.target.value)}>
                                    {[...new Set(c.payments.map((p) => p.amount).filter((a): a is number => a !== null))].map(
                                      (a) => (
                                        <option key={a} value={a}>
                                          {money(a, c.currency)} 결제
                                        </option>
                                      ),
                                    )}
                                    <option value="">모든 금액</option>
                                  </select>
                                )}
                                <input
                                  list={`assign-${c.name}`}
                                  placeholder="예: iCloud, 헬스장 회원권"
                                  value={assignTarget}
                                  onChange={(e) => setAssignTarget(e.target.value)}
                                />
                                <datalist id={`assign-${c.name}`}>
                                  {candidates
                                    .filter((x) => x.known && x.name !== c.name)
                                    .map((x) => (
                                      <option key={x.name} value={x.name} />
                                    ))}
                                </datalist>
                                <button className="btn-primary" type="submit">
                                  지정
                                </button>
                                {assignError && <span className="error-text">{assignError}</span>}
                                <span className="muted sub-assign-hint">
                                  지정하면 같은 이름{c.category === STORE_CATEGORY && '·금액'}의 결제가 앞으로도 그 서비스로 묶입니다.
                                </span>
                              </form>
                            )}
                          </td>
                        </tr>
                      )}
                    </Fragment>
                  ))}
                </tbody>
              </table>
            )}
          </section>

          {result.mappings.length > 0 && (
            <section className="card sub-table-card">
              <div className="card-title">직접 지정한 결제</div>
              <ul className="sub-hidden-list">
                {result.mappings.map((m) => (
                  <li key={`${m.source}-${m.amount ?? 'all'}`}>
                    <span>
                      <strong>{m.source}</strong>
                      <span className="muted">{m.amount !== null ? ` (${money(m.amount, 'KRW')} 결제)` : ' (모든 금액)'}</span> →{' '}
                      <strong>{m.target}</strong>
                    </span>
                    <button type="button" className="btn-secondary" onClick={() => saveMapping(m.source, m.amount, '')}>
                      지정 취소
                    </button>
                  </li>
                ))}
              </ul>
            </section>
          )}

          {result.hidden.length > 0 && (
            <section className="card sub-table-card">
              <button type="button" className="sub-hidden-toggle" onClick={() => setShowHidden(!showHidden)}>
                숨긴 항목 {result.hidden.length}개 {showHidden ? '접기' : '보기'}
              </button>
              {showHidden && (
                <ul className="sub-hidden-list">
                  {result.hidden.map((c) => (
                    <li key={c.name}>
                      <span>
                        <strong>{c.name}</strong>
                        <span className="muted">
                          {' '}
                          · 신뢰도 {c.confidence}%{c.status !== 'ACTIVE' && ' · 해지'}
                        </span>
                      </span>
                      <button type="button" className="btn-secondary" onClick={() => setHidden(c.name, false)}>
                        복원
                      </button>
                    </li>
                  ))}
                </ul>
              )}
            </section>
          )}

          <section className="card sub-table-card">
            <div className="card-title">가맹점명 정규화 (전 → 후)</div>
            <p className="muted sub-desc">
              결제대행 표시·회사 형태·결제 관련 말을 지운 뒤, 별칭 사전(넷플릭스 = Netflix 등)으로 대표 이름을 찾고, 사전에 없는 이름은 문자열
              유사도로 비슷한 것끼리 묶습니다.
            </p>
            {result.normalization.length === 0 ? (
              <p className="muted">정규화할 가맹점명이 없습니다.</p>
            ) : (
              <table className="sub-table norm-table">
                <thead>
                  <tr>
                    <th>원래 이름</th>
                    <th>정규화된 이름</th>
                    <th>방법</th>
                    <th>건수</th>
                  </tr>
                </thead>
                <tbody>
                  {rows.map((r) => (
                    <tr key={r.raw} className={r.raw === r.normalized ? 'norm-same' : undefined}>
                      <td>{r.raw}</td>
                      <td>
                        <strong>{r.normalized}</strong>
                        {r.category && <span className="sub-category">{r.category}</span>}
                      </td>
                      <td>
                        <span className={`norm-method norm-${r.method}`}>
                          {r.method === 'cleaned' && r.raw === r.normalized ? '그대로' : METHOD_LABEL[r.method]}
                        </span>
                      </td>
                      <td className="muted">
                        {r.count}건 · {r.sources.map((s) => SOURCE_LABEL[s]).join('·')}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            )}
          </section>
        </>
      )}
    </div>
  );
}
