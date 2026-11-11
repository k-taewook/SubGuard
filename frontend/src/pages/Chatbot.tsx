import { useEffect, useRef, useState } from 'react';
import type { FormEvent } from 'react';
import { useNavigate } from 'react-router-dom';
import { ApiError, apiGet, apiPost } from '../api/client';
import './Chatbot.css';

type Message = { role: 'user' | 'assistant'; text: string; error?: boolean };

type ChatResponse = { answer: string };

type PersonaOption = { key: string; label: string };

type CandidatesResponse = { candidates: { name: string }[] };

const EXAMPLES = ['이번 달 구독료 얼마 나갔어?', '다음 결제가 언제야?', '해지하면 좋을 구독 있어?'];

export default function Chatbot() {
  const navigate = useNavigate();
  const [messages, setMessages] = useState<Message[]>([]);
  const [input, setInput] = useState('');
  const [loading, setLoading] = useState(false);
  const [personas, setPersonas] = useState<PersonaOption[]>([]);
  const [persona, setPersona] = useState('PLANNER');
  const [services, setServices] = useState<string[]>([]);
  const [mailOpen, setMailOpen] = useState(false);
  const [mail, setMail] = useState({ serviceName: '', reason: '', language: '한국어' });
  const bottomRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    apiGet<PersonaOption[]>('/api/chat/personas').then(setPersonas).catch(() => undefined);
    // 해지 메일 서비스 이름 추천(구독 계산에 ai-service가 필요하므로 실패해도 직접 입력은 된다)
    apiGet<CandidatesResponse>('/api/subscriptions/candidates')
      .then((res) => setServices(res.candidates.map((c) => c.name)))
      .catch(() => undefined);
  }, []);

  useEffect(() => {
    bottomRef.current?.scrollIntoView({ behavior: 'smooth', block: 'end' });
  }, [messages, loading]);

  async function ask(question: string, path: string, body: unknown) {
    if (loading) return;
    setMessages((prev) => [...prev, { role: 'user', text: question }]);
    setLoading(true);
    try {
      const res = await apiPost<ChatResponse>(path, body);
      setMessages((prev) => [...prev, { role: 'assistant', text: res.answer }]);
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

  function send(text: string) {
    const message = text.trim();
    if (!message) return;
    setInput('');
    void ask(message, '/api/chat', { message, persona });
  }

  function onSubmit(e: FormEvent) {
    e.preventDefault();
    send(input);
  }

  function onMailSubmit(e: FormEvent) {
    e.preventDefault();
    const serviceName = mail.serviceName.trim();
    const reason = mail.reason.trim();
    if (!serviceName || !reason) return;
    setMailOpen(false);
    void ask(`${serviceName} 해지 요청 메일 써 줘 (${mail.language}, 이유: ${reason})`, '/api/chat/cancel-mail', {
      serviceName,
      reason,
      language: mail.language,
    });
  }

  return (
    <div>
      <div className="page-title">AI 챗봇</div>
      <div className="card chat-card">
        <div className="chat-toolbar">
          <label>
            말투
            <select value={persona} onChange={(e) => setPersona(e.target.value)} disabled={personas.length === 0}>
              {personas.map((p) => (
                <option key={p.key} value={p.key}>
                  {p.label}
                </option>
              ))}
            </select>
          </label>
          <button type="button" className="btn-secondary" onClick={() => setMailOpen((v) => !v)}>
            해지 요청 메일 쓰기
          </button>
        </div>
        {mailOpen && (
          <form className="chat-mail-form" onSubmit={onMailSubmit}>
            <input
              list="chat-services"
              value={mail.serviceName}
              onChange={(e) => setMail({ ...mail, serviceName: e.target.value })}
              placeholder="서비스 이름 (예: 넷플릭스)"
              maxLength={100}
              aria-label="해지할 서비스 이름"
            />
            <datalist id="chat-services">
              {services.map((s) => (
                <option key={s} value={s} />
              ))}
            </datalist>
            <input
              value={mail.reason}
              onChange={(e) => setMail({ ...mail, reason: e.target.value })}
              placeholder="해지 이유 (예: 요즘 거의 안 봐요)"
              maxLength={300}
              aria-label="해지 이유"
            />
            <select
              value={mail.language}
              onChange={(e) => setMail({ ...mail, language: e.target.value })}
              aria-label="메일 언어"
            >
              <option value="한국어">한국어</option>
              <option value="영어">영어</option>
            </select>
            <button
              type="submit"
              className="btn-primary"
              disabled={loading || !mail.serviceName.trim() || !mail.reason.trim()}
            >
              초안 만들기
            </button>
          </form>
        )}
        <div className="chat-log" aria-live="polite">
          {messages.length === 0 && (
            <div className="chat-empty">
              <p className="muted">내 구독 데이터를 아는 도우미에게 물어보세요. 말투는 위에서 바꿀 수 있어요.</p>
              <div className="chat-examples">
                {EXAMPLES.map((example) => (
                  <button key={example} type="button" className="btn-secondary" onClick={() => send(example)}>
                    {example}
                  </button>
                ))}
              </div>
            </div>
          )}
          {messages.map((m, i) => (
            <div key={i} className={`chat-bubble chat-${m.role}${m.error ? ' chat-error' : ''}`}>
              {m.text}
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
