# SubGuard

이메일·거래내역 기반 AI 구독 자동탐지 및 이상결제 관리 플랫폼 (캡스톤디자인2)

## 구조

- `backend/` — Spring Boot(Java) API 서버. 인증(Gmail OAuth2), 구독/결제이력 CRUD, MySQL 연동.
- `frontend/` — React + TypeScript(Vite) 대시보드 UI.
- `ai-service/` — FastAPI(Python) AI 서비스. NER, 가맹점명 정규화, 시계열 이상탐지, LLM 기반 RAG 챗봇을 담당하며 backend가 호출한다.
- `db/schema.sql` — MySQL 전체 스키마(사용자, 구독, 결제이력, 가맹점명 매핑, 수집 메일 메타데이터). 새 DB에 적용한다.
- `db/migrations/` — 이미 스키마가 적용된 기존 DB에 추가로 적용하는 변경분.

## 로컬 실행

### DB
새 DB는 `db/schema.sql`을 적용한다. 기존 DB는 `db/migrations/`의 파일을 번호 순서대로 적용한다.
```
docker exec -i mysql-container mysql -u root -p<비밀번호> < db/migrations/002_email_receipts.sql
```

### backend
처음 한 번 `backend/.env.example`을 `backend/.env`로 복사해 DB 계정과 Google 클라이언트 값을 채운다. `.env`는 git에 올라가지 않으며, 실행할 때 자동으로 읽힌다(같은 이름의 환경변수를 주면 그 값이 우선).
```
cd backend
./mvnw spring-boot:run
```
IDE에서 실행할 때는 작업 디렉터리를 `backend/`로 맞춰야 `.env`를 찾는다.
Google OAuth2 클라이언트의 승인된 리디렉션 URI에 `http://localhost:8080/login/oauth2/code/google`을 등록해야 한다. 로그인 후 이동할 프론트엔드 주소는 `FRONTEND_URL`(기본값 `http://localhost:5173`)로 바꿀 수 있다.

### 메일 수집
- Gmail: Google 로그인 시 `gmail.readonly` 권한에 동의하면 "메일 수집" 화면에서 최근 1년간 영수증성 메일을 가져온다. Google Cloud Console에서 Gmail API를 사용 설정해야 한다.
- 네이버: 네이버 메일 환경설정에서 IMAP 사용을 켜고, 네이버 보안설정에서 애플리케이션 비밀번호를 발급해 입력한다. 비밀번호는 저장하지 않는다.
- 메일 본문은 저장하지 않고 발신자·제목·미리보기·수신일만 `email_receipts` 테이블에 저장한다.

### 거래내역 CSV
- "거래내역" 화면에서 은행·카드사에서 내려받은 CSV를 올리면 결제일·가맹점·금액만 `payment_history` 테이블에 저장한다(1MB 이하).
- 인코딩(EUC-KR/UTF-8)은 자동 판별하고, 열 이름(거래일시·이용일자, 기재내용·이용가맹점, 출금액·이용금액 등)으로 필요한 열을 찾는다. 입금·취소·합계 줄은 제외한다.
- 엑셀(xlsx)만 제공하는 곳은 엑셀에서 "다른 이름으로 저장 → CSV"로 바꿔 올린다.
- 같은 파일을 다시 올려도 이미 저장된 건은 다시 저장하지 않는다.
- 시연·테스트용 샘플(가짜 데이터): `backend/src/test/resources/transactions/bank_sample_euckr.csv`(은행, EUC-KR), `card_sample_utf8.csv`(카드, UTF-8).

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
주차별 진행 계획은 `md_file/subguard_capstone_plan.md`를 참고한다.
