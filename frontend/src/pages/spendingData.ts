// 지출 분석·대시보드가 함께 쓰는 월별 구독 지출 타입과 카테고리 색
export type MonthTotal = {
  month: string; // YYYY-MM
  total: number;
  remaining: number; // 이번 달이면 total 안의 남은 결제 예정 금액
  current: boolean;
  byCategory: Record<string, number>;
};

// 카테고리마다 색을 고정한다(순위가 바뀌어도 같은 카테고리는 같은 색). 순서는 쌓는 순서이자 색약 구분을 검증한 순서
export const CATEGORY_COLORS: [string, string][] = [
  ['영상', '#2a78d6'],
  ['음악', '#eb6834'],
  ['클라우드', '#1baf7a'],
  ['AI', '#eda100'],
  ['생산성', '#e87ba4'],
  ['멤버십', '#008300'],
  ['도서', '#6250d6'],
  ['통신', '#e34948'],
];

// 위 8개에 없는 카테고리(배달·쇼핑·앱마켓·기타 등)를 묶는 이름과 색
export const OTHER = '그 외';
export const OTHER_COLOR = '#898781';

const COLOR = new Map(CATEGORY_COLORS);

export function groupOf(category: string) {
  return COLOR.has(category) ? category : OTHER;
}

export function colorOf(group: string) {
  return COLOR.get(group) ?? OTHER_COLOR;
}

export function won(amount: number) {
  return `${Math.round(amount).toLocaleString('ko-KR')}원`;
}

// 차트 축 눈금: 12만, 5천
export function shortWon(amount: number) {
  if (amount >= 10000) return `${Math.round(amount / 1000) / 10}만`;
  if (amount >= 1000) return `${Math.round(amount / 1000)}천`;
  return `${amount}`;
}

export function monthLabel(m: MonthTotal) {
  return `${Number(m.month.slice(5, 7))}월${m.current ? ' (예상)' : ''}`;
}
