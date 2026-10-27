import { useCallback, useEffect, useState } from 'react';
import type { FormEvent } from 'react';
import { useNavigate } from 'react-router-dom';
import { ApiError, apiGet, apiPost } from '../api/client';
import ExtractTester from './ExtractTester';
import './MailPage.css';

type Provider = 'GMAIL' | 'NAVER';
type MailType = 'PAID' | 'SCHEDULED' | 'CANCELLED' | 'OTHER';

const MAIL_TYPE_LABEL: Record<MailType, string> = {
  PAID: '결제 완료',
  SCHEDULED: '결제 예고',
  CANCELLED: '해지',
  OTHER: '기타',
};

type Receipt = {
  id: number;
  provider: Provider;
  sender: string | null;
  subject: string | null;
  snippet: string | null;
  receivedAt: string | null;
  merchant: string | null;
  amount: number | null;
  currency: string | null;
  billedOn: string | null;
  nextBillingOn: string | null;
  mailType: MailType | null;
};

type IgnoredMail = { sender: string | null; subject: string | null; receivedAt: string | null; reason: string };

type SyncResponse = {
  provider: Provider;
  folders: number;
  scanned: number;
  fetched: number;
  saved: number;
  extracted: number;
  ignored: number;
  aiAvailable: boolean;
  ignoredMails: IgnoredMail[];
};

type Status =
  | { kind: 'idle' }
  | { kind: 'loading' }
  | { kind: 'done'; text: string; ignoredMails: IgnoredMail[] }
  | { kind: 'error'; text: string };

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

function syncMessage(res: SyncResponse) {
  const folders = res.folders > 1 ? `메일함 ${res.folders}개의 ` : '';
  const scanned = res.scanned > res.fetched ? `${folders}최근 1년 메일 ${res.scanned}건 중 ` : '';
  const text = `${scanned}영수증 후보 ${res.fetched}건 확인, 새로 ${res.saved}건 저장, ${res.extracted}건 정보 추출했습니다.`;
  const ignored = res.ignored > 0 ? ` 구독과 관련 없는 메일 ${res.ignored}건은 저장하지 않았습니다.` : '';
  return res.aiAvailable ? text + ignored : `${text} AI 서비스(8000번)가 꺼져 있어 정보 추출은 건너뛰었습니다.`;
}

function formatAmount(amount: number, currency: string | null) {
  if (currency === 'USD') return `$${amount.toFixed(2)}`;
  return `${amount.toLocaleString('ko-KR')}원`;
}

function StatusLine({ status }: { status: Status }) {
  if (status.kind === 'loading') return <p className="muted mail-status">가져오는 중...</p>;
  if (status.kind === 'done') {
    return (
      <>
        <p className="mail-status mail-status-ok">{status.text}</p>
        {status.ignoredMails.length > 0 && (
          // 영수증 후보였지만 '기타'로 분류돼 저장하지 않은 메일과 그 근거. 빠진 영수증이 있으면 여기서 확인한다
          <details className="mail-ignored">
            <summary>저장하지 않은 메일 {status.ignoredMails.length}건과 이유 보기</summary>
            <ul>
              {status.ignoredMails.map((m, i) => (
                <li key={i}>
                  <span className="mail-ignored-subject">{m.subject ?? '(제목 없음)'}</span>
                  <span className="muted">
                    {' '}
                    · {splitSender(m.sender).name} · {formatDate(m.receivedAt)} · 이유: {m.reason}
                  </span>
                </li>
              ))}
            </ul>
          </details>
        )}
      </>
    );
  }
  if (status.kind === 'error') return <p className="error-text mail-status">{status.text}</p>;
  return null;
}

type ImapSyncFormProps = {
  path: string;
  idPlaceholder: string;
  passwordPlaceholder: string;
  onSynced: () => void;
  onError: (e: unknown) => string;
};

// 아이디·애플리케이션(앱) 비밀번호로 IMAP 수집을 요청하는 폼. 비밀번호는 제출 후 바로 지운다
function ImapSyncForm({ path, idPlaceholder, passwordPlaceholder, onSynced, onError }: ImapSyncFormProps) {
  const [status, setStatus] = useState<Status>({ kind: 'idle' });
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    setStatus({ kind: 'loading' });
    try {
      const res = await apiPost<SyncResponse>(path, { username, appPassword: password });
      setStatus({ kind: 'done', text: syncMessage(res), ignoredMails: res.ignoredMails ?? [] });
      onSynced();
    } catch (e) {
      setStatus({ kind: 'error', text: onError(e) });
    } finally {
      setPassword('');
    }
  };

  return (
    <>
      <form className="imap-form" onSubmit={submit}>
        <input
          placeholder={idPlaceholder}
          value={username}
          onChange={(e) => setUsername(e.target.value)}
          autoComplete="username"
          required
        />
        <input
          type="password"
          placeholder={passwordPlaceholder}
          value={password}
          onChange={(e) => setPassword(e.target.value)}
          autoComplete="off"
          required
        />
        <button className="btn-primary" type="submit" disabled={status.kind === 'loading'}>
          가져오기
        </button>
      </form>
      <StatusLine status={status} />
    </>
  );
}

export default function MailPage() {
  const navigate = useNavigate();
  const [receipts, setReceipts] = useState<Receipt[]>([]);
  const [listError, setListError] = useState<string | null>(null);
  const [gmailStatus, setGmailStatus] = useState<Status>({ kind: 'idle' });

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
      setGmailStatus({ kind: 'done', text: syncMessage(res), ignoredMails: res.ignoredMails ?? [] });
      loadReceipts();
    } catch (e) {
      setGmailStatus({ kind: 'error', text: handleError(e) });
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
          <div className="mail-divider">또는 Gmail 앱 비밀번호로 가져오기 (게스트 시연용)</div>
          <p className="muted mail-desc">
            Google 계정 → 보안 → 2단계 인증을 켠 뒤 &lsquo;앱 비밀번호&rsquo;를 발급해 입력하세요. 비밀번호는 저장되지 않습니다.
          </p>
          <ImapSyncForm
            path="/api/mail/gmail-imap/sync"
            idPlaceholder="Gmail 주소"
            passwordPlaceholder="앱 비밀번호 (16자리)"
            onSynced={loadReceipts}
            onError={handleError}
          />
        </section>

        <section className="card">
          <div className="card-title">네이버 메일</div>
          <p className="muted mail-desc">
            네이버 메일 환경설정에서 IMAP 사용을 켜고, 네이버 보안설정에서 발급한 애플리케이션 비밀번호를 입력하세요.
            비밀번호는 저장되지 않습니다.
          </p>
          <ImapSyncForm
            path="/api/mail/naver/sync"
            idPlaceholder="네이버 아이디"
            passwordPlaceholder="애플리케이션 비밀번호"
            onSynced={loadReceipts}
            onError={handleError}
          />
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
                <th>추출 결과</th>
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
                    <td className="mail-extracted">
                      {r.mailType || r.merchant || r.amount !== null || r.billedOn ? (
                        <>
                          {r.mailType && (
                            <span className={`type-badge type-${r.mailType.toLowerCase()}`}>{MAIL_TYPE_LABEL[r.mailType]}</span>
                          )}
                          <div className="mail-extracted-merchant">{r.merchant ?? '가맹점 미확인'}</div>
                          {r.mailType === 'CANCELLED' ? (
                            // 해지 메일은 nextBillingOn에 해지일이 들어 있다
                            <div>{r.nextBillingOn ? `해지일 ${r.nextBillingOn}` : '해지일 미확인'}</div>
                          ) : r.mailType === 'SCHEDULED' ? (
                            // 예고 메일은 아직 결제가 없으므로 예정 금액·예정일로 보여준다
                            <div>
                              예정 {r.amount !== null ? formatAmount(r.amount, r.currency) : '금액 미확인'}
                              {r.nextBillingOn && ` · ${r.nextBillingOn}`}
                            </div>
                          ) : (
                            <>
                              <div>
                                {r.amount !== null ? formatAmount(r.amount, r.currency) : '금액 미확인'}
                                {r.billedOn && ` · ${r.billedOn}`}
                              </div>
                              {r.nextBillingOn && <div className="muted">다음 결제 {r.nextBillingOn}</div>}
                            </>
                          )}
                        </>
                      ) : (
                        <span className="muted">—</span>
                      )}
                    </td>
                    <td className="mail-date">{formatDate(r.receivedAt)}</td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        )}
      </section>

      <ExtractTester onError={handleError} />
    </div>
  );
}
