import { googleLoginUrl } from '../api/client';
import './Login.css';

export default function Login() {
  return (
    <div className="login-page">
      <div className="login-card">
        <h1>SubGuard</h1>
        <p>이메일·거래내역 기반 구독 자동탐지 및 이상결제 관리</p>
        <a className="google-login-button" href={googleLoginUrl()}>
          Google 계정으로 로그인
        </a>
      </div>
    </div>
  );
}
