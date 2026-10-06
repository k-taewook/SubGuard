import { BrowserRouter, Routes, Route } from 'react-router-dom';
import Login from './pages/Login';
import DashboardLayout from './pages/DashboardLayout';
import Overview from './pages/Overview';
import MailPage from './pages/MailPage';
import TransactionsPage from './pages/TransactionsPage';
import Subscriptions from './pages/Subscriptions';
import Spending from './pages/Spending';
import CalendarPage from './pages/CalendarPage';
import Chatbot from './pages/Chatbot';

function App() {
  return (
    <BrowserRouter>
      <Routes>
        <Route path="/login" element={<Login />} />
        <Route path="/" element={<DashboardLayout />}>
          <Route index element={<Overview />} />
          <Route path="mail" element={<MailPage />} />
          <Route path="transactions" element={<TransactionsPage />} />
          <Route path="subscriptions" element={<Subscriptions />} />
          <Route path="spending" element={<Spending />} />
          <Route path="calendar" element={<CalendarPage />} />
          <Route path="chatbot" element={<Chatbot />} />
        </Route>
      </Routes>
    </BrowserRouter>
  );
}

export default App;
