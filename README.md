# SubGuard

이메일·거래내역 기반 AI 구독 자동탐지 및 이상결제 관리 플랫폼 (캡스톤디자인2)

## 구조

- `backend/` — Spring Boot(Java) API 서버. 인증(Gmail OAuth2), 구독/결제이력 CRUD, MySQL 연동, AI 챗봇(Spring AI, RAG).
- `frontend/` — React + TypeScript(Vite) 대시보드 UI.
- `ai-service/` — FastAPI(Python) AI 서비스. NER, 가맹점명 정규화, 결제 주기 판별, 이상결제 탐지를 담당하며 backend가 호출한다.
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
docker exec -i mysql-container mysql -u root -p<비밀번호> < db/migrations/006_merchant_mapping_user.sql
docker exec -i mysql-container mysql -u root -p<비밀번호> < db/migrations/007_subscription_registration.sql
```
명령은 저장소 최상위(`SubGuard`) 폴더에서 실행한다. 003은 7주차에 추가된 추출 결과 열(가맹점·금액·결제일), 004는 메일 종류 열, 005는 구독 목록 숨김 열(`subscriptions.hidden_at`, 직접 입력 금액 NULL 허용), 006은 미확인 결제 직접 지정을 사용자별·금액별로 저장하는 열(`merchant_mapping.user_id`·`amount`), 007은 캘린더 직접 등록의 결제 주기·기준 결제일과 이용 빈도 열(`subscriptions.billing_cycle`·`billing_anchor`·`usage_level`)이다. 기존 데이터는 지우지 않고 열만 추가한다. 적용하지 않으면 backend가 시작되지 않는다(`ddl-auto=validate`).

### backend
처음 한 번 `backend/.env.example`을 `backend/.env`로 복사해 DB 계정과 Google 클라이언트 값을 채운다. `.env`는 git에 올라가지 않으며, 실행할 때 자동으로 읽힌다(같은 이름의 환경변수를 주면 그 값이 우선).
```
cd backend
./mvnw spring-boot:run
```
IDE에서 실행할 때는 작업 디렉터리를 `backend/`로 맞춰야 `.env`를 찾는다.
AI 챗봇을 쓰려면 `backend/.env`에 `GROQ_API_KEY`(Groq 콘솔에서 발급)를, 챗봇의 자료 검색(RAG)까지 쓰려면 pgvector 컨테이너 비밀번호 `VECTOR_DB_PASSWORD`를 넣고 `docker start pgvector`와 Ollama(`bge-m3` 모델)를 켠다. 키가 없거나 pgvector·Ollama가 꺼져 있어도 서버는 뜨고, 챗봇이 안내 문구를 보여주거나 자료 검색 없이 답한다.
Google OAuth2 클라이언트의 승인된 리디렉션 URI에 `http://localhost:8080/login/oauth2/code/google`을 등록해야 한다. 로그인 후 이동할 프론트엔드 주소는 `FRONTEND_URL`(기본값 `http://localhost:5173`)로 바꿀 수 있다.

### 메일 수집
- Gmail: Google 로그인 시 `gmail.readonly` 권한에 동의하면 "메일 수집" 화면에서 최근 1년간 영수증성 메일을 가져온다. Google Cloud Console에서 Gmail API를 사용 설정해야 한다.
- Gmail(앱 비밀번호): Google 로그인 없이도(게스트 포함) Google 계정 → 보안 → 2단계 인증 → 앱 비밀번호를 발급해 IMAP으로 영수증 메일을 가져온다. 비밀번호는 저장하지 않는다.
- 네이버: 네이버 메일 환경설정에서 IMAP 사용을 켜고, 네이버 보안설정에서 애플리케이션 비밀번호를 발급해 입력한다. 비밀번호는 저장하지 않는다.
- 수집 범위: 제목에 결제·구독 관련 단어(영수증·결제·청구·구독·갱신·요금제·플랜·체험·종료·해지·만료·연장·receipt·invoice·renew·plan·trial·cancel·expire·failed 등, 전체 목록은 `mail/ReceiptKeywords.java`)가 있거나, 알려진 구독 결제 발신 주소·구독 서비스 회사 도메인(`mail/ReceiptKeywords.java`의 SENDERS, 예: googleone-noreply@google.com, netflix.com, disneyplus.com, no-reply@kakaopaycorp.net)에서 온 메일. 회사마다 제목이 제각각이라("아쉽지만 작별 인사를 드립니다" 같은 해지 메일) 구독 서비스 회사 메일은 제목과 무관하게 가져오고 분류는 ai-service가 한다. "정기 결제 확인"·"멤버십 갱신 확인" 같은 갱신 완료 메일은 결제 완료로 분류한다. 휴면 계정 전환·개인정보 이용내역·로그인·비밀번호 같은 계정 안내는 기타로 보고, "전환되면 … 해지됩니다"·"업데이트하지 않으면 … 해지됩니다"처럼 조건을 단 문장은 해지로 보지 않는다. Gmail은 최근 1년 중 최대 200건, IMAP(네이버·Gmail 앱 비밀번호)은 메일함마다 최근 1년 메일을 날짜로 골라 최근 1,000통의 제목·발신자를 확인하고, 모든 메일함을 합쳐 영수증 후보 최대 200통의 본문을 읽는다. 네이버는 받은메일함과 사용자가 만든 메일함 전부(필터로 옮긴 메일 포함)를 보고 보낸·임시·휴지통·스팸·내게쓴 메일함은 뺀다. Gmail은 라벨마다 같은 메일이 또 나오므로 전체보관함 하나만 본다(내가 보낸 메일 제외). 같은 메일(Message-ID)이 여러 메일함에 있으면 한 번만 읽고, 다른 메일함으로 옮겨 ID가 바뀐 메일은 받은 시각·제목이 같은 저장된 메일로 본다. 넓게 가져온 뒤 ai-service가 '기타'로 분류한 새 메일은 저장하지 않고, 가져오기 결과에 '저장하지 않은 메일과 이유'로 보여준다.
- 발신자 이름·제목의 인코딩된 글자(`=?utf-8?B?...?=`)는 표준을 어긴 형태(따옴표 안에 넣거나 한 글자를 두 조각으로 나눈 경우, 카카오페이 메일 등)도 풀어서 쓴다(`mail/MailHeaders.java`). 추출 규칙을 크게 바꾸면 `EmailReceiptService.RULES_UPDATED_AT`을 올려 그 전에 추출한 메일을 다음 가져오기 때 한 번 다시 추출한다.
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
- 같은 네트워크(같은 와이파이·핫스팟)의 다른 기기에서도 `http://내IP:5173`으로 접속할 수 있다(`npm run dev`가 출력하는 `Network` 주소). 화면은 연 주소의 8080 포트를 backend로 쓰고, backend는 `FRONTEND_URL` 외에 내부 IP(10.x·172.16~31.x·192.168.x)의 5173 화면도 받는다. Google은 내부 IP로 돌아오는 로그인을 받지 않아 IP로 접속한 화면에는 게스트 로그인만 보인다.
- 다른 기기가 접속하려면 Windows 방화벽이 node(5173)와 java(8080)의 들어오는 연결을 허용해야 한다. 공용 와이파이에서는 같은 네트워크의 누구나 접속할 수 있으니 믿을 수 있는 네트워크에서만 켠다.

### ai-service
```
cd ai-service
python -m venv .venv && source .venv/Scripts/activate  # Windows Git Bash
pip install -r requirements.txt
uvicorn app.main:app --reload --port 8000
python -m pytest   # 테스트
```
- `POST /extract`: 메일(발신자·제목·본문)에서 가맹점·금액·결제일을 추출한다. 금액·날짜는 정규식, 가맹점명은 제목 괄호·발신자 이름·한국어 NER 모델(`Leo97/KoELECTRA-small-v3-modu-ner`, 기관명 OG)을 합쳐 고른다.
- 카카오페이·네이버페이·토스페이·PAYCO 같은 결제대행 영수증("[카카오페이] 결제가 완료되었어요.")은 제목·발신자가 결제대행 이름뿐이라, 본문의 '구매처·가맹점명·사용처'와 '상품명' 항목으로 실제 서비스를 찾는다(상품명이 사전의 서비스면 그것, 아니면 구매처). 
- NER 모델(약 56MB)은 처음 실행할 때 Hugging Face에서 내려받아 사용자 폴더의 캐시(`~/.cache/huggingface`)에 저장하고, 이후에는 로컬에서만 실행한다. 모델을 못 불러오면 규칙 기반만으로 동작한다. 다른 모델은 `AI_NER_MODEL`로 바꿀 수 있다.
- `POST /normalize`: 가맹점명 목록을 정규화한다. 결제대행 표시(NAVERPAY*, PAYPAL *)·회사 형태((주), .COM)·결제 관련 말(정기결제, SUBSCR)을 지운 뒤 별칭 사전(`app/normalize/aliases.py`, 넷플릭스 = Netflix 등)으로 대표 이름·카테고리를 찾고, 사전에 없는 이름은 문자열 유사도(한글 자모 분해)로 비슷한 것끼리 묶는다.
- `POST /periodicity`: 서비스별 결제 날짜 목록으로 결제 주기를 판별한다. 결제 간격의 중앙값이 매주(5~9일)·매월(26~35일)·3개월(80~100일)·매년(350~380일) 범위에 들고, 간격의 75% 이상이 그 주기에 맞으면 정기결제로 본다(영수증 한 통이 빠져 간격이 2배가 된 것도 맞는 것으로 셈). 다음 결제일은 마지막 결제일 + 한 주기로 예측한다.
- backend는 `AI_SERVICE_URL`(기본값 `http://localhost:8000`)로 ai-service를 호출한다. Railway 배포에는 아직 ai-service가 없어서 배포 환경에서는 추출·정규화가 빠진다.

### 구독 목록
- "구독 목록" 화면은 수집한 메일(결제 완료·결제 예고)과 CSV 결제를 정규화된 가맹점명으로 묶어 구독 후보를 계산해 보여준다(DB에 저장하지 않음).
- 감지 신뢰도는 근거 점수의 합이다. 구독 서비스 사전 40, 메일의 다음 결제일·결제 예고·해지 30, 결제 주기 판별(ai-service `/periodicity`) 간격 2개 이상 50·간격 1개 40, 같은 금액 반복 10. 40 이상이면 후보로 보여준다. 주기는 맞지만 사전에 없고 금액이 매번 다르면(자주 가는 가게 등) 주기 점수를 20만 준다.
- 금액이 적혀 있지 않은 영수증("이용료가 결제되었습니다")도 결제로 센다. 금액을 모르면 "금액 미확인"으로 표시하고, 구독 목록에서 직접 입력할 수 있다.
- 직접 입력한 금액은 `subscriptions` 테이블에 `detection_source = MANUAL` 행으로 저장된다(`PUT /api/subscriptions/amount`, 금액을 비우고 저장하면 원래 값으로 돌아감).
- 감지 신뢰도 60% 이하이거나 해지된 후보는 "삭제"로 목록에서 숨길 수 있다(`PUT /api/subscriptions/hidden`, 같은 MANUAL 행의 `hidden_at`). 메일·거래 데이터는 지우지 않고, 숨긴 뒤 새 결제가 들어오면 다시 나타난다. "숨긴 항목"에서 복원할 수 있다.
- 다음 결제일은 메일에 적힌 날짜를 먼저 쓰고, 없으면 판별한 주기로 예측한다(주기를 모르는 사전 구독은 월 결제로 가정). 이미 지났으면 한 주기씩 미루고 "예상"으로 표시한다.
- 합계는 연간·주간 결제를 한 달 기준으로 바꾼 금액(월 환산)으로 더한다.
- 마지막 결제 이후에 온 해지 메일이 있으면 "해지 예정"(해지일 전) 또는 "해지됨"으로 표시하고 합계에서 뺀다. 해지 후 다시 결제했으면 이용 중으로 본다.
- 결제 예고는 마지막 결제보다 뒤이고 아직 오지 않은 예정일만 보여준다.
- 사전에 없는 이름의 결제 금액이 모두 사전에 있는 서비스의 금액과 같고, 결제가 하나 이상 같은 날(±1일)에 겹치면 같은 서비스로 보고 합친다(예: Apple 영수증의 "카카오톡 톡클라우드"와 카카오 메일의 "카카오 My"). App Store는 구독 만료 24시간 전에 갱신 결제를 하므로 결제일이 하루씩 흔들릴 수 있다.
- 앱마켓 대리 결제(카카오페이 영수증의 "App Store & Apple Music: 10.09 구입 항목", 카드 명세서의 "APPLE.COM/BILL", Google Play)는 어떤 앱의 결제인지 적혀 있지 않아 'App Store'·'Google Play'(카테고리 앱마켓)로 둔다(상품명 속 'Apple Music' 글자로 오인하지 않음). 금액이 모두 같고 결제를 합치면 매월 간격으로 이어지는 사전 구독이 하나뿐이면 그 구독에 합치고(예: 첫 결제 Apple 영수증의 톡클라우드 + 다음 달부터 카카오페이 App Store 결제), 같은 조건의 구독이 둘 이상이면 '서비스 미확인'으로 남긴다. 사전에 없는 가게는 이 규칙에 쓰지 않는다.
- 미확인 결제 확인: 사전에 없는 이름이나 App Store '서비스 미확인' 후보에 '서비스 지정'을 누르면 어떤 서비스인지 고르거나 입력할 수 있다. App Store는 금액별로 지정한다. 지정은 `merchant_mapping`에 사용자별로 저장되고(`PUT /api/subscriptions/mapping`, 서비스명을 비우면 취소), 다음부터 같은 이름(·금액)의 결제가 자동으로 그 서비스로 묶인다. 직접 지정한 서비스는 결제가 한 번뿐이어도 후보로 보인다(신뢰도 +40). 지정한 이름도 정규화한다("아이클라우드" → iCloud).
- ai-service가 꺼져 있으면 정규화·주기 판별을 할 수 없어 안내 문구를 보여준다.
- 이용 빈도: 구독을 눌러 '자주 씀·가끔·거의 안 씀'을 표시한다(`PUT /api/subscriptions/usage`, 같은 MANUAL 행의 `usage_level`).
- 해지 추천(`GET /api/subscriptions/recommendations`, `subscription/RecommendationService.java`): 이용 중인 구독 중 다음을 찾아 구독 목록 맨 위에 보여준다. 대시보드에는 건수와 바로 가기만 보여준다.
  - 거의 안 쓰는 구독: 이용 빈도를 '거의 안 씀'으로 표시한 것. 해지하면 월 환산 금액만큼 아낀다.
  - 다른 구독에 포함: YouTube Premium에 YouTube Music, Google AI Pro에 Google One 저장공간이 포함되어 있어 둘 다 결제 중이면 포함된 쪽.
  - 같은 종류 여러 개: 영상·음악·클라우드·AI·도서 중 같은 카테고리 구독이 2개 이상. '자주 씀'으로 표시한 구독은 남기고(표시가 없으면 가장 비싼 하나를 남긴다고 보고) 아낄 수 있는 최소 금액을 보여준다. 통신·멤버십 등은 서로 다른 혜택이라 보지 않는다.
  - 해지 링크(`subscription/CancelLinks.java`): 계정·구독 관리 페이지로 이어지는 것을 확인한 서비스만 넣었다(Netflix·YouTube·Disney+·Spotify·Apple·Google Play·Google One·Microsoft·Adobe·Dropbox·ChatGPT·Claude 등). App Store·Google Play로 결제한 구독은 앱마켓의 구독 관리 페이지로 연결하고, 주소를 확인하지 못한 서비스는 "앱·웹의 '구독 관리'에서 해지"로 안내한다.

### 캘린더 (수동 등록)
- FullCalendar 월 달력에 결제한 날(메일·CSV), 자동 감지한 구독의 결제 예정일, 직접 등록한 결제일을 구분해 보여준다.
- 날짜를 누르면 그날을 첫 결제일로 구독을 추가하고(서비스명·금액·결제 주기·첫 결제일·카테고리), 일정을 누르면 수정한다. "직접 등록한 구독" 목록에서 수정·삭제할 수 있다.
- `PUT /api/subscriptions/registration`(등록·수정), `DELETE /api/subscriptions/registration?name=`(삭제). `subscriptions` 테이블의 MANUAL 행에 `billing_cycle`·`billing_anchor`로 저장한다. 이름은 정규화해 저장하므로("넷플릭스" → Netflix) 메일·CSV로 감지된 같은 구독과 하나로 합쳐지고, 등록한 금액·주기·결제일이 우선한다. 감지된 구독이 없으면 등록 정보만으로 구독 후보가 된다(신뢰도 99, '직접 등록한 구독').
- 다음 결제일은 첫 결제일부터 주기마다 세어 정한다(1월 31일 매월 → 2월 28일 → 3월 31일). 등록한 구독은 구독 목록·대시보드(이번 달 결제 예정)·지출 분석에도 반영된다. 삭제하면 등록 정보만 지우고 메일·거래 데이터로 감지된 구독은 그대로 남는다.

### 대시보드
- 이상결제 알림: ai-service `POST /anomalies`가 구독별 결제 시계열로 최근 60일 안의 이상결제를 찾는다. 심각도는 확인 필요·주의·알림 세 단계다.
  - 가격 인상·인하: 평소 금액(직전 세 번의 중앙값)과 5% 이상, 100원 이상 차이. 결제 예고 메일의 예정 금액이 다르면 '가격 변경 예정'.
  - 해지 후 결제: 해지 메일을 받은 뒤, 이용 종료일 이후에 결제됨.
  - 무료 체험 후 유료 전환: 제목에 체험·trial이 있는 메일 뒤 45일 안의 첫 결제. 아직 결제 전이면 '체험 종료 후 결제 예정'.
  - 중복 결제: 거래내역 CSV에서 같은 금액이 이틀 안에 두 번. 메일은 같은 영수증이 두 번 들어올 수 있어 보지 않는다.
  - 처음 보는 정기결제·새 구독: 그 출처(메일함·CSV)의 데이터가 첫 결제보다 35일 이상 앞서 있을 때만 판단한다(메일함을 정리했으면 새 구독인지 알 수 없음).
  - 앱마켓 묶음은 여러 앱이 섞여 있어 가격 변동·중복 결제를 보지 않는다.
- `GET /api/dashboard/summary`: 구독 후보로 이번 달 구독 지출(결제 완료 + 이번 달 안에 남은 결제 예정), 이용 중인 구독 개수(해지 예정 별도), 월 환산 구독료, 전월 대비 변화(이번 달 예상 − 지난달 결제), 30일 안의 다가오는 결제를 계산한다.
- 전월 대비 변동 근거(`changes`): 구독마다 지난달 결제 금액과 이번 달 금액(결제 완료 + 이번 달 안에 남은 결제 예정)을 비교해 달라진 구독만 이유와 함께 보여준다(구독 해지·새 구독·지난달 결제 없음·이번 달 결제 없음·금액 변경). 모두 더하면 전월 대비 금액이 되고, 대시보드의 '변동 근거 보기'를 누르면 펼쳐진다.
- 외화 결제(USD 등)는 오늘 환율로 원화로 바꿔 합계에 넣는다(구독 목록의 월 환산 합계도 같음). 환율은 Frankfurter(유럽중앙은행 기준 환율, 무료·API 키 없음, `https://api.frankfurter.dev`)에서 받아 backend가 6시간 동안 기억하고(`subscription/ExchangeRateService.java`), 받지 못하면 마지막 환율을, 한 번도 받지 못했으면 외화를 통화별로 따로 보여준다. 금액 없는 영수증은 직접 입력한 금액이 있으면 그 금액으로 세고, 없으면 "금액 모름"으로 건수만 보여준다.
- 최근 6개월 추이(`trend`): 대시보드에 월별 구독 지출 막대(이번 달은 옅은 색 = 예상)를 보여주고 '지출 분석 보기'로 이어진다.
- 해지 추천 건수(`recommendationCount`): 추천이 있으면 대시보드에 건수와 '구독 목록에서 보기'를 보여준다.

### 지출 분석
- `GET /api/dashboard/spending`: 이번 달을 포함한 최근 6개월의 구독 지출을 월별·카테고리별·서비스별로 나눈다(`subscription/SpendingService.java`). 대상은 구독 후보로 묶인 결제뿐이고(일반 지출 제외), 이번 달은 대시보드와 같이 결제 완료 + 이번 달 안에 남은 결제 예정이라 두 화면의 숫자가 같다.
- 화면: 6개월 합계·월 평균·가장 많이 쓴 카테고리, 카테고리별로 쌓은 월별 막대(마우스를 올리면 카테고리별 금액), 카테고리별 합계·비중(누르면 서비스별 금액과 결제 수). 차트는 Recharts.
- 카테고리는 구독 서비스 사전 기준이고 사전에 없는 서비스는 '기타'다. 차트 색은 카테고리마다 고정(영상·음악·클라우드·AI·생산성·멤버십·도서·통신)이고, 나머지(배달·쇼핑·앱마켓·기타)는 '그 외' 회색으로 묶는다.

### AI 챗봇
Spring AI 수업 연습 브랜치(`spring-week01`~`07`)의 기능을 backend `chat/` 패키지 하나로 합쳤다. 채팅 모델은 Groq `openai/gpt-oss-120b`(OpenAI 호환 API), 임베딩은 로컬 Ollama `bge-m3`, 벡터 DB는 MySQL과 별도인 PostgreSQL+pgvector(`subguard` 스키마)다.
- `POST /api/chat/stream`(SSE): 먼저 `meta` 이벤트(답의 종류·확인 카드·참고 자료·가린 정보)를 보내고 이어서 답변 조각을 보낸다(`chat/ChatService.java`).
  1. 민감정보: "카드번호·계좌번호·비밀번호·주민등록번호·CVC·보안카드·OTP"가 들어간 요청은 LLM을 부르지 않고 안내한다. 남은 카드·계좌·전화·주민번호는 LLM에 보내기 전에 `[카드번호]`처럼 가린다(`config/ChatClientConfig.java`의 Advisor 체인: SafeGuard → Masking → MaxCharLength → SimpleLogger).
  2. 명령 판단: Few-shot 프롬프트 + 구조화 출력으로 문장을 ADD(등록)·CHANGE_AMOUNT(금액 변경)·HIDE(숨기기)·ADVICE(유지·해지 상담)·QUESTION(질문)으로 바꾼다(`chat/CommandService.java`).
  3. 등록·변경·숨기기는 바로 실행하지 않고 확인 카드로 보여준다. "실행"을 누르면 `POST /api/chat/command/apply`가 처리한다. 새 구독 등록은 캘린더 직접 등록과 같은 저장을 쓴다("매달 15일"이면 이번 달 15일이 지났으면 다음 달 15일부터).
  4. 상담은 Step-back(판단 기준을 먼저 만들고, 그 기준과 내 결제 데이터로 답하기)으로 답한다.
  5. 질문은 내 구독 데이터(대시보드와 같은 계산의 이번 달 지출·구독 목록·다가오는 결제·이상결제 알림)와 벡터 DB에서 찾은 자료(서비스별 해지 안내 + 내 결제 요약, topK 5·유사도 0.45 이상, 다른 사용자 결제 문서는 필터로 제외)를 프롬프트에 넣고, 고른 말투(깐깐한 재무설계사·친근한 친구·냉정한 데이터 분석가)와 답변 길이로 실시간 답한다. 내 결제 문서는 데이터가 바뀌면 다음 질문 때 자동으로 다시 넣는다(`chat/RagService.java`).
- Tool Calling: 프롬프트에 늘 넣는 내 데이터는 요약(이번 달 지출·구독 목록·다가오는 결제·알림)이고, 자세한 내용은 AI가 필요할 때 조회 도구를 부른다(`chat/SubscriptionTools.java`, `@Tool`). 도구는 서비스별 결제 내역(`getPaymentHistory`), 최근 6개월 추이·카테고리(`getSpendingTrend`), 해지 추천(`getCancelRecommendations`), 지난달 대비 변동 이유(`getMonthOverMonthChanges`) 네 가지이고 모두 조회 전용이다(등록·변경·숨기기는 확인 카드만). 누구의 데이터인지는 AI가 고르는 도구 입력이 아니라 서버가 넣는 `ToolContext`에만 있어 다른 사용자 데이터를 볼 수 없다. Groq gpt-oss는 도구를 부른 뒤 대화를 다시 보낼 때 추론 내용(`reasoning_content`)이 실리면 400으로 거절해서, `config/ReasoningStrippingToolCallingManager`가 그것만 빼고 보낸다. 서비스를 정하지 않은 상담("뭐 끊으면 좋을까?")은 질문으로 답해 해지 추천 도구를 쓴다.
- 대화 기억: 화면이 대화마다 `conversationId`를 만들어 보내고, backend는 Spring AI Chat Memory(`MessageWindowChatMemory`)로 사용자별 최근 메시지 10개를 서버 메모리에 둔다. 명령 판단과 답변에 이전 대화를 넣어 "그거 해지하려면?", "방금 등록한 거 12000원으로 바꿔줘"처럼 이어서 말할 수 있다. 가린 질문과 AI 답을 기억하되 SafeGuard 단어는 "민감 정보"로 바꾸고(그대로 두면 이후 질문이 모두 막힘) 답은 앞 400자만 둔다. 막힌 질문은 기억하지 않는다. 대화는 화면 바깥 틀(`DashboardLayout`)이 들고 있어 다른 탭에 다녀와도 남고, 새로고침·로그아웃·'새 대화'를 누르면 새 ID가 되어 화면과 서버 기억이 함께 비워진다. 서버를 다시 켜면 기억은 사라진다.
- `POST /api/chat/report/stream`: 최근 6개월 지출 리포트(`chat/ReportService.java`). `POST /api/chat/cancel-mail`: 해지 요청 메일 초안(최근 결제를 내 데이터에서 채우고, 이름은 LLM에 보내지 않고 받은 뒤 채움).
- LLM에는 메일 원문·카드번호를 보내지 않고, 이미 계산된 금액·날짜·서비스 이름만 보낸다. Groq 키 오류·장애는 503, ai-service가 꺼져 있으면 내 데이터 없이 답한다고 안내한다.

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
