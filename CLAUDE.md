# CLAUDE.md

Codex와 다른 코딩 에이전트는 이 저장소에서 작업할 때 아래 지침을 따른다. 이 지침은 더 우선순위가 높은 system, developer, tool, user 지시사항과 함께 적용된다.

**Tradeoff.** 이 프로젝트는 백엔드 API, 프론트엔드 UI, AI/NLP 파이프라인, 외부 이메일/결제 데이터 연동, MySQL 영속화가 섞여 있는 캡스톤 프로젝트다. 속도보다 정확성, 되돌릴 수 있음(reversibility), 변경 범위에 맞는 검증을 우선한다.

## 1. Project Shape

이 저장소는 이메일·거래내역 기반 AI 구독 자동탐지 및 이상결제 관리 플랫폼(SubGuard)이며, 서비스별로 디렉터리가 분리되어 있다.

- `backend/`: Spring Boot(Java, Maven) API 서버. 인증(Google OAuth2), 구독/결제이력 CRUD, MySQL 연동, AI 챗봇(Spring AI).
  - `src/main/java/com/subguard/backend/domain/`: JPA 엔티티(User, Subscription, PaymentHistory, MerchantMapping, EmailReceipt).
  - `src/main/java/com/subguard/backend/repository/`: Spring Data JPA 리포지토리.
  - `src/main/java/com/subguard/backend/controller/`: REST 컨트롤러. `SpaController`는 배포 시 React 화면 경로를 `index.html`로 넘긴다(라우트 목록은 `frontend/src/App.tsx`와 `SecurityConfig` permitAll 목록과 함께 맞춘다).
  - `src/main/java/com/subguard/backend/config/`: SecurityConfig 등 설정 클래스.
  - `src/main/java/com/subguard/backend/ai/`: ai-service 호출 클라이언트(`AI_SERVICE_URL`). 연결 실패는 `AiServiceUnavailableException`으로 구분해, 메일 수집은 계속하고 추출만 건너뛴다.
  - `src/main/java/com/subguard/backend/service/`: 사용자 저장·조회 등 공통 서비스. 게스트 로그인(`POST /api/auth/guest`)은 누를 때마다 새 게스트 사용자를 만들고, Google 로그인과 같은 `OAuth2User` 형태의 세션(등록 ID `guest`)을 쓴다.
  - `src/main/java/com/subguard/backend/mail/`: Gmail API·IMAP(네이버, Gmail 앱 비밀번호, `ImapMailService`, 받은메일함·사용자 메일함 전체, Gmail은 전체보관함) 영수증 메일 수집, 영수증 키워드 판별, 표준을 어긴 인코딩 헤더 디코딩(`MailHeaders`), 수집 메일 메타데이터 저장.
  - `src/main/java/com/subguard/backend/transaction/`: 은행·카드사 거래내역 CSV 파싱(인코딩 판별, 열 이름 정규화)과 `payment_history` 중복 없는 저장.
  - `src/main/java/com/subguard/backend/subscription/`: 메일·CSV 결제를 정규화된 가맹점명으로 묶어 구독 후보·감지 신뢰도를 계산(`GET /api/subscriptions/candidates`, 후보 자체는 DB에 저장하지 않음). 사용자가 직접 입력한 금액과 목록 숨김(`hidden_at`)만 `subscriptions` 테이블에 `detection_source = MANUAL` 행으로 저장(`PUT /api/subscriptions/amount`, `/hidden`). 결제 주기는 ai-service `/periodicity`로 판별한다. 사용자가 '이 결제는 어떤 서비스'라고 지정한 내용(미확인 결제 확인)은 `merchant_mapping`에 사용자별·금액별로 저장한다(`PUT /api/subscriptions/mapping`). 캘린더 직접 등록(`PUT`·`DELETE /api/subscriptions/registration`, 같은 MANUAL 행의 `billing_cycle`·`billing_anchor`)은 정규화한 이름으로 감지된 구독과 합쳐지고, 이용 빈도(`PUT /api/subscriptions/usage`)와 함께 `RecommendationService`의 해지 추천(`GET /api/subscriptions/recommendations`, 해지 링크는 `CancelLinks`)에 쓰인다. `DashboardService`는 구독 후보로 대시보드 숫자를 계산하고(`GET /api/dashboard/summary`), `SpendingService`는 최근 6개월 구독 지출을 월별·카테고리별·서비스별로 나눈다(`GET /api/dashboard/spending`, 대시보드 추이도 같은 계산).
  - `src/main/java/com/subguard/backend/chat/`: AI 챗봇(Spring AI 수업 연습 브랜치 기능을 합침). `ChatService`가 한 번의 대화를 나눈다(민감정보 차단 → `CommandService`의 구조화 출력으로 명령 판단 → 확인 카드·Step-back 상담·질문 답변). 질문은 `MyDataService`(내 구독 데이터 글)와 `RagService`(pgvector 검색: 해지 안내 `CancelGuides` + 내 결제 요약, 사용자 필터)로 답하고 `Persona`로 말투를 고른다. 최근 대화는 `ChatService`가 Chat Memory(사용자별 `conversationId`, 메시지 10개, 서버 메모리)로 기억하고, 화면 대화 상태는 `frontend/src/pages/chatSession.ts`를 `DashboardLayout`이 들고 있다. 기억에 넣는 글도 SafeGuard 단어를 바꿔 둔다(이전 대화까지 검사하므로). 자세한 조회는 `SubscriptionTools`(조회 전용 `@Tool`, 사용자는 `ToolContext`로 서버가 넣음)를 AI가 부르고, 도구 호출 뒤 gpt-oss 추론 내용은 `config/ReasoningStrippingToolCallingManager`가 뺀다(빼지 않으면 Groq 400). 데이터를 바꾸는 도구는 추가하지 않는다(확인 카드를 거쳐야 함). `ReportService`는 지출 리포트, `advisor/`는 Masking·MaxCharLength Advisor. ChatClient와 Advisor 체인은 `config/ChatClientConfig`, 벡터 DB는 `config/VectorStoreConfig`. 우리가 만든 지시문에는 SafeGuard 단어(카드번호 등)를 쓰지 않는다(프롬프트 전체를 검사해 스스로 막힘).
  - `src/test/resources/transactions/`: 거래내역 CSV 샘플(가짜 데이터, 은행 EUC-KR·카드 UTF-8). 단위 테스트와 시연에 함께 쓴다.
  - `src/main/resources/application.properties`: DB 접속정보, OAuth2 클라이언트 설정, 프론트엔드 주소(전부 환경변수 참조).
- `frontend/`: React + TypeScript(Vite) 대시보드 UI. 색상·카드 스타일은 `src/index.css`의 CSS 변수와 공통 클래스를 따른다. 차트는 Recharts, 수동 등록 달력은 FullCalendar를 쓰고, 지출 차트의 카테고리 색은 `src/pages/spendingData.ts`에 고정한다.
  - `src/pages/`: 화면 단위 컴포넌트(Login, DashboardLayout, Overview, MailPage, TransactionsPage, Subscriptions, Spending, CalendarPage, Chatbot).
  - `src/api/`: 백엔드 호출용 fetch 클라이언트. 401 응답은 로그인 화면으로 보내는 신호로 쓰므로, 로그인 세션과 무관한 인증 실패(예: 네이버 앱 비밀번호 오류)는 백엔드에서 401이 아닌 다른 상태 코드로 반환한다. 개발 중 backend 주소는 화면을 연 주소의 8080 포트라서, 같은 네트워크의 다른 기기도 내 IP로 접속할 수 있다(backend CORS는 `SecurityConfig`의 내부 IP 5173 허용과 짝).
- `ai-service/`: FastAPI(Python) AI 서비스. NER, 가맹점명 정규화·클러스터링, 결제 주기 판별, 시계열 이상탐지를 담당하며 backend가 호출하는 구조(챗봇은 backend의 Spring AI). 가상환경은 `ai-service/.venv/`.
  - `app/extraction/`: 메일 본문에서 가맹점·금액·결제일 추출(`rules.py` 정규식, `ner.py` 한국어 NER 모델 지연 로드, `extractor.py` 결합). `POST /extract`. 본문은 저장·로그하지 않는다.
  - `app/normalize/`: 가맹점명 정규화(`normalizer.py` 잡음 제거·사전·유사도 클러스터링, `aliases.py` 서비스 별칭·카테고리 사전). `POST /normalize`.
  - `app/periodicity/`: 결제 날짜 간격으로 결제 주기(매주·매월·3개월·매년)를 판별하고 다음 결제일을 예측(`detector.py`). `POST /periodicity`.
  - `app/anomaly/`: 구독별 결제 시계열로 이상결제(가격 변동·해지 후 결제·체험 후 유료 전환·중복 결제·처음 보는 정기결제)를 찾음(`detector.py`). `POST /anomalies`. backend `DashboardService`가 대시보드 요약에 알림으로 넣는다.
  - `tests/`: pytest. NER 테스트는 모델을 불러올 수 없으면 skip.
- `db/schema.sql`: 새 DB용 MySQL 전체 DDL(users, subscriptions, payment_history, merchant_mapping, email_receipts). 최신 마이그레이션은 `007_subscription_registration.sql`.
- `db/migrations/`: 이미 스키마가 적용된 DB에 추가로 적용하는 변경분. 스키마를 바꿀 때는 `schema.sql`과 새 마이그레이션 파일을 함께 갱신한다.
- `md_file/`: 프로젝트 계획, 주차별 진행 노트, 검증 기록 등 문서.
- `.claude/launch.json`: 로컬 미리보기용 dev 서버 설정(frontend).
- `Dockerfile`, `.dockerignore`: 배포용 단일 이미지(frontend 빌드를 backend `static/`에 넣어 한 주소에서 서비스). 이번 학기에는 배포하지 않기로 해서 README에서 배포 절차를 뺐다(예전 절차는 git 기록에 있음).
- `docs/`: `details.md`(기능별 동작 규칙, README에서 옮겨 온 자세한 설명)와 README 사진(`images/`, 가짜 데이터로 찍음). README는 처음 보는 사람용 소개·실행 방법만 둔다.

작업을 시작할 때는 위 서비스 중 어느 것을 변경하는지 먼저 식별한다. 세 서비스는 각자의 빌드/실행 방식과 언어가 다르므로 하나의 스크립트처럼 취급하지 않는다.

`node_modules/`, `target/`, `dist/`, `.venv/`, `__pycache__/`, `.mvn/` 등 생성물·캐시·가상환경 디렉터리는 사용자가 명시적으로 묻지 않는 한 주요 소스로 취급하지 않는다.

## 2. Think Before Coding

**요구사항이나 실패 원인을 추측하지 않는다.**

구현 전에:
- 중요한 가정을 명시적으로 밝힌다.
- 그럴듯한 해석이 여러 개면 하나로 조용히 정하지 말고 드러낸다.
- 요청을 해결하는 가장 작은 변경을 우선한다.
- 변경이 DB 스키마, OAuth2/외부 API 연동, AI 모델 선택(어떤 NER/임베딩/LLM을 쓸지)에 영향을 준다면 먼저 현재 구현을 확인한다.

## 3. Make Surgical Changes

**작업이 요구하는 부분만 변경한다.**

- 기능을 건드리면서 관련 없는 모듈을 리팩터링하지 않는다.
- 수정하는 파일의 기존 스타일(Java 컨벤션, TS 컨벤션, Python 컨벤션 각각)을 따른다.
- 자신의 변경으로 더 이상 쓰이지 않게 된 import나 코드는 제거한다.
- 관련 없는 이슈를 발견하면 같은 패치에 묶지 말고 따로 보고한다.

변경된 모든 줄은 요청, 버그 수정, 또는 필요한 검증 지원으로 설명될 수 있어야 한다.

## 4. Data Safety Rules

**이 저장소는 로컬/외부 상태를 다룬다. 신중하게 취급한다.**

다음은 영속 상태 또는 민감정보를 담을 수 있는 경로다:

- `db/` (MySQL 스키마 — 실제 DB 데이터 자체는 저장소 밖의 MySQL 서버에 있음)
- `backend/src/main/resources/application*.properties` (환경변수로 주입되는 DB 비밀번호, `GOOGLE_CLIENT_ID`/`GOOGLE_CLIENT_SECRET`)
- 루트 `.env` (있다면), `backend/.env` (backend 실행 시 자동으로 읽는 로컬 비밀값 파일, 형식은 `backend/.env.example`)
- Gmail/네이버메일 OAuth2 토큰, 사용자의 실제 이메일 원문·거래내역 CSV

규칙:
- 사용자가 명시적으로 요청하지 않는 한 MySQL 테이블 데이터를 삭제·초기화·truncate하지 않는다.
- 검증 과정에서 실제 이메일 계정이나 실사용 거래내역을 건드리는 통합 테스트를 임의로 실행하지 않는다. 목(mock) 데이터나 테스트 전용 계정을 우선한다.
- 이메일 원문, OAuth2 토큰, DB 비밀번호, API 키의 값을 출력하거나 문서·커밋에 복사하지 않는다. 설정을 점검할 때는 값이 아니라 존재 여부만 보고한다.
- 샘플/시드 데이터와 실사용 데이터를 구분한다.

## 5. External Dependency Rules

**코드 버그와 환경/네트워크 문제를 구분한다.**

이 프로젝트는 다음에 의존할 수 있다:

- `GOOGLE_CLIENT_ID` / `GOOGLE_CLIENT_SECRET` (Gmail OAuth2)
- 네이버메일 IMAP/POP3 접속 정보
- MySQL 접속 정보(`DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USERNAME`, `DB_PASSWORD`)
- 챗봇 LLM: Groq(`GROQ_API_KEY`, 모델 `openai/gpt-oss-120b`, OpenAI 호환 API). provider를 바꾸려면 먼저 확인
- 챗봇 RAG: 로컬 Ollama(`bge-m3` 임베딩)와 PostgreSQL+pgvector(`VECTOR_DB_PASSWORD`, 기본 `localhost:5432`). 꺼져 있으면 챗봇은 자료 검색 없이 답한다
- backend ↔ ai-service 간 내부 HTTP 통신(둘 다 떠 있어야 관련 기능이 동작)
- 환율 API(Frankfurter, 키 없음): 외화 결제를 원화로 바꿀 때 backend가 호출. 실패해도 대시보드는 외화를 따로 표시하며 동작한다

무언가 실패했을 때:
- 로컬 코드 문제인지, 설정 누락인지, 외부 서비스 가용성 문제인지, MySQL 미기동인지, backend/ai-service 중 하나가 꺼져 있는 것인지 구분한다.
- Gmail API·네이버메일 연동 실패를 곧바로 파싱/추출 로직의 버그로 단정하지 않는다.
- provider(LLM, 백엔드 프레임워크 등) 선택 변경은 요청받지 않은 기능 작업과 섞지 않는다.

## 6. Simplicity First

**요청받은 문제를 푸는 최소한의 코드만 작성한다.**

- 일회성 동작에 추상화를 추가하지 않는다.
- 투기적인 설정 옵션을 추가하지 않는다.
- 요청받지 않은 범위까지 아키텍처 정리로 확장하지 않는다.
- 해결책이 버그 대비 지나치게 크다면 단순화한다.

이미 backend/frontend/ai-service 세 계층이 있으므로, 그 자체로 이득이 명확하지 않다면 더 이상의 간접 계층을 추가하지 않는다.

## 7. Korean Output and Text Handling

**사용자가 한국어로 쓰면 자연스러운 한국어로 응답하고, 텍스트 파일은 조심스럽게 다룬다.**

- 한국어 서술문은 `.`, `?`, `!`로 끝낸다.
- 한국어 서술문을 `:`로 끝내지 않는다.
- 번역투보다 직접적인 한국어 표현을 우선한다.
- 가능한 한 UTF-8 텍스트를 유지한다.
- 깨진 한글(mojibake)을 발견하면 새 파일로 무심코 옮기지 않는다. 범위 밖이면 그대로 두고, 고칠 거면 별도 변경으로 의도적으로 고친다.

## 8. New File Headers

**새 소스 파일에는 파일 형식과 기존 스타일에 맞으면 한 줄짜리 한국어 역할 주석을 추가한다.**

규칙:
- shebang 같은 필수 지시문 바로 아래에 주석을 둔다.
- 설정 파일, 생성된 파일, 헤더 주석을 쓰지 않는 영역은 건너뛴다.
- 아주 작은 일회성 스크립트나 테스트 파일은, 주석이 기존 스타일보다 더 시끄러워진다면 생략한다.
- 짧고 설명적으로 유지한다.

## 9. Verification Workflow

**코드를 변경했다면 완료로 표시하기 전에 변경 범위에 맞는 검증을 실행한다.**

서비스별 기본 명령:

- backend (Spring Boot): `cd backend && ./mvnw compile` (컴파일 확인), `./mvnw test` (테스트, MySQL 연결이 필요한 테스트가 있다면 DB 기동 여부를 먼저 확인). DB 없이 도는 단위 테스트만 돌릴 때는 `./mvnw test -Dtest='MailParsingTest,CsvParsingTest,EmailReceiptServiceTest,SubscriptionCandidateServiceTest,DashboardServiceTest'`처럼 클래스를 지정한다(`BackendApplicationTests`는 MySQL이 필요).
- frontend (React+TS): `cd frontend && npx tsc --noEmit` (타입 체크), `npm run build` (빌드 확인), UI/화면 변경이면 `npm run dev`로 브라우저에서 직접 확인
- ai-service (FastAPI): `cd ai-service && source .venv/Scripts/activate && python -m pytest`(첫 실행 때 NER 모델 다운로드), 또는 `python -c "from app.main import app"`로 최소 import 확인

주의사항:
- MySQL이 로컬에 없으면 backend의 DB 연동 기능은 끝까지 기동 검증을 할 수 없다. 이 경우 컴파일/단위 테스트로 대체하고, 왜 통합 기동 검증을 못 했는지 명시한다.
- backend와 ai-service가 서로 호출하는 기능을 바꿨다면, 가능하면 두 서비스를 함께 띄워 실제 HTTP 호출까지 확인한다.
- UI 변경은 Browser 도구로 실제 화면을 스크린샷/텍스트로 확인하기 전까지 완료로 보고하지 않는다.
- 검증을 실행할 수 없으면 정확히 왜 못 했는지 말한다(도구 부재인지, 애플리케이션 실패인지 구분).

## 10. Error-Reading Discipline

**고치기 전에 실제 에러 출력을 읽는다.**

- 스택 트레이스와 실패한 assertion을 확인한다.
- 실패가 backend(Spring/JPA/MySQL), frontend(React/빌드), ai-service(FastAPI/모델 파이프라인), 외부 연동(Gmail/네이버메일/LLM) 중 어디서 왔는지 구분한다.
- 실패한 대상이 실제 애플리케이션 코드인지, `md_file/`이나 `testsprite_tests/` 같은 생성/지원 자료인지 확인한다.
- 추측보다 좁은 범위의 재현이나 타겟 테스트를 우선한다.

## 11. Planning and Notes

**규모가 있는 작업은 짧은 계획을 유지하고, 자명하지 않은 결정은 기록한다.**

- 큰 변경 전에는 짧은 계획으로 시작한다.
- 무엇을 검증했고 무엇이 불확실한 상태인지 추적한다.
- 사용자가 요청하거나 작업 규모가 클 때만 지속적인 체크리스트/컨텍스트 파일을 만든다.
- 캡스톤 주차별 진행 계획은 `md_file/subguard_capstone_plan.md`를 기준 문서로 참고하고 갱신한다.

## 12. Commit Discipline

**변경은 논리적으로 묶되, 사용자가 요청하거나 진행 중인 워크플로가 명시적으로 요구하지 않는 한 커밋하지 않는다.**

- 관련 없는 수정은 분리한다.
- 리뷰 가능성과 롤백 안전성을 유지한다.
- 완료된 작업을 자동으로 커밋하지 않는다.

## 13. Instruction Priority

**이 파일은 저장소 가이드이며, 지시사항 우선순위의 최상단이 아니다.**

- system, developer, tool, user 지시사항을 먼저 따른다.
- 이 파일과 상위 우선순위 지시사항이 충돌하면 상위 지시사항을 따르고 실용적으로 조정한다.

---

이 지침이 잘 작동하고 있다는 신호: diff가 작게 유지되고, MySQL/OAuth2 관련 상태가 안전하게 다뤄지고, 검증이 실제로 변경된 서비스(backend/frontend/ai-service)에 맞춰 이뤄지고, 환경 문제(미기동 MySQL, 미설정 API 키 등)가 코드 결함으로 오인되지 않는 것이다.
