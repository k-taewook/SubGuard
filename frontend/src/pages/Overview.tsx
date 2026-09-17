import { useEffect, useState } from 'react';
import { apiGet } from '../api/client';

export default function Overview() {
  const [backendStatus, setBackendStatus] = useState<'checking' | 'ok' | 'error'>('checking');

  useEffect(() => {
    apiGet<{ status: string }>('/api/health')
      .then((res) => setBackendStatus(res.status === 'ok' ? 'ok' : 'error'))
      .catch(() => setBackendStatus('error'));
  }, []);

  return (
    <div>
      <h2>대시보드</h2>
      <p>이번 달 총 구독 지출, 구독 개수, 전월 대비 변화가 이 화면에 표시될 예정입니다.</p>
      <p>
        백엔드 연결 상태:{' '}
        {backendStatus === 'checking' && '확인 중...'}
        {backendStatus === 'ok' && '정상 연결됨'}
        {backendStatus === 'error' && '연결 실패 (백엔드 서버가 실행 중인지 확인하세요)'}
      </p>
    </div>
  );
}
