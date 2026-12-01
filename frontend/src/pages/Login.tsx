import { useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { apiPost, googleLoginAvailable, googleLoginUrl } from '../api/client';
import './Login.css';

export default function Login() {
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const failed = params.has('error');
  const [guestError, setGuestError] = useState(false);
  const [guestLoading, setGuestLoading] = useState(false);
  const googleAvailable = googleLoginAvailable();

  const startGuest = async () => {
    setGuestLoading(true);
    setGuestError(false);
    try {
      await apiPost('/api/auth/guest');
      navigate('/', { replace: true });
    } catch {
      setGuestError(true);
      setGuestLoading(false);
    }
  };

  return (
    <div className="login-page">
      <div className="login-circle login-circle-1" />
      <div className="login-circle login-circle-2" />
      <div className="login-card">
        <h1>SubGuard</h1>
        <p>
          이메일·거래내역 기반 구독 자동탐지 및
          <br />
          이상결제 관리
        </p>
        {googleAvailable && (
          <a className="google-login-button" href={googleLoginUrl()}>
            <span className="g-icon">G</span>
            Google 계정으로 로그인
          </a>
        )}
        <button className="guest-login-button" onClick={startGuest} disabled={guestLoading}>
          게스트로 시작하기
        </button>
        <div className="guest-login-hint">
          {googleAvailable
            ? 'Google 계정 없이 빈 상태에서 시작합니다.'
            : '같은 네트워크에서 IP 주소로 접속하면 Google 로그인은 쓸 수 없어 게스트로 시작합니다.'}
        </div>
        {failed && <p className="error-text login-error">로그인에 실패했습니다. 다시 시도해주세요.</p>}
        {guestError && <p className="error-text login-error">게스트 로그인에 실패했습니다. 서버 상태를 확인해주세요.</p>}
      </div>
    </div>
  );
}
