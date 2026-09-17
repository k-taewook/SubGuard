# SubGuard

이메일·거래내역 기반 AI 구독 자동탐지 및 이상결제 관리 플랫폼 (캡스톤디자인2)

## 구조

- `backend/` — Spring Boot(Java) API 서버. 인증(Gmail OAuth2), 구독/결제이력 CRUD, MySQL 연동.
- `frontend/` — React + TypeScript(Vite) 대시보드 UI.
- `ai-service/` — FastAPI(Python) AI 서비스. NER, 가맹점명 정규화, 시계열 이상탐지, LLM 기반 RAG 챗봇을 담당하며 backend가 호출한다.
- `db/schema.sql` — MySQL 스키마(사용자, 구독, 결제이력, 가맹점명 매핑).

## 로컬 실행

### backend
```
cd backend
DB_USERNAME=<user> DB_PASSWORD=<pw> GOOGLE_CLIENT_ID=<id> GOOGLE_CLIENT_SECRET=<secret> ./mvnw spring-boot:run
```
`db/schema.sql`을 먼저 MySQL에 적용해야 한다.

### frontend
```
cd frontend
npm install
npm run dev
```

### ai-service
```
cd ai-service
python -m venv .venv && source .venv/Scripts/activate  # Windows Git Bash
pip install -r requirements.txt
uvicorn app.main:app --reload --port 8000
```

## 진행 계획
주차별 진행 계획은 `.claude/plans` 또는 세션 기록의 "SubGuard 캡스톤 4~15주차 진행 계획" 문서를 참고한다.
