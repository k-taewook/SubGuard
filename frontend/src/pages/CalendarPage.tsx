// 수동 등록: 월 달력에 결제한 날·결제 예정일·직접 등록한 결제일을 보여주고, 날짜를 눌러 구독을 직접 등록·수정한다
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import type { FormEvent } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import FullCalendar from '@fullcalendar/react';
import dayGridPlugin from '@fullcalendar/daygrid';
import interactionPlugin from '@fullcalendar/interaction';
import koLocale from '@fullcalendar/core/locales/ko';
import type { DatesSetArg, EventClickArg, EventInput } from '@fullcalendar/core';
import type { DateClickArg } from '@fullcalendar/interaction';
import { ApiError, apiDelete, apiGet, apiPut } from '../api/client';
import './CalendarPage.css';

type Cycle = 'WEEKLY' | 'MONTHLY' | 'QUARTERLY' | 'YEARLY';

type Registration = { name: string; amount: number | null; cycle: Cycle; anchor: string; category: string | null };

type Candidate = {
  name: string;
  category: string | null;
  status: 'ACTIVE' | 'CANCELLING' | 'CANCELLED';
  amount: number | null;
  amountEdited: boolean; // amount가 사용자가 직접 입력(또는 직접 등록)한 금액
  currency: string | null;
  nextBillingOn: string | null;
  cycle: Cycle | null;
  payments: { date: string; amount: number | null; currency: string | null }[];
  known: boolean;
  registration: Registration | null;
};

type Result = { candidates: Candidate[] };

// paid: 실제 결제(메일·CSV), upcoming: 감지한 구독의 결제 예정, registered: 직접 등록한 결제일
type Kind = 'paid' | 'upcoming' | 'registered';

const CYCLE_LABEL: Record<Cycle, string> = { WEEKLY: '매주', MONTHLY: '매월', QUARTERLY: '3개월마다', YEARLY: '매년' };

// ai-service 서비스 사전과 같은 카테고리 이름
const CATEGORIES = ['영상', '음악', '클라우드', 'AI', '생산성', '멤버십', '도서', '통신', '배달', '쇼핑', '기타'];

type Form = {
  mode: 'new' | 'registered' | 'detected';
  previousName: string | null;
  name: string;
  amount: string;
  cycle: Cycle;
  anchor: string;
  category: string;
};

function money(amount: number | null, currency: string | null) {
  if (amount === null) return '금액 미확인';
  return currency && currency !== 'KRW' ? `${currency} ${amount.toFixed(2)}` : `${amount.toLocaleString('ko-KR')}원`;
}

function pad(n: number) {
  return String(n).padStart(2, '0');
}

function iso(y: number, m: number, d: number) {
  return `${y}-${pad(m)}-${pad(d)}`;
}

function todayIso() {
  const t = new Date();
  return iso(t.getFullYear(), t.getMonth() + 1, t.getDate());
}

// 기준일에서 k번째 결제일. 월 단위는 기준일의 '일'을 지키고 그달에 없으면 말일(1/31 → 2/28 → 3/31)
function nth(anchor: string, cycle: Cycle, k: number) {
  const [y, m, d] = anchor.split('-').map(Number);
  if (cycle === 'WEEKLY') {
    const t = new Date(y, m - 1, d + 7 * k);
    return iso(t.getFullYear(), t.getMonth() + 1, t.getDate());
  }
  const months = cycle === 'YEARLY' ? 12 * k : cycle === 'QUARTERLY' ? 3 * k : k;
  const first = new Date(y, m - 1 + months, 1);
  const last = new Date(first.getFullYear(), first.getMonth() + 1, 0).getDate();
  return iso(first.getFullYear(), first.getMonth() + 1, Math.min(d, last));
}

// [from, to) 안의 결제일(기준일 이전은 없음)
function occurrences(anchor: string, cycle: Cycle, from: string, to: string) {
  const dates: string[] = [];
  for (let k = 0; k < 600; k++) {
    const date = nth(anchor, cycle, k);
    if (date >= to) break;
    if (date >= from) dates.push(date);
  }
  return dates;
}

function daysBetween(a: string, b: string) {
  return Math.abs(Date.parse(a) - Date.parse(b)) / 86400000;
}

function dateLabel(date: string) {
  return `${Number(date.slice(5, 7))}월 ${Number(date.slice(8, 10))}일`;
}

export default function CalendarPage() {
  const navigate = useNavigate();
  const [candidates, setCandidates] = useState<Candidate[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [range, setRange] = useState<{ from: string; to: string } | null>(null);
  const [form, setForm] = useState<Form | null>(null);
  const [formError, setFormError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const nameRef = useRef<HTMLInputElement>(null);

  const load = useCallback(() => {
    apiGet<Result>('/api/subscriptions/candidates')
      .then((r) => {
        setCandidates(r.candidates);
        setError(null);
      })
      .catch((e) => {
        if (e instanceof ApiError && e.status === 401) navigate('/login', { replace: true });
        setError(e instanceof Error ? e.message : '불러오지 못했습니다.');
      });
  }, [navigate]);

  useEffect(load, [load]);

  // 창이 열릴 때 한 번만 서비스명 칸에 커서를 둔다(입력할 때마다 하면 금액 칸에서 커서가 튄다)
  const modalOpen = form !== null;
  useEffect(() => {
    if (!modalOpen) return;
    nameRef.current?.focus();
    const onKey = (e: KeyboardEvent) => e.key === 'Escape' && setForm(null);
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [modalOpen]);

  // 바깥(어두운 영역)에서 누르고 뗐을 때만 닫는다. 창 안에서 글자를 드래그하다 바깥에서 놓아도 닫히지 않게
  const pressedOnBackdrop = useRef(false);

  // 보이는 달력 범위 안의 일정: 실제 결제, 직접 등록한 결제일(실제 결제와 3일 안에 겹치면 뺌), 감지한 구독의 결제 예정
  const events = useMemo<EventInput[]>(() => {
    if (!candidates || !range) return [];
    const list: EventInput[] = [];
    const push = (c: Candidate, date: string, kind: Kind, amount: number | null, currency: string | null) =>
      list.push({
        id: `${kind}-${c.name}-${date}`,
        title: `${c.name} ${money(amount, currency)}`,
        start: date,
        allDay: true,
        classNames: [`cal-${kind}`],
        extendedProps: { name: c.name, kind },
      });
    for (const c of candidates) {
      const paid = c.payments.map((p) => p.date);
      for (const p of c.payments) {
        if (p.date < range.from || p.date >= range.to) continue;
        // 금액 없는 영수증은 직접 입력한 금액으로 보여준다(대시보드·지출 분석과 같은 규칙)
        const entered = p.amount === null && c.amountEdited;
        push(c, p.date, 'paid', entered ? c.amount : p.amount, entered ? c.currency : p.currency);
      }
      if (c.status !== 'ACTIVE') continue;
      if (c.registration) {
        for (const date of occurrences(c.registration.anchor, c.registration.cycle, range.from, range.to)) {
          if (paid.some((p) => daysBetween(p, date) <= 3)) continue;
          push(c, date, 'registered', c.amount, c.currency);
        }
      } else if (c.nextBillingOn) {
        for (const date of occurrences(c.nextBillingOn, c.cycle ?? 'MONTHLY', range.from, range.to)) {
          push(c, date, 'upcoming', c.amount, c.currency);
        }
      }
    }
    return list;
  }, [candidates, range]);

  const registered = (candidates ?? []).filter((c) => c.registration);

  const openNew = (date: string) => {
    setForm({ mode: 'new', previousName: null, name: '', amount: '', cycle: 'MONTHLY', anchor: date, category: '' });
    setFormError(null);
  };

  const openEdit = (c: Candidate, date: string) => {
    const r = c.registration;
    setForm(
      r
        ? {
            mode: 'registered',
            previousName: c.name,
            name: c.name,
            amount: r.amount === null ? '' : String(r.amount),
            cycle: r.cycle,
            anchor: r.anchor,
            category: r.category ?? '',
          }
        : {
            mode: 'detected',
            previousName: null,
            name: c.name,
            amount: c.amount === null || (c.currency && c.currency !== 'KRW') ? '' : String(c.amount),
            cycle: c.cycle ?? 'MONTHLY',
            anchor: date,
            category: c.category ?? '',
          },
    );
    setFormError(null);
  };

  const onEventClick = (arg: EventClickArg) => {
    const c = candidates?.find((x) => x.name === arg.event.extendedProps.name);
    if (c) openEdit(c, arg.event.startStr.slice(0, 10));
  };

  const save = async (e: FormEvent) => {
    e.preventDefault();
    if (!form) return;
    const amount = Number(form.amount.replace(/[,\s원]/g, ''));
    if (!form.name.trim()) return setFormError('서비스명을 입력하세요.');
    if (form.amount.trim() === '' || !Number.isFinite(amount) || amount < 0) return setFormError('금액을 0 이상의 숫자로 입력하세요.');
    if (!form.anchor) return setFormError('첫 결제일을 고르세요.');
    setSaving(true);
    try {
      await apiPut('/api/subscriptions/registration', {
        previousName: form.previousName,
        name: form.name.trim(),
        amount,
        cycle: form.cycle,
        anchor: form.anchor,
        category: form.category || null,
      });
      setForm(null);
      load();
    } catch (err) {
      if (err instanceof ApiError && err.status === 401) navigate('/login', { replace: true });
      setFormError(err instanceof Error ? err.message : '저장하지 못했습니다.');
    } finally {
      setSaving(false);
    }
  };

  const remove = async (name: string) => {
    if (!window.confirm(`'${name}' 직접 등록을 삭제할까요?\n메일·거래내역으로 찾은 결제는 그대로 남습니다.`)) return;
    try {
      await apiDelete(`/api/subscriptions/registration?name=${encodeURIComponent(name)}`);
      setForm(null);
      load();
    } catch (err) {
      if (err instanceof ApiError && err.status === 401) navigate('/login', { replace: true });
      setError(err instanceof Error ? err.message : '삭제하지 못했습니다.');
    }
  };

  return (
    <div>
      <div className="cal-title-row">
        <div className="page-title">수동 등록</div>
        <button type="button" className="btn-primary" onClick={() => openNew(todayIso())}>
          + 구독 추가
        </button>
      </div>

      {error && <div className="card error-text">{error}</div>}
      {!error && !candidates && <div className="card muted">불러오는 중...</div>}

      {candidates && (
        <>
          <div className="card cal-card">
            <ul className="cal-legend">
              <li>
                <span className="cal-dot cal-paid" /> 결제됨 (메일·CSV)
              </li>
              <li>
                <span className="cal-dot cal-upcoming" /> 결제 예정 (자동 감지)
              </li>
              <li>
                <span className="cal-dot cal-registered" /> 직접 등록
              </li>
            </ul>
            <FullCalendar
              plugins={[dayGridPlugin, interactionPlugin]}
              initialView="dayGridMonth"
              locale={koLocale}
              headerToolbar={{ left: 'prev,next today', center: 'title', right: '' }}
              height="auto"
              dayMaxEvents={3}
              events={events}
              datesSet={(arg: DatesSetArg) => setRange({ from: arg.startStr.slice(0, 10), to: arg.endStr.slice(0, 10) })}
              dateClick={(arg: DateClickArg) => openNew(arg.dateStr)}
              eventClick={onEventClick}
            />
            <p className="muted cal-hint">
              날짜를 누르면 그날을 첫 결제일로 구독을 추가하고, 일정을 누르면 수정합니다. 자동으로 찾은 구독을 고치면 입력한 금액·주기·결제일이
              우선합니다.
            </p>
          </div>

          <div className="card cal-card">
            <div className="card-title">직접 등록한 구독</div>
            {registered.length === 0 ? (
              <p className="muted">
                아직 직접 등록한 구독이 없습니다. 메일·거래내역에 없는 구독(현금·계좌이체 등)은 달력에서 날짜를 눌러 추가하세요.
              </p>
            ) : (
              <ul className="cal-registered-list">
                {registered.map((c) => (
                  <li key={c.name}>
                    <div>
                      <strong>{c.name}</strong>
                      {c.category && <span className="muted"> · {c.category}</span>}
                      <div className="muted">
                        {CYCLE_LABEL[c.registration!.cycle]} · {c.registration!.anchor}부터
                        {c.nextBillingOn && ` · 다음 결제 ${c.nextBillingOn}`}
                      </div>
                    </div>
                    <div className="cal-registered-amount">{money(c.amount, c.currency)}</div>
                    <div className="cal-registered-actions">
                      <button type="button" className="btn-secondary" onClick={() => openEdit(c, c.registration!.anchor)}>
                        수정
                      </button>
                      <button type="button" className="btn-secondary" onClick={() => remove(c.name)}>
                        삭제
                      </button>
                    </div>
                  </li>
                ))}
              </ul>
            )}
            <p className="muted cal-hint">
              등록한 구독은 <Link to="/subscriptions">구독 목록</Link>·대시보드·지출 분석에도 함께 반영됩니다(이번 달 결제 예정 포함).
            </p>
          </div>
        </>
      )}

      {form && (
        <div
          className="cal-modal-backdrop"
          onMouseDown={(e) => {
            pressedOnBackdrop.current = e.target === e.currentTarget;
          }}
          onClick={(e) => {
            if (pressedOnBackdrop.current && e.target === e.currentTarget) setForm(null);
          }}
        >
          <form className="card cal-modal" role="dialog" aria-modal="true" aria-labelledby="cal-modal-title" onSubmit={save}>
            <div className="card-title" id="cal-modal-title">
              {form.mode === 'new' ? '구독 추가' : form.mode === 'registered' ? '구독 수정' : '구독 정보 직접 입력'}
            </div>
            <p className="muted cal-modal-desc">
              {form.mode === 'new'
                ? `선택한 날짜(${dateLabel(form.anchor)})를 첫 결제일로, 정기결제 정보를 입력하세요.`
                : form.mode === 'registered'
                  ? '직접 등록한 구독입니다. 고치거나 삭제할 수 있습니다.'
                  : '메일·거래내역으로 찾은 구독입니다. 저장하면 입력한 금액·주기·결제일을 우선합니다.'}
            </p>
            <label>
              서비스명
              <input
                ref={nameRef}
                list="cal-names"
                value={form.name}
                placeholder="예: 넷플릭스, 헬스장"
                onChange={(e) => setForm({ ...form, name: e.target.value })}
              />
              <datalist id="cal-names">
                {(candidates ?? []).filter((c) => c.known).map((c) => (
                  <option key={c.name} value={c.name} />
                ))}
              </datalist>
            </label>
            <label>
              금액 (원)
              <input
                inputMode="numeric"
                value={form.amount}
                placeholder="예: 13500"
                onChange={(e) => setForm({ ...form, amount: e.target.value })}
              />
            </label>
            <div className="cal-modal-row">
              <label>
                결제 주기
                <select value={form.cycle} onChange={(e) => setForm({ ...form, cycle: e.target.value as Cycle })}>
                  {(Object.keys(CYCLE_LABEL) as Cycle[]).map((c) => (
                    <option key={c} value={c}>
                      {CYCLE_LABEL[c]}
                    </option>
                  ))}
                </select>
              </label>
              <label>
                첫 결제일
                <input type="date" value={form.anchor} onChange={(e) => setForm({ ...form, anchor: e.target.value })} />
              </label>
            </div>
            <label>
              카테고리
              <select value={form.category} onChange={(e) => setForm({ ...form, category: e.target.value })}>
                <option value="">자동 (서비스 사전 기준)</option>
                {CATEGORIES.map((c) => (
                  <option key={c} value={c}>
                    {c}
                  </option>
                ))}
              </select>
            </label>
            {formError && <div className="error-text">{formError}</div>}
            <div className="cal-modal-actions">
              {form.mode === 'registered' && form.previousName && (
                <button type="button" className="btn-secondary cal-delete" onClick={() => remove(form.previousName!)}>
                  등록 삭제
                </button>
              )}
              <button type="button" className="btn-secondary" onClick={() => setForm(null)}>
                취소
              </button>
              <button type="submit" className="btn-primary" disabled={saving}>
                {saving ? '저장 중...' : '저장'}
              </button>
            </div>
          </form>
        </div>
      )}
    </div>
  );
}
