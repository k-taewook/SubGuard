// 은행·카드사 거래내역 CSV를 업로드하고 저장된 거래내역을 표로 보여주는 화면
import { useCallback, useEffect, useRef, useState } from 'react';
import type { FormEvent } from 'react';
import { useNavigate } from 'react-router-dom';
import { ApiError, apiGet, apiUpload } from '../api/client';
import './TransactionsPage.css';

type Transaction = {
  id: number;
  paidAt: string;
  merchant: string;
  amount: number;
  source: 'EMAIL' | 'CSV';
};

type ImportResponse = {
  encoding: string;
  dateColumn: string;
  merchantColumn: string;
  amountColumn: string;
  parsed: number;
  saved: number;
  skipped: number;
};

type Status =
  | { kind: 'idle' }
  | { kind: 'loading' }
  | { kind: 'done'; result: ImportResponse }
  | { kind: 'error'; text: string };

// 서버 기본 업로드 한도(1MB)와 맞춘다
const MAX_FILE_BYTES = 1024 * 1024;

const SOURCE_LABEL: Record<Transaction['source'], string> = { CSV: 'CSV', EMAIL: '메일' };

const won = (value: number) => `${value.toLocaleString('ko-KR')}원`;

export default function TransactionsPage() {
  const navigate = useNavigate();
  const fileInput = useRef<HTMLInputElement>(null);
  const [file, setFile] = useState<File | null>(null);
  const [status, setStatus] = useState<Status>({ kind: 'idle' });
  const [transactions, setTransactions] = useState<Transaction[]>([]);
  const [listError, setListError] = useState<string | null>(null);

  const handleError = useCallback(
    (e: unknown): string => {
      if (e instanceof ApiError && e.status === 401) {
        navigate('/login', { replace: true });
      }
      return e instanceof Error ? e.message : '알 수 없는 오류가 발생했습니다.';
    },
    [navigate],
  );

  const loadTransactions = useCallback(() => {
    apiGet<Transaction[]>('/api/transactions')
      .then((data) => {
        setTransactions(data);
        setListError(null);
      })
      .catch((e) => setListError(handleError(e)));
  }, [handleError]);

  useEffect(() => {
    loadTransactions();
  }, [loadTransactions]);

  const upload = async (event: FormEvent) => {
    event.preventDefault();
    if (!file) return;
    if (file.size > MAX_FILE_BYTES) {
      setStatus({ kind: 'error', text: '1MB 이하의 CSV 파일만 올릴 수 있습니다. 조회 기간을 나눠서 내려받아 주세요.' });
      return;
    }
    setStatus({ kind: 'loading' });
    const form = new FormData();
    form.append('file', file);
    try {
      const result = await apiUpload<ImportResponse>('/api/transactions/csv', form);
      setStatus({ kind: 'done', result });
      loadTransactions();
    } catch (e) {
      setStatus({ kind: 'error', text: handleError(e) });
    } finally {
      setFile(null);
      if (fileInput.current) fileInput.current.value = '';
    }
  };

  const total = transactions.reduce((sum, t) => sum + t.amount, 0);

  return (
    <div>
      <div className="page-title">거래내역</div>

      <section className="card">
        <div className="card-title">CSV 업로드</div>
        <p className="muted tx-desc">
          은행·카드사 홈페이지나 앱에서 내려받은 거래내역 CSV를 올리세요. 엑셀(xlsx) 파일은 엑셀에서 &lsquo;다른 이름으로 저장 →
          CSV&rsquo;로 바꾼 뒤 올리면 됩니다. 인코딩(EUC-KR·UTF-8)과 열 이름은 자동으로 알아내고, 입금·취소 내역은 제외합니다.
        </p>
        <form className="tx-upload" onSubmit={upload}>
          <input
            ref={fileInput}
            type="file"
            accept=".csv,text/csv"
            onChange={(e) => setFile(e.target.files?.[0] ?? null)}
          />
          <button className="btn-primary" type="submit" disabled={!file || status.kind === 'loading'}>
            업로드
          </button>
        </form>

        {status.kind === 'loading' && <p className="muted tx-status">읽는 중...</p>}
        {status.kind === 'error' && <p className="error-text tx-status">{status.text}</p>}
        {status.kind === 'done' && (
          <div className="tx-result">
            <div className="tx-result-grid">
              <div>
                <div className="tx-result-label">인코딩</div>
                <div className="tx-result-value">{status.result.encoding}</div>
              </div>
              <div>
                <div className="tx-result-label">날짜 열</div>
                <div className="tx-result-value">{status.result.dateColumn}</div>
              </div>
              <div>
                <div className="tx-result-label">가맹점 열</div>
                <div className="tx-result-value">{status.result.merchantColumn}</div>
              </div>
              <div>
                <div className="tx-result-label">금액 열</div>
                <div className="tx-result-value">{status.result.amountColumn}</div>
              </div>
            </div>
            <p className="tx-status tx-status-ok">
              결제 {status.result.parsed}건을 읽어 새로 {status.result.saved}건 저장했습니다.
              {status.result.parsed > status.result.saved &&
                ` (이미 저장된 ${status.result.parsed - status.result.saved}건 제외)`}
              {status.result.skipped > 0 && ` 입금·취소·합계 등 ${status.result.skipped}줄은 건너뛰었습니다.`}
            </p>
          </div>
        )}
      </section>

      <section className="card tx-list">
        <div className="card-title">
          저장된 거래내역 ({transactions.length}건{transactions.length > 0 && ` · 합계 ${won(total)}`})
        </div>
        {listError && <p className="error-text">{listError}</p>}
        {!listError && transactions.length === 0 && (
          <p className="muted">아직 저장된 거래내역이 없습니다. 위에서 CSV 파일을 올려 주세요.</p>
        )}
        {transactions.length > 0 && (
          <table className="tx-table">
            <thead>
              <tr>
                <th>결제일</th>
                <th>가맹점</th>
                <th className="tx-amount">금액</th>
                <th>출처</th>
              </tr>
            </thead>
            <tbody>
              {transactions.map((t) => (
                <tr key={t.id}>
                  <td className="tx-date">{t.paidAt}</td>
                  <td>{t.merchant}</td>
                  <td className="tx-amount">{won(t.amount)}</td>
                  <td>
                    <span className="source-badge">{SOURCE_LABEL[t.source]}</span>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </section>
    </div>
  );
}
