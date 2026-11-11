// 서비스 이름 맞히기(Spring AI 수업 6주차 기법: 임베딩 벡터의 pgvector 코사인 거리로 가장 가까운 서비스 찾기)
import { useState } from 'react';
import type { FormEvent } from 'react';
import { useNavigate } from 'react-router-dom';
import { ApiError, apiGet, apiPost } from '../api/client';

type Nearest = { name: string; category: string | null; alias: string; subscription: boolean; distance: number };

type MatchResult = {
  input: string;
  matched: string | null;
  category: string | null;
  subscription: boolean | null;
  distance: number | null;
  nearest: Nearest[];
};

// backend ServiceMatcher.MATCH_MAX_DISTANCE와 같은 값(막대에 기준선을 그리는 데만 쓴다)
const MATCH_MAX_DISTANCE = 0.4;

function verdict(r: MatchResult) {
  if (!r.matched) return '사전에서 비슷한 서비스를 찾지 못했어요.';
  if (r.subscription === false) return `${r.matched}(으)로 보여요. 구독 서비스가 아니에요.`;
  return `${r.matched}${r.category ? ` (${r.category})` : ''}(으)로 보여요.`;
}

function ResultView({ result }: { result: MatchResult }) {
  return (
    <div className="match-result">
      <div className={result.matched ? 'match-verdict' : 'match-verdict muted'}>
        "{result.input}" → {verdict(result)}
      </div>
      <ul className="match-nearest">
        {result.nearest.map((n) => (
          <li key={n.name}>
            <span className="match-name">
              {n.name}
              <span className="muted"> ({n.alias})</span>
            </span>
            <span className="match-bar" aria-hidden="true">
              <span style={{ width: `${Math.min(100, n.distance * 100)}%` }} />
              <i style={{ left: `${MATCH_MAX_DISTANCE * 100}%` }} />
            </span>
            <span className="match-distance">{n.distance.toFixed(3)}</span>
          </li>
        ))}
      </ul>
    </div>
  );
}

export default function ServiceMatchPanel() {
  const navigate = useNavigate();
  const [text, setText] = useState('');
  const [result, setResult] = useState<MatchResult | null>(null);
  const [category, setCategory] = useState('');
  const [unknown, setUnknown] = useState<MatchResult[] | null>(null);
  const [message, setMessage] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function run<T>(work: () => Promise<T>): Promise<T | undefined> {
    setBusy(true);
    setMessage(null);
    try {
      return await work();
    } catch (e) {
      if (e instanceof ApiError && e.status === 401) {
        navigate('/login', { replace: true });
        return undefined;
      }
      setMessage(e instanceof Error ? e.message : '요청에 실패했습니다.');
      return undefined;
    } finally {
      setBusy(false);
    }
  }

  async function onMatch(e: FormEvent) {
    e.preventDefault();
    const input = text.trim();
    if (!input) return;
    const res = await run(() => apiPost<MatchResult>('/api/match', { text: input }));
    if (res) setResult(res);
  }

  async function addMine() {
    if (!result) return;
    const res = await run(() =>
      apiPost<{ message: string }>('/api/match/catalog', { name: result.input, category: category.trim() || null }),
    );
    if (res) setMessage(res.message);
  }

  async function loadUnknown() {
    const res = await run(() => apiGet<MatchResult[]>('/api/match/unknown'));
    if (res) setUnknown(res);
  }

  return (
    <div className="card match-card">
      <div className="card-title">서비스 이름 맞히기</div>
      <p className="muted match-desc">
        "넷플", "유튭 프리미엄"처럼 줄여 쓴 이름이나 카드 가맹점명을 넣으면 벡터 거리로 가장 가까운 서비스를 찾아요. 거리가 0.4
        이하면 같은 서비스로 봐요.
      </p>
      <form className="match-form" onSubmit={onMatch}>
        <input
          value={text}
          onChange={(e) => setText(e.target.value)}
          placeholder="예: 넷플, 스타벅스 강남점, NETFLIX.COM"
          maxLength={100}
          aria-label="맞혀 볼 서비스 이름"
        />
        <button type="submit" className="btn-primary" disabled={busy || !text.trim()}>
          맞히기
        </button>
        <button type="button" className="btn-secondary" disabled={busy} onClick={() => void loadUnknown()}>
          미확인 결제 추천
        </button>
      </form>
      {result && <ResultView result={result} />}
      {result && !result.matched && (
        <div className="match-add">
          <input
            value={category}
            onChange={(e) => setCategory(e.target.value)}
            placeholder="카테고리 (예: 운동)"
            maxLength={30}
            aria-label="추가할 서비스 카테고리"
          />
          <button type="button" className="btn-secondary" disabled={busy} onClick={() => void addMine()}>
            "{result.input}"을(를) 내 서비스로 추가
          </button>
        </div>
      )}
      {unknown && (
        <div className="match-unknown">
          {unknown.length === 0 ? (
            <p className="muted">구독 목록에 사전에 없는 이름이 없어요.</p>
          ) : (
            unknown.map((r) => <ResultView key={r.input} result={r} />)
          )}
        </div>
      )}
      {message && <p className="match-message">{message}</p>}
    </div>
  );
}
