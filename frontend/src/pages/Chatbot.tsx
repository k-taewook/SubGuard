import { useEffect, useRef, useState } from 'react';
import type { FormEvent } from 'react';
import { useNavigate } from 'react-router-dom';
import { ApiError, apiPost } from '../api/client';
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

type ChatReply = { answer: string | null; background: string | null; command: SubscriptionCommand | null };

type CardState = 'pending' | 'running' | 'done' | 'cancelled';

type Message =
  | { id: number; role: 'user' | 'assistant'; text: string; error?: boolean; note?: boolean }
  | { id: number; role: 'command'; command: SubscriptionCommand; state: CardState };

const ACTION_LABEL: Record<Action, string> = {
  ADD: '새 구독 등록',
  CHANGE_AMOUNT: '금액 변경',
  HIDE: '구독 목록에서 숨기기',
  ADVICE: '유지·해지 상담',
  QUESTION: '질문',
};

const CYCLE_LABEL: Record<Cycle, string> = { WEEKLY: '매주', MONTHLY: '매월', QUARTERLY: '3개월마다', YEARLY: '매년' };

const EXAMPLES = ['넷플릭스 9900원 매달 15일에 추가해줘', '유튜브 프리미엄 13900원으로 바꿔줘', '스포티파이 계속 쓸까?'];

let nextId = 0;

function formatAmount(amount: number, currency: string | null) {
  return currency === 'USD' ? `$${amount}` : `${amount.toLocaleString('ko-KR')}원`;
}

function CommandCard({
  command,
  state,
  onApply,
  onCancel,
}: {
  command: SubscriptionCommand;
  state: CardState;
  onApply: () => void;
  onCancel: () => void;
}) {
  const rows: [string, string][] = [['할 일', ACTION_LABEL[command.action]]];
  if (command.serviceName) rows.push(['서비스', command.serviceName]);
  if (command.amount != null) rows.push(['금액', formatAmount(command.amount, command.currency)]);
  if (command.cycle) rows.push(['주기', CYCLE_LABEL[command.cycle]]);
  if (command.billingDay) rows.push(['결제일', `${command.billingDay}일`]);
  const unsupported = command.action === 'ADD';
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
      {unsupported && <p className="muted chat-command-note">새 구독 직접 등록은 12주차 수동 등록 기능이 생기면 실행할 수 있어요.</p>}
      {state === 'pending' && (
        <div className="chat-command-actions">
          <button type="button" className="btn-primary" disabled={unsupported} onClick={onApply}>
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

export default function Chatbot() {
  const navigate = useNavigate();
  const [messages, setMessages] = useState<Message[]>([]);
  const [input, setInput] = useState('');
  const [loading, setLoading] = useState(false);
  const bottomRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    bottomRef.current?.scrollIntoView({ behavior: 'smooth', block: 'end' });
  }, [messages, loading]);

  function add(...items: Message[]) {
    setMessages((prev) => [...prev, ...items]);
  }

  function setCard(id: number, state: CardState) {
    setMessages((prev) => prev.map((m) => (m.id === id && m.role === 'command' ? { ...m, state } : m)));
  }

  function fail(e: unknown) {
    if (e instanceof ApiError && e.status === 401) {
      navigate('/login', { replace: true });
      return;
    }
    add({ id: ++nextId, role: 'assistant', text: e instanceof Error ? e.message : '답변을 받지 못했습니다.', error: true });
  }

  async function send(text: string) {
    const message = text.trim();
    if (!message || loading) return;
    setInput('');
    add({ id: ++nextId, role: 'user', text: message });
    setLoading(true);
    try {
      const reply = await apiPost<ChatReply>('/api/chat', { message });
      if (reply.command) {
        add({ id: ++nextId, role: 'command', command: reply.command, state: 'pending' });
      } else {
        if (reply.background) {
          add({ id: ++nextId, role: 'assistant', text: `먼저 판단 기준을 정리했어요 (Step-back)\n${reply.background}`, note: true });
        }
        add({ id: ++nextId, role: 'assistant', text: reply.answer ?? '' });
      }
    } catch (e) {
      fail(e);
    } finally {
      setLoading(false);
    }
  }

  async function apply(id: number, command: SubscriptionCommand) {
    setCard(id, 'running');
    try {
      const res = await apiPost<{ answer: string }>('/api/chat/command/apply', { command });
      setCard(id, 'done');
      add({ id: ++nextId, role: 'assistant', text: res.answer });
    } catch (e) {
      setCard(id, 'pending');
      fail(e);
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
        <div className="chat-log" aria-live="polite">
          {messages.length === 0 && (
            <div className="chat-empty">
              <p className="muted">질문하거나, 구독을 바꾸라고 말해 보세요. 바꾸기 전에 꼭 확인을 받아요.</p>
              <div className="chat-examples">
                {EXAMPLES.map((example) => (
                  <button key={example} type="button" className="btn-secondary" onClick={() => void send(example)}>
                    {example}
                  </button>
                ))}
              </div>
            </div>
          )}
          {messages.map((m) =>
            m.role === 'command' ? (
              <CommandCard
                key={m.id}
                command={m.command}
                state={m.state}
                onApply={() => void apply(m.id, m.command)}
                onCancel={() => setCard(m.id, 'cancelled')}
              />
            ) : (
              <div
                key={m.id}
                className={`chat-bubble chat-${m.role}${m.error ? ' chat-error' : ''}${m.note ? ' chat-note' : ''}`}
              >
                {m.text}
              </div>
            ),
          )}
          {loading && <div className="chat-bubble chat-assistant chat-typing">답변을 만드는 중…</div>}
          <div ref={bottomRef} />
        </div>
        <form className="chat-form" onSubmit={onSubmit}>
          <input
            value={input}
            onChange={(e) => setInput(e.target.value)}
            placeholder="메시지를 입력하세요"
            maxLength={1000}
            aria-label="챗봇에게 보낼 메시지"
          />
          <button type="submit" className="btn-primary" disabled={loading || !input.trim()}>
            보내기
          </button>
        </form>
      </div>
    </div>
  );
}
