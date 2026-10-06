import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { apiGet } from '../api/client';
import './Overview.css';

export default function Overview() {
  const [receiptCount, setReceiptCount] = useState<number | null>(null);

  useEffect(() => {
    apiGet<unknown[]>('/api/mail/receipts')
      .then((data) => setReceiptCount(data.length))
      .catch(() => setReceiptCount(null));
  }, []);

  return (
    <div>
      <div className="page-title">대시보드</div>

      <div className="stat-row">
        <div className="card stat-card">
          <div className="stat-value">{receiptCount === null ? '—' : `${receiptCount}건`}</div>
          <div className="stat-label">수집된 영수증 메일</div>
        </div>
        <div className="card stat-card">
          <div className="stat-value">—</div>
          <div className="stat-label">이번 달 총 구독 지출 (구독 탐지 이후 집계)</div>
        </div>
        <div className="card stat-card">
          <div className="stat-value">—</div>
          <div className="stat-label">구독 개수 (구독 탐지 이후 집계)</div>
        </div>
      </div>

      <div className="card overview-next">
        <div className="card-title">시작하기</div>
        <p className="muted">
          <Link to="/mail">메일 수집</Link> 화면에서 Gmail·네이버 메일의 영수증을 가져오고, <Link to="/transactions">거래내역</Link>{' '}
          화면에서 은행·카드사 CSV를 올리면, 이후 단계에서 구독 서비스와 결제일을 자동으로 찾아냅니다.
        </p>
      </div>
    </div>
  );
}
