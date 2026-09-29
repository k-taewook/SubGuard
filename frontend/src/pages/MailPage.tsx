import { useCallback, useEffect, useState } from 'react';
import type { FormEvent } from 'react';
import { useNavigate } from 'react-router-dom';
import { ApiError, apiGet, apiPost } from '../api/client';
import './MailPage.css';

type Provider = 'GMAIL' | 'NAVER';

type Receipt = {
  id: number;
  provider: Provider;
  sender: string | null;
  subject: string | null;
  snippet: string | null;
  receivedAt: string | null;
};

type SyncResponse = { provider: Provider; fetched: number; saved: number };

type Status = { kind: 'idle' } | { kind: 'loading' } | { kind: 'done'; text: string } | { kind: 'error'; text: string };

const PROVIDER_LABEL: Record<Provider, string> = { GMAIL: 'Gmail', NAVER: '네이버' };

function formatDate(value: string | null) {
  if (!value) return '-';
  return new Date(value).toLocaleString('ko-KR', { dateStyle: 'medium', timeStyle: 'short' });
}

function splitSender(sender: string | null): { name: string; address: string | null } {
  if (!sender) return { name: '-', address: null };
  const match = sender.match(/^\s*"?([^"<]*?)"?\s*<([^>]+)>\s*$/);
  if (!match) return { name: sender, address: null };
  return { name: match[1] || match[2], address: match[1] ? match[2] : null };
}

function StatusLine({ status }: { status: Status }) {
  if (status.kind === 'loading') return <p className="muted mail-status">가져오는 중...</p>;
  if (status.kind === 'done') return <p className="mail-status mail-status-ok">{status.text}</p>;
  if (status.kind === 'error') return <p className="error-text mail-status">{status.text}</p>;
  return null;
}

export default function MailPage() {
  const navigate = useNavigate();
  const [receipts, setReceipts] = useState<Receipt[]>([]);
  const [listError, setListError] = useState<string | null>(null);
  const [gmailStatus, setGmailStatus] = useState<Status>({ kind: 'idle' });
  const [naverStatus, setNaverStatus] = useState<Status>({ kind: 'idle' });
  const [naverId, setNaverId] = useState('');
  const [naverPassword, setNaverPassword] = useState('');

  const handleError = useCallback(
    (e: unknown): string => {
      if (e instanceof ApiError && e.status === 401) {
        navigate('/login', { replace: true });
      }
      return e instanceof Error ? e.message : '알 수 없는 오류가 발생했습니다.';
    },
    [navigate],
  );

  const loadReceipts = useCallback(() => {
    apiGet<Receipt[]>('/api/mail/receipts')
      .then((data) => {
        setReceipts(data);
        setListError(null);
      })
      .catch((e) => setListError(handleError(e)));
  }, [handleError]);

  useEffect(() => {
    loadReceipts();
  }, [loadReceipts]);

  const syncGmail = async () => {
    setGmailStatus({ kind: 'loading' });
    try {
      const res = await apiPost<SyncResponse>('/api/mail/gmail/sync');
      setGmailStatus({ kind: 'done', text: `영수증 메일 ${res.fetched}건 확인, 새로 ${res.saved}건 저장했습니다.` });
      loadReceipts();
    } catch (e) {
      setGmailStatus({ kind: 'error', text: handleError(e) });
    }
  };

  const syncNaver = async (event: FormEvent) => {
    event.preventDefault();
    setNaverStatus({ kind: 'loading' });
    try {
      const res = await apiPost<SyncResponse>('/api/mail/naver/sync', {
        username: naverId,
        appPassword: naverPassword,
      });
      setNaverStatus({ kind: 'done', text: `영수증 메일 ${res.fetched}건 확인, 새로 ${res.saved}건 저장했습니다.` });
      loadReceipts();
    } catch (e) {
      setNaverStatus({ kind: 'error', text: handleError(e) });
    } finally {
      setNaverPassword('');
    }
  };

  return (
    <div>
      <div className="page-title">메일 수집</div>

      <div className="mail-sources">
        <section className="card">
          <div className="card-title">Gmail</div>
          <p className="muted mail-desc">로그인한 Google 계정에서 최근 1년간의 영수증·결제·구독 메일을 가져옵니다.</p>
          <button className="btn-primary" onClick={syncGmail} disabled={gmailStatus.kind === 'loading'}>
            Gmail에서 가져오기
          </button>
          <StatusLine status={gmailStatus} />
        </section>

        <section className="card">
          <div className="card-title">네이버 메일</div>
          <p className="muted mail-desc">
            네이버 메일 환경설정에서 IMAP 사용을 켜고, 네이버 보안설정에서 발급한 애플리케이션 비밀번호를 입력하세요.
            비밀번호는 저장되지 않습니다.
          </p>
          <form className="naver-form" onSubmit={syncNaver}>
            <input
              placeholder="네이버 아이디"
              value={naverId}
              onChange={(e) => setNaverId(e.target.value)}
              autoComplete="username"
              required
            />
            <input
              type="password"
              placeholder="애플리케이션 비밀번호"
              value={naverPassword}
              onChange={(e) => setNaverPassword(e.target.value)}
              autoComplete="off"
              required
            />
            <button className="btn-primary" type="submit" disabled={naverStatus.kind === 'loading'}>
              가져오기
            </button>
          </form>
          <StatusLine status={naverStatus} />
        </section>
      </div>

      <section className="card mail-list">
        <div className="card-title">수집된 영수증 메일 ({receipts.length}건)</div>
        {listError && <p className="error-text">{listError}</p>}
        {!listError && receipts.length === 0 && (
          <p className="muted">아직 수집된 메일이 없습니다. 위에서 Gmail 또는 네이버 메일을 가져오세요.</p>
        )}
        {receipts.length > 0 && (
          <table className="mail-table">
            <thead>
              <tr>
                <th>출처</th>
                <th>발신자</th>
                <th>제목</th>
                <th>수신일</th>
              </tr>
            </thead>
            <tbody>
              {receipts.map((r) => {
                const sender = splitSender(r.sender);
                return (
                  <tr key={r.id}>
                    <td>
                      <span className={`provider-badge provider-${r.provider.toLowerCase()}`}>
                        {PROVIDER_LABEL[r.provider]}
                      </span>
                    </td>
                    <td className="mail-sender">
                      <div>{sender.name}</div>
                      {sender.address && <div className="mail-sender-address muted">{sender.address}</div>}
                    </td>
                    <td>
                      <div className="mail-subject">{r.subject ?? '(제목 없음)'}</div>
                      {r.snippet && <div className="mail-snippet muted">{r.snippet}</div>}
                    </td>
                    <td className="mail-date">{formatDate(r.receivedAt)}</td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        )}
      </section>
    </div>
  );
}
