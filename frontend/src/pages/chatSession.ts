// AI 챗봇 대화 상태. 다른 탭에 다녀와도 남도록 DashboardLayout이 들고 있고(새로고침·로그아웃하면 사라짐),
// 서버는 conversationId가 같은 동안 최근 대화를 기억한다
import { useState } from 'react';
import type { Dispatch, SetStateAction } from 'react';

export type Action = 'ADD' | 'CHANGE_AMOUNT' | 'HIDE' | 'ADVICE' | 'QUESTION';
export type Cycle = 'WEEKLY' | 'MONTHLY' | 'QUARTERLY' | 'YEARLY';

export type SubscriptionCommand = {
  action: Action;
  serviceName: string | null;
  amount: number | null;
  currency: string | null;
  cycle: Cycle | null;
  billingDay: number | null;
};

export type Source = { type: 'guide' | 'payment'; service: string; text: string; score: number | null };

export type CardState = 'pending' | 'running' | 'done' | 'cancelled';

export type Message =
  | { id: number; role: 'user'; text: string }
  | {
      id: number;
      role: 'assistant';
      text: string;
      streaming?: boolean;
      error?: boolean;
      blocked?: boolean;
      sources?: Source[];
      notes?: string[];
    }
  | { id: number; role: 'note'; text: string }
  | { id: number; role: 'command'; command: SubscriptionCommand; firstBillingOn: string | null; state: CardState };

export type ChatSession = {
  conversationId: string;
  messages: Message[];
  setMessages: Dispatch<SetStateAction<Message[]>>;
  busy: boolean;
  setBusy: Dispatch<SetStateAction<boolean>>;
  persona: string;
  setPersona: Dispatch<SetStateAction<string>>;
  length: number;
  setLength: Dispatch<SetStateAction<number>>;
  // 화면 대화를 비우고 새 ID로 바꾼다. 서버는 새 ID가 오면 이전 대화 기억을 지운다
  reset: () => void;
};

// crypto.randomUUID는 HTTPS·localhost에서만 있어서, 같은 네트워크에서 IP로 접속해도 되는 getRandomValues를 쓴다
function newConversationId() {
  const bytes = new Uint8Array(16);
  crypto.getRandomValues(bytes);
  return Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
}

export function useChatSession(): ChatSession {
  const [conversationId, setConversationId] = useState(newConversationId);
  const [messages, setMessages] = useState<Message[]>([]);
  const [busy, setBusy] = useState(false);
  const [persona, setPersona] = useState('PLANNER');
  const [length, setLength] = useState(400);
  const reset = () => {
    setMessages([]);
    setConversationId(newConversationId());
  };
  return { conversationId, messages, setMessages, busy, setBusy, persona, setPersona, length, setLength, reset };
}
