import { useEffect, useRef, useState } from 'react';
import type { FormEvent } from 'react';
import { useNavigate } from 'react-router-dom';
import { ApiError, apiStream } from '../api/client';
import './Chatbot.css';

type Message = { id: number; role: 'user' | 'assistant'; text: string; error?: boolean };

const EXAMPLES = ['SubGuard는 어떤 서비스야?', '구독을 정리하는 좋은 방법 알려줘', '이상결제는 어떤 걸 말해?'];

let nextId = 0;

export default function Chatbot() {
  const navigate = useNavigate();
  const [messages, setMessages] = useState<Message[]>([]);
  const [input, setInput] = useState('');
  const [loading, setLoading] = useState(false);
  const bottomRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    bottomRef.current?.scrollIntoView({ behavior: 'smooth', block: 'end' });
  }, [messages, loading]);

  function update(id: number, change: (m: Message) => Message) {
    setMessages((prev) => prev.map((m) => (m.id === id ? change(m) : m)));
  }

  // 질문을 말풍선으로 보여 주고, 답변 말풍선에 조각이 오는 대로 이어 붙인다
  async function ask(question: string, path: string, body: unknown) {
    if (loading) return;
    const answerId = ++nextId;
    setMessages((prev) => [
      ...prev,
      { id: ++nextId, role: 'user', text: question },
      { id: answerId, role: 'assistant', text: '' },
    ]);
    setLoading(true);
    try {
      await apiStream(path, body, (chunk) => update(answerId, (m) => ({ ...m, text: m.text + chunk })));
    } catch (e) {
      if (e instanceof ApiError && e.status === 401) {
        navigate('/login', { replace: true });
        return;
      }
      const text = e instanceof Error ? e.message : '답변을 받지 못했습니다.';
      update(answerId, (m) => ({ ...m, text: m.text ? `${m.text}\n\n${text}` : text, error: true }));
    } finally {
      setLoading(false);
    }
  }

  function send(text: string) {
    const message = text.trim();
    if (!message) return;
    setInput('');
    void ask(message, '/api/chat/stream', { message });
  }

  function onSubmit(e: FormEvent) {
    e.preventDefault();
    send(input);
  }

  const last = messages[messages.length - 1];
  const waiting = loading && last?.role === 'assistant' && last.text === '';

  return (
    <div>
      <div className="page-title">AI 챗봇</div>
      <div className="card chat-card">
        <div className="chat-log" aria-live="polite">
          {messages.length === 0 && (
            <div className="chat-empty">
              <p className="muted">구독 관리 도우미에게 무엇이든 물어보세요.</p>
              <div className="chat-examples">
                {EXAMPLES.map((example) => (
                  <button key={example} type="button" className="btn-secondary" onClick={() => send(example)}>
                    {example}
                  </button>
                ))}
              </div>
            </div>
          )}
          {messages.map((m) =>
            m.role === 'assistant' && m.text === '' ? null : (
              <div key={m.id} className={`chat-bubble chat-${m.role}${m.error ? ' chat-error' : ''}`}>
                {m.text}
              </div>
            ),
          )}
          {waiting && <div className="chat-bubble chat-assistant chat-typing">답변을 만드는 중…</div>}
          <div ref={bottomRef} />
        </div>
        <div className="chat-actions">
          <button
            type="button"
            className="btn-secondary"
            disabled={loading}
            onClick={() => void ask('최근 6개월 구독 지출 리포트 보여줘', '/api/chat/report/stream', {})}
          >
            내 구독 지출 리포트 받기
          </button>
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
