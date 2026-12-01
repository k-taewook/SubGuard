import { useEffect, useState } from 'react';
import { NavLink, Outlet, useNavigate } from 'react-router-dom';
import { ApiError, apiGet, apiPost } from '../api/client';
import { useChatSession } from './chatSession';
import './DashboardLayout.css';

const NAV_ITEMS = [
  { to: '/', label: '대시보드' },
  { to: '/mail', label: '메일 수집' },
  { to: '/transactions', label: '거래내역' },
  { to: '/subscriptions', label: '구독 목록' },
  { to: '/spending', label: '지출 분석' },
  { to: '/calendar', label: '캘린더' },
  { to: '/chatbot', label: 'AI 챗봇' },
];

type Me = { email: string; name: string | null; guest: boolean };

export default function DashboardLayout() {
  const navigate = useNavigate();
  const [me, setMe] = useState<Me | null>(null);
  const [error, setError] = useState<string | null>(null);
  // AI 챗봇 대화는 여기서 들고 있어서 다른 탭에 다녀와도 남는다
  const chat = useChatSession();

  useEffect(() => {
    apiGet<Me>('/api/auth/me')
      .then(setMe)
      .catch((e) => {
        if (e instanceof ApiError && e.status === 401) {
          navigate('/login', { replace: true });
        } else {
          setError('백엔드 서버에 연결할 수 없습니다. 서버가 실행 중인지 확인하세요.');
        }
      });
  }, [navigate]);

  const logout = async () => {
    await apiPost('/api/auth/logout').catch(() => undefined);
    navigate('/login', { replace: true });
  };

  if (error) {
    return <div className="layout-message error-text">{error}</div>;
  }
  if (!me) {
    return <div className="layout-message muted">불러오는 중...</div>;
  }

  return (
    <div className="layout">
      <aside className="sidebar">
        <div className="sidebar-title">SubGuard</div>
        <nav>
          {NAV_ITEMS.map((item) => (
            <NavLink
              key={item.to}
              to={item.to}
              end={item.to === '/'}
              className={({ isActive }) => (isActive ? 'nav-item active' : 'nav-item')}
            >
              <span className="nav-dot" />
              {item.label}
            </NavLink>
          ))}
        </nav>
        <div className="sidebar-user">
          <div className="sidebar-user-name">{me.name ?? me.email}</div>
          <div className="sidebar-user-email">{me.guest ? '시연용 게스트 계정' : me.email}</div>
          <button className="logout-button" onClick={logout}>
            로그아웃
          </button>
        </div>
      </aside>
      <main className="content">
        <Outlet context={chat} />
      </main>
    </div>
  );
}
