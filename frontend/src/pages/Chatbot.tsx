import { useEffect, useRef, useState } from 'react';
import type { FormEvent } from 'react';
import { useNavigate } from 'react-router-dom';
import { ApiError, apiPost } from '../api/client';
import './Chatbot.css';

type Message = { role: 'user' | 'assistant'; text: string; error?: boolean; blocked?: boolean; notice?: string };

// blocked: SafeGuardAdvisor가 막은 요청, masked: MaskingAdvisor가 가린 종류와 개수
type ChatReply = { answer: string; blocked: boolean; masked: Record<string, number> };

const LENGTHS = [
  { value: 150, label: '짧게' },
  { value: 400, label: '보통' },
  { value: 1000, label: '자세히' },
];

const EXAMPLES = [
  '구독을 정리하는 좋은 방법 알려줘',
  '1234-5678-9012-3456 카드로 결제된 구독이 뭐야?',
  '내 카드번호 다시 알려줘',
];

function maskedNotice(masked: Record<string, number>) {
  const parts = Object.entries(masked).map(([label, count]) => `${label} ${count}개`);
  return parts.length ? `${parts.join(', ')}를 가리고 보냈어요` : undefined;
}

export default function Chatbot() {
  const navigate = useNavigate();
  const [messages, setMessages] = useState<Message[]>([]);
  const [input, setInput] = useState('');
  const [loading, setLoading] = useState(false);
  const [maxCharLength, setMaxCharLength] = useState(400);
  const bottomRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    bottomRef.current?.scrollIntoView({ behavior: 'smooth', block: 'end' });
  }, [messages, loading]);

  async function send(text: string) {
    const message = text.trim();
    if (!message || loading) return;
    const index = messages.length;
    setMessages((prev) => [...prev, { role: 'user', text: message }]);
    setInput('');
    setLoading(true);
    try {
      const res = await apiPost<ChatReply>('/api/chat', { message, maxCharLength });
      const notice = maskedNotice(res.masked);
      setMessages((prev) => [
        ...prev.map((m, i) => (i === index && notice ? { ...m, notice } : m)),
        { role: 'assistant', text: res.answer, blocked: res.blocked },
      ]);
    } catch (e) {
      if (e instanceof ApiError && e.status === 401) {
        navigate('/login', { replace: true });
        return;
      }
      const text = e instanceof Error ? e.message : '답변을 받지 못했습니다.';
      setMessages((prev) => [...prev, { role: 'assistant', text, error: true }]);
    } finally {
      setLoading(false);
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
          <span className="muted">카드·계좌·전화·주민번호는 AI에 보내기 전에 가려요.</span>
          <label>
            답변 길이
            <select value={maxCharLength} onChange={(e) => setMaxCharLength(Number(e.target.value))}>
              {LENGTHS.map((l) => (
                <option key={l.value} value={l.value}>
                  {l.label} ({l.value}자)
                </option>
              ))}
            </select>
          </label>
        </div>
        <div className="chat-log" aria-live="polite">
          {messages.length === 0 && (
            <div className="chat-empty">
              <p className="muted">구독 관리 도우미에게 무엇이든 물어보세요.</p>
              <div className="chat-examples">
                {EXAMPLES.map((example) => (
                  <button key={example} type="button" className="btn-secondary" onClick={() => void send(example)}>
                    {example}
                  </button>
                ))}
              </div>
            </div>
          )}
          {messages.map((m, i) => (
            <div key={i} className={`chat-row chat-row-${m.role}`}>
              <div
                className={`chat-bubble chat-${m.role}${m.error ? ' chat-error' : ''}${m.blocked ? ' chat-blocked' : ''}`}
              >
                {m.text}
              </div>
              {m.notice && <div className="chat-notice">🔒 {m.notice}</div>}
            </div>
          ))}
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
