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
docker exec -i mysql-container mysql -u root -p<비밀번호> < db/migrations/003_email_extraction.sql
docker exec -i mysql-container mysql -u root -p<비밀번호> < db/migrations/004_email_mail_type.sql
docker exec -i mysql-container mysql -u root -p<비밀번호> < db/migrations/005_subscription_hidden.sql
```
명령은 저장소 최상위(`SubGuard`) 폴더에서 실행한다. 003은 7주차에 추가된 추출 결과 열(가맹점·금액·결제일), 004는 메일 종류 열, 005는 구독 목록 숨김 열(`subscriptions.hidden_at`, 직접 입력 금액 NULL 허용)이다. 기존 데이터는 지우지 않고 열만 추가한다. 적용하지 않으면 backend가 시작되지 않는다(`ddl-auto=validate`).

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
- Gmail(앱 비밀번호): Google 로그인 없이도(게스트 포함) Google 계정 → 보안 → 2단계 인증 → 앱 비밀번호를 발급해 IMAP으로 받은편지함 최근 200통에서 영수증 메일을 가져온다. 비밀번호는 저장하지 않는다.
- 네이버: 네이버 메일 환경설정에서 IMAP 사용을 켜고, 네이버 보안설정에서 애플리케이션 비밀번호를 발급해 입력한다. 비밀번호는 저장하지 않는다.
- 수집 범위: 제목에 결제·구독 관련 단어(영수증·결제·청구·구독·갱신·요금제·플랜·체험·종료·해지·만료·연장·receipt·invoice·renew·plan·trial·cancel·expire·failed 등, 전체 목록은 `mail/ReceiptKeywords.java`)가 있거나, 알려진 구독 결제 발신 주소(`mail/ReceiptKeywords.java`의 SENDERS, 예: googleone-noreply@google.com)에서 온 메일. Gmail은 최근 1년 중 최대 200건, 네이버는 받은편지함 최근 200통을 본다. 넓게 가져온 뒤 ai-service가 '기타'로 분류한 새 메일은 저장하지 않는다.
- 메일 본문은 저장하지 않는다. 가져올 때 본문을 ai-service로 보내 가맹점·금액·결제일·다음 결제일을 추출하고, 메타데이터(발신자·제목·미리보기·수신일)와 추출 결과만 `email_receipts`에 저장한다.
- 결제 완료는 결제를 확인하는 말(결제되었습니다, 영수증, receipt, Amount paid 등)이나 금액 앞의 결제 표시(결제금액:, 합계, Total)가 있을 때만이다. 가격만 적힌 안내·광고(제목의 (광고), 할인 이벤트·쿠폰, announcement, per million tokens 등)는 기타로 분류해 저장하지 않는다.
- 메일 종류를 결제 완료(PAID) / 결제 예고(SCHEDULED, 가격 변경·결제 예정 안내) / 해지(CANCELLED, "구독이 ~에 취소됩니다", "체험판이 종료되었습니다", 갱신·결제 실패 "플랜이 갱신되지 않았습니다") / 기타(OTHER)로 나눈다. 결제 예고는 결제일 대신 예정일·예정 금액으로, 해지는 해지일로 저장한다(둘 다 `next_billing_on` 열 사용).
- 이미 저장된 메일은 다시 저장하지 않는다. 메일 종류가 비어 있는 메일(종류 분류 전에 추출된 메일)은 다음 "가져오기" 때 추출 결과를 새로 채운다. 추출 결과가 비어 있는 메일(5·6주차에 모은 메일 등)은 다시 "가져오기"를 누르면 추출 칸만 채워진다(본문이 DB에 없어 메일 서버에서 다시 읽어 온다).
- ai-service가 꺼져 있으면 메일은 그대로 저장하고 추출만 건너뛴다. "추출 테스트" 카드에서 샘플·붙여 넣은 메일로 추출 과정을 볼 수 있다(저장 안 함).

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
python -m pytest   # 테스트
```
- `POST /extract`: 메일(발신자·제목·본문)에서 가맹점·금액·결제일을 추출한다. 금액·날짜는 정규식, 가맹점명은 제목 괄호·발신자 이름·한국어 NER 모델(`Leo97/KoELECTRA-small-v3-modu-ner`, 기관명 OG)을 합쳐 고른다.
- NER 모델(약 56MB)은 처음 실행할 때 Hugging Face에서 내려받아 사용자 폴더의 캐시(`~/.cache/huggingface`)에 저장하고, 이후에는 로컬에서만 실행한다. 모델을 못 불러오면 규칙 기반만으로 동작한다. 다른 모델은 `AI_NER_MODEL`로 바꿀 수 있다.
- `POST /normalize`: 가맹점명 목록을 정규화한다. 결제대행 표시(NAVERPAY*, PAYPAL *)·회사 형태((주), .COM)·결제 관련 말(정기결제, SUBSCR)을 지운 뒤 별칭 사전(`app/normalize/aliases.py`, 넷플릭스 = Netflix 등)으로 대표 이름·카테고리를 찾고, 사전에 없는 이름은 문자열 유사도(한글 자모 분해)로 비슷한 것끼리 묶는다.
- backend는 `AI_SERVICE_URL`(기본값 `http://localhost:8000`)로 ai-service를 호출한다. Railway 배포에는 아직 ai-service가 없어서 배포 환경에서는 추출·정규화가 빠진다.

### 구독 목록
- "구독 목록" 화면은 수집한 메일(결제 완료·결제 예고)과 CSV 결제를 정규화된 가맹점명으로 묶어 구독 후보를 계산해 보여준다(DB에 저장하지 않음).
- 감지 신뢰도는 근거 점수의 합이다. 구독 서비스 사전 40, 메일의 다음 결제일·결제 예고·해지 30, 2개월 이상 결제 20(3개월 이상 30), 매달 같은 날(±1일) 결제 20, 같은 금액 반복 10. 40 이상이면 후보로 보여준다. 9주차 결제 주기 탐지로 바꿀 예정이다.
- 금액이 적혀 있지 않은 영수증("이용료가 결제되었습니다")도 결제로 센다. 금액을 모르면 "금액 미확인"으로 표시하고, 구독 목록에서 직접 입력할 수 있다.
- 직접 입력한 금액은 `subscriptions` 테이블에 `detection_source = MANUAL` 행으로 저장된다(`PUT /api/subscriptions/amount`, 금액을 비우고 저장하면 원래 값으로 돌아감).
- 감지 신뢰도 60% 이하이거나 해지된 후보는 "삭제"로 목록에서 숨길 수 있다(`PUT /api/subscriptions/hidden`, 같은 MANUAL 행의 `hidden_at`). 메일·거래 데이터는 지우지 않고, 숨긴 뒤 새 결제가 들어오면 다시 나타난다. "숨긴 항목"에서 복원할 수 있다.
- 다음 결제일은 메일에 적힌 날짜를 먼저 쓰고, 없거나 이미 지났으면 마지막 결제일에서 1개월씩 더해 "예상"으로 표시한다.
- 마지막 결제 이후에 온 해지 메일이 있으면 "해지 예정"(해지일 전) 또는 "해지됨"으로 표시하고 합계에서 뺀다. 해지 후 다시 결제했으면 이용 중으로 본다.
- 결제 예고는 마지막 결제보다 뒤이고 아직 오지 않은 예정일만 보여준다.
- 사전에 없는 이름의 결제 금액이 모두 사전에 있는 서비스의 금액과 같고, 결제가 하나 이상 같은 날(±1일)에 겹치면 같은 서비스로 보고 합친다(예: Apple 영수증의 "카카오톡 톡클라우드"와 카카오 메일의 "카카오 My"). App Store는 구독 만료 24시간 전에 갱신 결제를 하므로 결제일이 하루씩 흔들릴 수 있다.
- ai-service가 꺼져 있으면 정규화를 할 수 없어 안내 문구를 보여준다.

## 배포 (Railway)
루트 `Dockerfile`이 React를 빌드해 Spring Boot 안에 넣고, 한 주소에서 화면과 API를 함께 서비스한다(세션 쿠키가 같은 주소에서만 전달되기 때문). 로컬 개발 방식(5173 + 8080)은 그대로다.

1. Railway에서 New Project → Deploy from GitHub repo로 이 저장소를 연결한다. 루트 Dockerfile을 자동으로 쓴다. 리전은 Southeast Asia 권장, 사용 한도(Usage limit)를 설정해 둔다.
2. 같은 프로젝트에 New → Database → MySQL을 추가한다.
3. 앱 서비스 Variables에 다음을 넣는다. 비밀값은 Railway 화면에만 입력하고 저장소에는 적지 않는다.
   ```
   DB_HOST=${{MySQL.MYSQLHOST}}
   DB_PORT=${{MySQL.MYSQLPORT}}
   DB_USERNAME=${{MySQL.MYSQLUSER}}
   DB_PASSWORD=${{MySQL.MYSQLPASSWORD}}
   DB_NAME=subguard
   GOOGLE_CLIENT_ID=<값>
   GOOGLE_CLIENT_SECRET=<값>
   FRONTEND_URL=https://<배포 주소>
   ```
4. 앱 서비스 Settings → Networking → Generate Domain으로 https 주소를 만든다(포트는 Railway가 주는 `PORT`를 자동으로 사용).
5. 스키마를 한 번 적용한다. MySQL 서비스 Settings → Networking의 TCP Proxy 주소(호스트·포트)와 Variables의 비밀번호로, 로컬 MySQL 컨테이너의 클라이언트를 빌려 실행한다.
   ```
   docker exec -i mysql-container mysql -h <프록시 호스트> -P <프록시 포트> -u root -p<비밀번호> < db/schema.sql
   ```
6. (Google 로그인도 쓰려면) Google Cloud Console → 클라이언트 → 승인된 리디렉션 URI에 `https://<배포 주소>/login/oauth2/code/google`을 추가한다.

## 게스트 시연
- 로그인 화면의 "게스트로 시작하기"는 누를 때마다 빈 계정을 새로 만든다. Google 계정 없이 빈 상태에서 시연할 수 있다.
- 게스트는 Gmail을 "Gmail 앱 비밀번호로 가져오기"로, 네이버는 애플리케이션 비밀번호로 가져오고, 거래내역은 CSV를 직접 올린다.
- 시연용 앱 비밀번호는 시연 후 삭제하는 것을 권장한다. 네이버 보안설정의 "해외 로그인 차단"이 켜져 있으면 해외 서버(Railway)에서 IMAP 접속이 막힐 수 있다.

## 진행 계획
주차별 진행 계획은 `md_file/subguard_capstone_plan.md`를 참고한다.
