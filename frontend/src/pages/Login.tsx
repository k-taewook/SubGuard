import { useSearchParams } from 'react-router-dom';
import { googleLoginUrl } from '../api/client';
import './Login.css';

export default function Login() {
  const [params] = useSearchParams();
  const failed = params.has('error');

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
        <a className="google-login-button" href={googleLoginUrl()}>
          <span className="g-icon">G</span>
          Google 계정으로 로그인
        </a>
        {failed && <p className="error-text login-error">로그인에 실패했습니다. 다시 시도해주세요.</p>}
      </div>
    </div>
  );
}
