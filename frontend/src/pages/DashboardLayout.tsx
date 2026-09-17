import { NavLink, Outlet } from 'react-router-dom';
import './DashboardLayout.css';

const NAV_ITEMS = [
  { to: '/', label: '대시보드' },
  { to: '/subscriptions', label: '구독 목록' },
  { to: '/spending', label: '지출 분석' },
  { to: '/calendar', label: '수동 등록' },
  { to: '/chatbot', label: 'AI 챗봇' },
];

export default function DashboardLayout() {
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
              {item.label}
            </NavLink>
          ))}
        </nav>
      </aside>
      <main className="content">
        <Outlet />
      </main>
    </div>
  );
}
