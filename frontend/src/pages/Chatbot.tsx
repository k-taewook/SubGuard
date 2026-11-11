import { useEffect, useRef, useState } from 'react';
import type { FormEvent } from 'react';
import { useNavigate } from 'react-router-dom';
import { ApiError, apiPost } from '../api/client';
import './Chatbot.css';

type Source = { type: 'guide' | 'payment'; service: string; text: string; score: number | null };

type Message = { role: 'user' | 'assistant'; text: string; error?: boolean; sources?: Source[] };

type ChatResponse = { answer: string };
type RagAnswer = { answer: string; sources: Source[] };
type IndexResult = { guides: number; payments: number };

const EXAMPLES = ['넷플릭스 해지 어떻게 해?', '지난달에 뭐 결제했어?', '앱스토어로 결제한 구독은 어디서 해지해?'];

function Sources({ sources }: { sources: Source[] }) {
  if (sources.length === 0) return <div className="chat-sources muted">찾은 자료 없음</div>;
  return (
    <details className="chat-sources">
      <summary>참고한 자료 {sources.length}개</summary>
      <ul>
        {sources.map((s, i) => (
          <li key={i}>
            <span className="chat-source-tag">{s.type === 'guide' ? '해지 안내' : '내 결제'}</span>
            {s.score != null && <span className="muted"> 유사도 {s.score.toFixed(2)}</span>}
            <div>{s.text}</div>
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
  const [loading, setLoading] = useState(false);
  const [useRag, setUseRag] = useState(true);
  const [indexStatus, setIndexStatus] = useState<string | null>(null);
  const bottomRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    bottomRef.current?.scrollIntoView({ behavior: 'smooth', block: 'end' });
  }, [messages, loading]);

  function errorText(e: unknown) {
    if (e instanceof ApiError && e.status === 401) {
      navigate('/login', { replace: true });
      return null;
    }
    return e instanceof Error ? e.message : '답변을 받지 못했습니다.';
  }

  async function send(text: string) {
    const message = text.trim();
    if (!message || loading) return;
    setMessages((prev) => [...prev, { role: 'user', text: message }]);
    setInput('');
    setLoading(true);
    try {
      if (useRag) {
        const res = await apiPost<RagAnswer>('/api/chat/rag', { message });
        setMessages((prev) => [...prev, { role: 'assistant', text: res.answer, sources: res.sources }]);
      } else {
        const res = await apiPost<ChatResponse>('/api/chat', { message });
        setMessages((prev) => [...prev, { role: 'assistant', text: res.answer }]);
      }
    } catch (e) {
      const text = errorText(e);
      if (text) setMessages((prev) => [...prev, { role: 'assistant', text, error: true }]);
    } finally {
      setLoading(false);
    }
  }

  async function index() {
    setIndexStatus('넣는 중…');
    try {
      const res = await apiPost<IndexResult>('/api/chat/index');
      setIndexStatus(`해지 안내 ${res.guides}개, 내 결제 요약 ${res.payments}개를 넣었어요.`);
    } catch (e) {
      setIndexStatus(errorText(e));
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
          <label className="chat-toggle">
            <input type="checkbox" checked={useRag} onChange={(e) => setUseRag(e.target.checked)} />
            내 자료에서 찾아 답하기 (RAG)
          </label>
          <div className="chat-index">
            {indexStatus && <span className="muted">{indexStatus}</span>}
            <button type="button" className="btn-secondary" onClick={() => void index()}>
              내 데이터 넣기
            </button>
          </div>
        </div>
        <div className="chat-log" aria-live="polite">
          {messages.length === 0 && (
            <div className="chat-empty">
              <p className="muted">처음이면 오른쪽 위 "내 데이터 넣기"를 먼저 눌러 주세요. 해지 안내와 내 결제 기록을 벡터 DB에 넣어요.</p>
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
            <div key={i} className={`chat-bubble chat-${m.role}${m.error ? ' chat-error' : ''}`}>
              {m.text}
              {m.sources && <Sources sources={m.sources} />}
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
