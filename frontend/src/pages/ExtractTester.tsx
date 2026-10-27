// 메일 수집 화면의 "추출 테스트" 카드. 샘플이나 붙여 넣은 메일에서 가맹점·금액·결제일을 뽑아 근거와 함께 보여준다
import { useState } from 'react';
import type { FormEvent, ReactNode } from 'react';
import { apiPost } from '../api/client';
import './ExtractTester.css';

type Entity = { text: string; label: string; start: number; end: number; source: 'ner' | 'rule' };

type ExtractResult = {
  merchant: string | null;
  merchantSource: string | null;
  amount: number | null;
  currency: string | null;
  billedOn: string | null;
  billedOnSource: string | null;
  nextBillingOn: string | null;
  mailType: 'PAID' | 'SCHEDULED' | 'CANCELLED' | 'OTHER';
  mailTypeEvidence: string | null;
  text: string;
  entities: Entity[];
  nerAvailable: boolean;
};

type Sample = { label: string; sender: string; subject: string; body: string };

// 발표용 가짜 메일(실제 메일 아님)
const SAMPLES: Sample[] = [
  {
    label: '넷플릭스 (한국어)',
    sender: 'Netflix <info@account.netflix.com>',
    subject: '[Netflix] 결제 영수증',
    body: '안녕하세요, 넷플릭스 회원님.\n결제 금액 17,000원\n결제일 2026년 9월 15일\n다음 결제일은 10월 15일입니다.',
  },
  {
    label: 'ChatGPT (영어)',
    sender: 'OpenAI <noreply@tm.openai.com>',
    subject: 'Your ChatGPT Plus receipt',
    body: 'Receipt from OpenAI\nAmount paid $20.00\nDate paid Sep 21, 2026\nTotal $20.00\nNext billing date: October 21, 2026',
  },
  {
    label: '쿠팡 와우',
    sender: '쿠팡 <no-reply@coupang.com>',
    subject: '쿠팡 와우 멤버십 정기결제 안내',
    body: '고객님의 와우 멤버십 월회비가 정기결제되었습니다.\n결제일시: 2026.09.10 00:11\n결제금액: 7,890원\n결제수단: 신한카드\n다음 결제 예정일: 2026.10.10',
  },
  {
    label: '가격 변경 예고',
    sender: 'Google Play <googleplay-noreply@google.com>',
    subject: 'Google One 구독을 유지하려면 예정된 가격 변경에 동의해주세요',
    body: 'Google One 정기 구독을 계속 이용하려면 2026년 10월 2일부터 요금이 ₩0에서 ₩29,000/월로 변경되는 데 동의하셔야 합니다.',
  },
  {
    label: '카카오페이 결제',
    sender: '카카오페이 <noreply@kakaopay.com>',
    subject: '[카카오페이] 결제가 완료되었어요.',
    body: '결제 내역\n구매처 Google\n상품명 YouTube Premium\n결제일시 2026.10.15 12:34\n결제금액 14,900원\n결제수단 카카오페이머니',
  },
];

const MAIL_TYPE_LABEL = { PAID: '결제 완료', SCHEDULED: '결제 예고', CANCELLED: '해지', OTHER: '기타' } as const;

const SOURCE_LABEL: Record<string, string> = {
  subject: '제목 괄호',
  service: '제목의 서비스명',
  sender: '발신자 이름',
  ner: 'NER 모델',
  body: '본문 상품명',
  field: '본문 항목(구매처·상품명)',
  rule: '규칙(정규식)',
  received: '메일 수신일',
};

const ENTITY_LABEL: Record<string, string> = { AMOUNT: '금액', DATE: '날짜', OG: '기관' };

function entityClass(e: Entity) {
  if (e.label === 'AMOUNT') return 'hl-amount';
  if (e.label === 'DATE') return 'hl-date';
  if (e.label === 'OG' || e.label === 'AF') return 'hl-org';
  return 'hl-other';
}

function formatAmount(amount: number, currency: string | null) {
  if (currency === 'USD') return `$${amount.toFixed(2)}`;
  return `${amount.toLocaleString('ko-KR')}원`;
}

// 겹치지 않는 개체만 골라 원문을 일반 글자와 하이라이트 조각으로 나눈다
function Highlighted({ text, entities }: { text: string; entities: Entity[] }) {
  const pieces: ReactNode[] = [];
  let pos = 0;
  [...entities]
    .sort((a, b) => a.start - b.start)
    .forEach((e, i) => {
      if (e.start < pos) return;
      if (e.start > pos) pieces.push(text.slice(pos, e.start));
      pieces.push(
        <mark key={i} className={entityClass(e)} title={`${ENTITY_LABEL[e.label] ?? e.label} · ${e.source === 'ner' ? 'NER' : '규칙'}`}>
          {text.slice(e.start, e.end)}
        </mark>,
      );
      pos = e.end;
    });
  pieces.push(text.slice(pos));
  return <pre className="extract-text">{pieces}</pre>;
}

export default function ExtractTester({ onError }: { onError: (e: unknown) => string }) {
  const [sender, setSender] = useState('');
  const [subject, setSubject] = useState('');
  const [body, setBody] = useState('');
  const [result, setResult] = useState<ExtractResult | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [loading, setLoading] = useState(false);

  const fill = (sample: Sample) => {
    setSender(sample.sender);
    setSubject(sample.subject);
    setBody(sample.body);
    setResult(null);
    setError(null);
  };

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    setLoading(true);
    setError(null);
    try {
      setResult(await apiPost<ExtractResult>('/api/extract/preview', { sender, subject, body }));
    } catch (e) {
      setResult(null);
      setError(onError(e));
    } finally {
      setLoading(false);
    }
  };

  return (
    <section className="card extract-card">
      <div className="card-title">추출 테스트</div>
      <p className="muted extract-desc">
        메일 내용을 넣으면 AI 서비스가 가맹점·금액·결제일을 찾아냅니다. 실제로 가져온 메일은 가져오기 때 자동으로 추출되고, 여기 넣은
        내용은 저장되지 않습니다.
      </p>
      <div className="extract-samples">
        {SAMPLES.map((s) => (
          <button key={s.label} type="button" className="btn-secondary" onClick={() => fill(s)}>
            샘플: {s.label}
          </button>
        ))}
      </div>

      <form className="extract-form" onSubmit={submit}>
        <input placeholder="발신자 (예: Netflix <info@netflix.com>)" value={sender} onChange={(e) => setSender(e.target.value)} />
        <input placeholder="제목" value={subject} onChange={(e) => setSubject(e.target.value)} />
        <textarea placeholder="메일 본문을 붙여 넣으세요" value={body} onChange={(e) => setBody(e.target.value)} rows={6} required />
        <button className="btn-primary" type="submit" disabled={loading || !body.trim()}>
          {loading ? '추출 중...' : '추출하기'}
        </button>
      </form>

      {error && <p className="error-text">{error}</p>}
      {result && (
        <div className="extract-result">
          <div className="extract-fields">
            <div>
              <div className="extract-field-label">메일 종류</div>
              <div className="extract-field-value">
                <span className={`type-badge type-${result.mailType.toLowerCase()}`}>{MAIL_TYPE_LABEL[result.mailType]}</span>
              </div>
              {result.mailTypeEvidence && <div className="extract-field-source">근거: &lsquo;{result.mailTypeEvidence}&rsquo;</div>}
            </div>
            <div>
              <div className="extract-field-label">가맹점</div>
              <div className="extract-field-value">{result.merchant ?? '—'}</div>
              {result.merchantSource && <div className="extract-field-source">근거: {SOURCE_LABEL[result.merchantSource]}</div>}
            </div>
            <div>
              <div className="extract-field-label">{result.mailType === 'SCHEDULED' ? '예정 금액' : '금액'}</div>
              <div className="extract-field-value">
                {result.amount === null ? '—' : formatAmount(result.amount, result.currency)}
              </div>
              {result.amount !== null && <div className="extract-field-source">근거: {SOURCE_LABEL.rule}</div>}
            </div>
            <div>
              <div className="extract-field-label">결제일</div>
              <div className="extract-field-value">{result.billedOn ?? '—'}</div>
              {result.billedOnSource && <div className="extract-field-source">근거: {SOURCE_LABEL[result.billedOnSource]}</div>}
            </div>
            <div>
              <div className="extract-field-label">{result.mailType === 'SCHEDULED' ? '예정일' : result.mailType === 'CANCELLED' ? '해지일' : '다음 결제일'}</div>
              <div className="extract-field-value">{result.nextBillingOn ?? '—'}</div>
            </div>
          </div>
          <div className="extract-legend">
            <mark className="hl-org">기관 (NER)</mark>
            <mark className="hl-amount">금액</mark>
            <mark className="hl-date">날짜</mark>
            {!result.nerAvailable && <span className="error-text">NER 모델을 불러오지 못해 규칙 기반 결과만 표시합니다.</span>}
          </div>
          <Highlighted text={result.text} entities={result.entities} />
        </div>
      )}
    </section>
  );
}
