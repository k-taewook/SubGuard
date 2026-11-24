// AI 챗봇: 내 구독 데이터와 벡터 DB 자료로 답하고(RAG), 구독 등록·금액 변경·숨김은 확인 카드를 거쳐 실행한다.
// 말투·답변 길이 선택, 지출 리포트, 해지 요청 메일도 여기서 쓴다(Spring AI 수업 1~5·7주차를 합친 13주차 화면)
import { useEffect, useRef, useState } from 'react';
import type { FormEvent } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { ApiError, apiEvents, apiGet, apiPost } from '../api/client';
import './Chatbot.css';

type Action = 'ADD' | 'CHANGE_AMOUNT' | 'HIDE' | 'ADVICE' | 'QUESTION';
type Cycle = 'WEEKLY' | 'MONTHLY' | 'QUARTERLY' | 'YEARLY';

type SubscriptionCommand = {
  action: Action;
  serviceName: string | null;
  amount: number | null;
  currency: string | null;
  cycle: Cycle | null;
  billingDay: number | null;
};

type Source = { type: 'guide' | 'payment'; service: string; text: string; score: number | null };

// 답변보다 먼저 오는 정보: 어떤 종류의 답인지, 확인 카드, 참고 자료, 가린 민감 정보
type Meta = {
  kind: 'blocked' | 'command' | 'advice' | 'answer';
  command: SubscriptionCommand | null;
  firstBillingOn: string | null;
  background: string | null;
  sources: Source[];
  referencesAvailable: boolean;
  dataAvailable: boolean;
  masked: Record<string, number>;
};

type CardState = 'pending' | 'running' | 'done' | 'cancelled';

type Message =
  | { id: number; role: 'user'; text: string }
  | {
      id: number;
      role: 'assistant';
      text: string;
      streaming?: boolean;
      error?: boolean;
      blocked?: boolean;
      sources?: Source[];
      notes?: string[];
    }
  | { id: number; role: 'note'; text: string }
  | { id: number; role: 'command'; command: SubscriptionCommand; firstBillingOn: string | null; state: CardState };

type PersonaOption = { key: string; label: string };

const ACTION_LABEL: Record<Action, string> = {
  ADD: '새 구독 등록',
  CHANGE_AMOUNT: '금액 변경',
  HIDE: '구독 목록에서 숨기기',
  ADVICE: '유지·해지 상담',
  QUESTION: '질문',
};

const CYCLE_LABEL: Record<Cycle, string> = { WEEKLY: '매주', MONTHLY: '매월', QUARTERLY: '3개월마다', YEARLY: '매년' };

const LENGTHS = [
  { label: '짧게', value: 150 },
  { label: '보통', value: 400 },
  { label: '자세히', value: 1000 },
];

const EXAMPLES = [
  '이번 달 구독료 얼마 나갔어?',
  '넷플릭스 해지는 어떻게 해?',
  '넷플릭스 13500원 매달 15일에 추가해줘',
  '스포티파이 계속 쓸까?',
];

let nextId = 0;

function formatAmount(amount: number, currency: string | null) {
  return currency === 'USD' ? `$${amount}` : `${amount.toLocaleString('ko-KR')}원`;
}

// 지시해도 모델이 가끔 마크다운 굵은 글씨(**)를 써서, 채팅 화면에서는 기호만 지운다
function plain(text: string) {
  return text.replace(/\*\*/g, '');
}

function maskedNote(masked: Record<string, number>) {
  const parts = Object.entries(masked).map(([label, count]) => `${label} ${count}개`);
  return parts.length === 0 ? null : `🔒 ${parts.join(', ')}를 가리고 AI에 보냈어요.`;
}

function CommandCard({
  command,
  firstBillingOn,
  state,
  onApply,
  onCancel,
}: {
  command: SubscriptionCommand;
  firstBillingOn: string | null;
  state: CardState;
  onApply: () => void;
  onCancel: () => void;
}) {
  const rows: [string, string][] = [['할 일', ACTION_LABEL[command.action]]];
  if (command.serviceName) rows.push(['서비스', command.serviceName]);
  if (command.amount != null) rows.push(['금액', formatAmount(command.amount, command.currency)]);
  if (command.action === 'ADD') rows.push(['주기', CYCLE_LABEL[command.cycle ?? 'MONTHLY']]);
  if (command.action === 'ADD' && firstBillingOn) rows.push(['첫 결제일', firstBillingOn]);
  return (
    <div className="chat-command">
      <div className="chat-command-title">이렇게 이해했어요</div>
      <dl>
        {rows.map(([k, v]) => (
          <div key={k}>
            <dt>{k}</dt>
            <dd>{v}</dd>
          </div>
        ))}
      </dl>
      {command.action === 'ADD' && (
        <p className="muted chat-command-note">이미 있는 구독이면 입력한 금액·주기·결제일로 바뀌어요(캘린더 직접 등록과 같아요).</p>
      )}
      {state === 'pending' && (
        <div className="chat-command-actions">
          <button type="button" className="btn-primary" onClick={onApply}>
            실행
          </button>
          <button type="button" className="btn-secondary" onClick={onCancel}>
            취소
          </button>
        </div>
      )}
      {state === 'running' && <p className="muted chat-command-note">실행하는 중…</p>}
      {state === 'cancelled' && <p className="muted chat-command-note">취소했어요.</p>}
    </div>
  );
}

function Sources({ sources }: { sources: Source[] }) {
  return (
    <details className="chat-sources">
      <summary>참고한 자료 {sources.length}개</summary>
      <ul>
        {sources.map((s, i) => (
          <li key={i}>
            <span className="chat-source-tag">{s.type === 'guide' ? '해지 안내' : '내 결제'}</span>
            {s.text}
            {s.score != null && <span className="muted"> · 유사도 {s.score.toFixed(2)}</span>}
          </li>
        ))}
      </ul>
    </details>
  );
}

export default function Chatbot() {
  const navigate = useNavigate();
  const [messages, setMessages] = useState<Message[]>([]);
  const [input, setInput] = useState('');
  const [busy, setBusy] = useState(false);
  const [personas, setPersonas] = useState<PersonaOption[]>([]);
  const [persona, setPersona] = useState('PLANNER');
  const [length, setLength] = useState(400);
  const [services, setServices] = useState<string[]>([]);
  const [mailOpen, setMailOpen] = useState(false);
  const [mail, setMail] = useState({ serviceName: '', reason: '', language: '한국어' });
  const bottomRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    apiGet<PersonaOption[]>('/api/chat/personas').then(setPersonas).catch(() => undefined);
    // 해지 메일 서비스 이름 추천(구독 계산에 ai-service가 필요하므로 실패해도 직접 입력은 된다)
    apiGet<{ candidates: { name: string }[] }>('/api/subscriptions/candidates')
      .then((res) => setServices(res.candidates.map((c) => c.name)))
      .catch(() => undefined);
  }, []);

  useEffect(() => {
    bottomRef.current?.scrollIntoView({ behavior: 'smooth', block: 'end' });
  }, [messages]);

  const add = (...items: Message[]) => setMessages((prev) => [...prev, ...items]);

  const update = (id: number, change: (m: Message) => Message) =>
    setMessages((prev) => prev.map((m) => (m.id === id ? change(m) : m)));

  const appendText = (id: number, text: string) =>
    update(id, (m) => (m.role === 'assistant' ? { ...m, text: m.text + text } : m));

  function fail(e: unknown, id?: number) {
    if (e instanceof ApiError && e.status === 401) {
      navigate('/login', { replace: true });
      return;
    }
    const text = e instanceof Error ? e.message : '답변을 받지 못했습니다.';
    if (id !== undefined) {
      update(id, (m) => (m.role === 'assistant' ? { ...m, text: m.text || text, error: !m.text, streaming: false } : m));
    } else {
      add({ id: ++nextId, role: 'assistant', text, error: true });
    }
  }

  // 질문을 보내고 meta → 답변 조각 순서로 받는다
  async function send(text: string) {
    const message = text.trim();
    if (!message || busy) return;
    setInput('');
    add({ id: ++nextId, role: 'user', text: message });
    setBusy(true);
    let answerId: number | undefined;
    try {
      await apiEvents('/api/chat/stream', { message, persona, maxCharLength: length }, (event, data) => {
        if (event === 'meta') {
          const meta = data as Meta;
          const notes: string[] = [];
          const masked = maskedNote(meta.masked);
          if (masked) notes.push(masked);
          if (!meta.dataAvailable) notes.push('내 구독 데이터를 읽지 못했어요(ai-service 꺼짐).');
          if (meta.kind === 'answer' && !meta.referencesAvailable) notes.push('참고 자료 검색을 못 했어요(pgvector·Ollama 꺼짐).');
          if (meta.kind === 'command' && meta.command) {
            if (masked) add({ id: ++nextId, role: 'note', text: masked });
            add({ id: ++nextId, role: 'command', command: meta.command, firstBillingOn: meta.firstBillingOn, state: 'pending' });
            return;
          }
          if (meta.kind === 'advice' && meta.background) {
            add({ id: ++nextId, role: 'note', text: `먼저 판단 기준을 정리했어요 (Step-back)\n${meta.background}` });
          }
          answerId = ++nextId;
          add({
            id: answerId,
            role: 'assistant',
            text: '',
            streaming: true,
            blocked: meta.kind === 'blocked',
            sources: meta.kind === 'answer' && meta.sources.length > 0 ? meta.sources : undefined,
            notes,
          });
        } else if (answerId !== undefined) {
          appendText(answerId, (data as { text: string }).text);
        }
      });
      if (answerId !== undefined) update(answerId, (m) => (m.role === 'assistant' ? { ...m, streaming: false } : m));
    } catch (e) {
      fail(e, answerId);
    } finally {
      setBusy(false);
    }
  }

  async function apply(id: number, command: SubscriptionCommand) {
    update(id, (m) => (m.role === 'command' ? { ...m, state: 'running' } : m));
    try {
      const res = await apiPost<{ answer: string }>('/api/chat/command/apply', { command });
      update(id, (m) => (m.role === 'command' ? { ...m, state: 'done' } : m));
      add({ id: ++nextId, role: 'assistant', text: res.answer });
    } catch (e) {
      update(id, (m) => (m.role === 'command' ? { ...m, state: 'pending' } : m));
      fail(e);
    }
  }

  // 최근 6개월 지출 리포트를 실시간으로 받는다
  async function report() {
    if (busy) return;
    add({ id: ++nextId, role: 'user', text: '내 구독 지출 리포트 받기' });
    const id = ++nextId;
    add({ id, role: 'assistant', text: '', streaming: true });
    setBusy(true);
    try {
      await apiEvents('/api/chat/report/stream', {}, (_, data) => appendText(id, (data as { text: string }).text));
      update(id, (m) => (m.role === 'assistant' ? { ...m, streaming: false } : m));
    } catch (e) {
      fail(e, id);
    } finally {
      setBusy(false);
    }
  }

  async function writeMail(e: FormEvent) {
    e.preventDefault();
    if (busy || !mail.serviceName.trim() || !mail.reason.trim()) return;
    add({ id: ++nextId, role: 'user', text: `${mail.serviceName} 해지 요청 메일 써 줘 (${mail.language}) · 이유: ${mail.reason}` });
    setBusy(true);
    try {
      const res = await apiPost<{ answer: string }>('/api/chat/cancel-mail', mail);
      add({ id: ++nextId, role: 'assistant', text: res.answer });
      setMailOpen(false);
    } catch (err) {
      fail(err);
    } finally {
      setBusy(false);
    }
  }

  function onSubmit(e: FormEvent) {
    e.preventDefault();
    void send(input);
  }

  return (
    <div>
      <div className="page-title">AI 챗봇</div>
      <div className="card chat-card">
        <div className="chat-toolbar">
          <label>
            말투
            <select value={persona} onChange={(e) => setPersona(e.target.value)}>
              {(personas.length ? personas : [{ key: 'PLANNER', label: '깐깐한 재무설계사' }]).map((p) => (
                <option key={p.key} value={p.key}>
                  {p.label}
                </option>
              ))}
            </select>
          </label>
          <label>
            답변 길이
            <select value={length} onChange={(e) => setLength(Number(e.target.value))}>
              {LENGTHS.map((l) => (
                <option key={l.value} value={l.value}>
                  {l.label}
                </option>
              ))}
            </select>
          </label>
          <div className="chat-toolbar-actions">
            <button type="button" className="btn-secondary" disabled={busy} onClick={() => void report()}>
              지출 리포트 받기
            </button>
            <button type="button" className="btn-secondary" onClick={() => setMailOpen(!mailOpen)}>
              해지 요청 메일 쓰기
            </button>
          </div>
        </div>

        {mailOpen && (
          <form className="chat-mail" onSubmit={writeMail}>
            <input
              list="chat-services"
              placeholder="서비스 이름"
              value={mail.serviceName}
              onChange={(e) => setMail({ ...mail, serviceName: e.target.value })}
            />
            <datalist id="chat-services">
              {services.map((s) => (
                <option key={s} value={s} />
              ))}
            </datalist>
            <input
              placeholder="해지 이유 (예: 거의 안 써서)"
              value={mail.reason}
              maxLength={300}
              onChange={(e) => setMail({ ...mail, reason: e.target.value })}
            />
            <select value={mail.language} onChange={(e) => setMail({ ...mail, language: e.target.value })}>
              <option>한국어</option>
              <option>영어</option>
            </select>
            <button type="submit" className="btn-primary" disabled={busy || !mail.serviceName.trim() || !mail.reason.trim()}>
              쓰기
            </button>
          </form>
        )}

        <div className="chat-log" aria-live="polite">
          {messages.length === 0 && (
            <div className="chat-empty">
              <p className="muted">
                내 구독 데이터와 해지 안내 자료로 답해요. 구독 등록·금액 변경·숨기기는 바꾸기 전에 꼭 확인을 받아요.
                <br />
                카드번호·계좌번호 같은 숫자는 AI에 보내기 전에 가려요.
              </p>
              <div className="chat-examples">
                {EXAMPLES.map((example) => (
                  <button key={example} type="button" className="btn-secondary" onClick={() => void send(example)}>
                    {example}
                  </button>
                ))}
              </div>
            </div>
          )}
          {messages.map((m) => {
            if (m.role === 'command') {
              return (
                <CommandCard
                  key={m.id}
                  command={m.command}
                  firstBillingOn={m.firstBillingOn}
                  state={m.state}
                  onApply={() => void apply(m.id, m.command)}
                  onCancel={() => update(m.id, (x) => (x.role === 'command' ? { ...x, state: 'cancelled' } : x))}
                />
              );
            }
            if (m.role === 'note') {
              return (
                <div key={m.id} className="chat-bubble chat-assistant chat-note">
                  {plain(m.text)}
                </div>
              );
            }
            if (m.role === 'user') {
              return (
                <div key={m.id} className="chat-bubble chat-user">
                  {m.text}
                </div>
              );
            }
            return (
              <div key={m.id} className="chat-answer">
                {m.notes?.map((n) => (
                  <div key={n} className="chat-meta-note">
                    {n}
                  </div>
                ))}
                <div
                  className={`chat-bubble chat-assistant${m.error ? ' chat-error' : ''}${m.blocked ? ' chat-blocked' : ''}`}
                >
                  {plain(m.text) || (m.streaming ? '답변을 만드는 중…' : '')}
                </div>
                {m.sources && <Sources sources={m.sources} />}
              </div>
            );
          })}
          <div ref={bottomRef} />
        </div>
        <form className="chat-form" onSubmit={onSubmit}>
          <input
            value={input}
            onChange={(e) => setInput(e.target.value)}
            placeholder="예: 이번 달 구독료 얼마야? / 왓챠 목록에서 지워줘"
            maxLength={1000}
            aria-label="챗봇에게 보낼 메시지"
          />
          <button type="submit" className="btn-primary" disabled={busy || !input.trim()}>
            보내기
          </button>
        </form>
        <p className="muted chat-footnote">
          답변은 AI(Groq)가 만들어 틀릴 수 있어요. 숫자는 <Link to="/">대시보드</Link>·<Link to="/spending">지출 분석</Link>에서 확인하세요.
        </p>
      </div>
    </div>
  );
}
