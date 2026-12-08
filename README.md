# SubGuard

**이메일 영수증과 카드·은행 거래내역으로 내 구독을 자동으로 찾고, 새는 돈과 이상한 결제를 알려 주는 구독 관리 서비스**입니다.

넷플릭스·유튜브·ChatGPT처럼 매달 빠져나가는 구독은 늘어나는데, 결제 알림은 카드사·간편결제·앱스토어마다 흩어져 있어 한눈에 보기 어렵습니다. SubGuard는 **메일함과 거래내역 파일만으로** 구독을 찾아 정리하고, 가격 인상·해지 후 결제·중복 결제를 알려 주며, AI 챗봇으로 "이번 달 구독료 얼마야?" 같은 질문에 답합니다.

> 캡스톤디자인 프로젝트(2026-2학기)입니다. 공식 금융 API(마이데이터) 없이, 누구나 받을 수 있는 영수증 메일과 CSV 파일만 사용합니다.

![대시보드 화면](docs/images/dashboard.png)

## 목차
- [이런 문제를 풉니다](#이런-문제를-풉니다)
- [주요 기능](#주요-기능)
- [화면](#화면)
- [어떻게 동작하나요](#어떻게-동작하나요)
- [시스템 구성과 기술](#시스템-구성과-기술)
- [폴더 구조](#폴더-구조)
- [실행 방법](#실행-방법)
- [처음 써 보기](#처음-써-보기)
- [AI 챗봇과 Spring AI](#ai-챗봇과-spring-ai)
- [보안과 개인정보](#보안과-개인정보)
- [테스트](#테스트)
- [한계와 앞으로 할 일](#한계와-앞으로-할-일)

## 이런 문제를 풉니다

| 문제 | 지금은 | SubGuard |
|---|---|---|
| 구독 결제가 여러 곳에 흩어져 있다 | 카드·간편결제·앱마켓마다 결제 내역이 따로 있다 | 메일 영수증과 카드·은행 CSV를 모아 **구독을 자동으로 찾는다** |
| 가격 인상이나 중복 결제를 모르고 지나친다 | 영수증을 하나하나 확인하지 않는다 | 가격 변동·해지 후 결제·중복 결제를 **알림으로 알려 준다** |
| 안 쓰는 구독이 계속 결제된다 | 해지할 때를 놓치고, 겹치는 구독을 모른다 | 이용 빈도와 겹치는 구독을 보고 **해지를 추천한다** |

## 주요 기능

| 기능 | 하는 일 |
|---|---|
| **메일 수집** | Gmail(Google 로그인 또는 앱 비밀번호)과 네이버 메일에서 결제·구독 영수증만 골라 가져옵니다. |
| **거래내역 CSV** | 은행·카드사에서 내려받은 CSV를 올리면 결제일·가맹점·금액만 저장합니다(EUC-KR·UTF-8 자동 판별). |
| **구독 자동 탐지** | `NETFLIX.COM`·`넷플릭스`처럼 다르게 적힌 이름을 하나로 묶고, 결제 간격으로 매월·매년 같은 주기와 다음 결제일을 찾습니다. |
| **대시보드** | 이번 달 구독 지출, 이용 중인 구독 수, 지난달 대비 변화, 다가오는 결제, 이상결제 알림을 한 화면에 보여 줍니다. |
| **이상결제 알림** | 가격 인상, 해지 후 결제, 무료 체험 후 유료 전환, 중복 결제, 처음 보는 정기결제를 찾아 알려 줍니다. |
| **구독 목록·해지 추천** | 찾은 구독과 근거·신뢰도를 보여 주고, 금액을 직접 고치거나 모르는 결제를 어떤 서비스인지 지정할 수 있습니다. 거의 안 쓰는 구독, 다른 구독에 포함된 구독, 같은 종류 여러 개를 찾아 해지를 추천합니다. |
| **지출 분석** | 최근 6개월 구독 지출을 월별·카테고리별·서비스별로 나눠 차트로 보여 줍니다. |
| **캘린더** | 결제한 날과 결제 예정일을 달력에 표시하고, 메일·CSV에 없는 구독도 직접 등록할 수 있습니다. |
| **AI 챗봇** | 내 구독 데이터로 질문에 답하고("이번 달 구독료 얼마야?"), 해지 방법을 알려 주고, "넷플릭스 9900원 매달 15일에 추가해줘" 같은 명령을 확인 후 실행합니다. |

## 화면

모든 사진은 가짜 데이터로 찍었습니다.

**구독 목록과 해지 추천**: 해지하면 아낄 수 있는 금액과 해지 페이지를 함께 보여 줍니다.

![구독 목록 화면](docs/images/subscriptions.png)

**지출 분석**: 최근 6개월 구독 지출을 카테고리 색으로 나눠 보여 줍니다.

![지출 분석 화면](docs/images/spending.png)

**AI 챗봇**: 내 데이터와 검색한 해지 안내로 답하고, "그거 해지하려면?"처럼 앞 대화를 이어서 알아듣습니다.

![AI 챗봇 화면](docs/images/chatbot.png)

## 어떻게 동작하나요

```mermaid
flowchart LR
    A["① 수집<br/>메일 영수증<br/>은행·카드 CSV"] --> B["② 분류<br/>결제 완료·예고·해지<br/>광고는 제외"]
    B --> C["③ 정보 추출<br/>AI(NER)+규칙으로<br/>가맹점·금액·날짜"]
    C --> D["④ 이름 정리<br/>같은 서비스끼리<br/>하나로 묶기"]
    D --> E["⑤ 판별<br/>결제 주기·다음 결제일<br/>이상결제"]
    E --> F["⑥ 보여 주기<br/>대시보드·구독 목록<br/>지출 분석·캘린더·챗봇"]
```

예를 들어 카드 명세서의 `NAVERPAY*넷플릭스`와 메일의 `[Netflix] 결제 영수증`은 같은 구독으로 묶여 **Netflix · 영상 · 매월 3일 · 17,000원**으로 나타납니다.

## 시스템 구성과 기술

```mermaid
flowchart LR
    U["사용자 브라우저<br/>React + TypeScript"] -->|HTTP·세션| B["backend<br/>Spring Boot + Spring AI"]
    B -->|메일 추출·정규화·이상결제| AI["ai-service<br/>FastAPI (Python)"]
    B --> DB[("MySQL<br/>구독·결제·사용자 입력")]
    B --> V[("pgvector<br/>챗봇 검색 자료")]
    B --> O["Ollama<br/>bge-m3 임베딩"]
    B --> M["메일 서버<br/>Gmail API·IMAP"]
    B --> G["Groq<br/>gpt-oss-120b"]
```

| 영역 | 기술 | 하는 일 |
|---|---|---|
| 화면 | React 19, TypeScript, Vite, Recharts(차트), FullCalendar(달력) | 대시보드·구독 목록·지출 분석·캘린더·챗봇 화면 |
| 서버 | Java 17, Spring Boot 4, Spring Security(Google OAuth2), Spring Data JPA | 로그인, 메일·CSV 수집, 구독 계산, API |
| AI 챗봇 | Spring AI 2.0, Groq `gpt-oss-120b`, Ollama `bge-m3`, PostgreSQL + pgvector | 질문 답변(RAG), 명령 처리, 대화 기억, 조회 도구 |
| AI 서비스 | Python, FastAPI, 한국어 NER 모델(KoELECTRA) | 메일 정보 추출, 가맹점명 정규화, 결제 주기 판별, 이상결제 탐지 |
| 데이터 | MySQL | 사용자, 결제 내역, 메일 요약, 사용자가 고친 값 |

## 폴더 구조

```
SubGuard/
├─ frontend/      React + TypeScript 화면
├─ backend/       Spring Boot API 서버 + AI 챗봇(Spring AI)
├─ ai-service/    FastAPI AI 서비스(정보 추출·정규화·주기·이상결제)
├─ db/            MySQL 스키마(schema.sql)와 마이그레이션
└─ docs/          기능별 동작 규칙(details.md), README 사진
```

## 실행 방법

내 컴퓨터에서 서버 세 개(화면·backend·ai-service)와 MySQL을 켜서 씁니다. 아래 명령은 Windows PowerShell 기준이고, 모두 저장소 최상위(`SubGuard`) 폴더에서 시작합니다.

### 준비물
| 필요한 것 | 용도 | 필수 |
|---|---|---|
| Docker Desktop | MySQL(과 챗봇용 pgvector) 실행 | 필수 |
| Java 17 | backend | 필수 |
| Node.js 22 이상 | 화면 (개발은 24에서 확인) | 필수 |
| Python 3 | ai-service (개발은 3.14에서 확인) | 필수 |
| Groq API 키 | AI 챗봇 | 챗봇을 쓸 때 |
| Ollama | 챗봇의 자료 검색 | 챗봇 자료 검색을 쓸 때 |
| Google Cloud OAuth 클라이언트 | Google 로그인·Gmail 연결 | Google 로그인을 쓸 때 |

> 게스트 로그인과 샘플 CSV만으로도 대부분의 기능을 써 볼 수 있어서, Google 설정 없이 시작해도 됩니다.

### 1. MySQL 켜기
처음 한 번 MySQL 컨테이너를 만들고 스키마를 넣습니다. `<비밀번호>`는 직접 정하세요.
```powershell
docker run -d --name mysql-container -e MYSQL_ROOT_PASSWORD=<비밀번호> -p 3306:3306 mysql:8.0
```
MySQL이 완전히 켜질 때까지 20초쯤 기다린 뒤 실행합니다.
```powershell
Get-Content db/schema.sql -Raw | docker exec -i mysql-container mysql -uroot -p<비밀번호>
```
다음부터는 `docker start mysql-container`만 하면 됩니다. 이미 예전 스키마가 있는 DB라면 `db/migrations/`를 번호 순서대로 적용하세요([자세히](docs/details.md#db-마이그레이션)).

### 2. 설정 파일(.env) 만들기
`backend/.env.example`을 복사해 `backend/.env`를 만들고 값을 채웁니다. `.env`는 git에 올라가지 않습니다.
```powershell
Copy-Item backend/.env.example backend/.env
```
| 이름 | 넣을 값 | 필수 |
|---|---|---|
| `DB_USERNAME`, `DB_PASSWORD` | MySQL 계정(위에서 만들었다면 `root`와 정한 비밀번호) | 필수 |
| `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET` | Google OAuth 클라이언트 값 | Google 로그인 |
| `GROQ_API_KEY` | [Groq 콘솔](https://console.groq.com)에서 발급한 키 | AI 챗봇 |
| `VECTOR_DB_PASSWORD` | pgvector 컨테이너 비밀번호 | 챗봇 자료 검색 |

### 3. ai-service 켜기 (8000번)
```powershell
cd ai-service
python -m venv .venv
.venv\Scripts\Activate.ps1
pip install -r requirements.txt
uvicorn app.main:app --reload --port 8000
```
처음 실행할 때 한국어 NER 모델(약 56MB)을 내려받습니다. 다음부터는 `.venv\Scripts\Activate.ps1`과 `uvicorn ...`만 하면 됩니다. PowerShell이 `Activate.ps1` 실행을 막으면 Git Bash에서 `source .venv/Scripts/activate`로 켜도 됩니다.

### 4. backend 켜기 (8080번)
새 터미널에서 실행합니다.
```powershell
cd backend
./mvnw spring-boot:run
```
`Started BackendApplication`이 보이면 켜진 것입니다. 바로 꺼지면 MySQL이 켜져 있는지, `.env`의 DB 계정이 맞는지 먼저 확인하세요.

### 5. 화면 켜기 (5173번)
새 터미널에서 실행하고 브라우저로 **http://localhost:5173** 에 들어갑니다.
```powershell
cd frontend
npm install
npm run dev
```

### 6. (선택) AI 챗봇 자료 검색 켜기
챗봇은 Groq 키만 있어도 답하지만, 해지 방법 같은 자료 검색(RAG)까지 쓰려면 pgvector와 Ollama가 필요합니다. 꺼져 있으면 챗봇이 자료 검색 없이 답한다고 알려 줍니다.
```powershell
docker run -d --name pgvector -e POSTGRES_PASSWORD=<비밀번호> -p 5432:5432 pgvector/pgvector:pg17
```
[Ollama](https://ollama.com)를 설치한 뒤 임베딩 모델을 받습니다.
```powershell
ollama pull bge-m3
```
pgvector 비밀번호는 `backend/.env`의 `VECTOR_DB_PASSWORD`에 넣습니다.

### 7. (선택) Google 로그인과 Gmail 연결
1. [Google Cloud 콘솔](https://console.cloud.google.com)에서 OAuth 클라이언트(웹 애플리케이션)를 만듭니다.
2. 승인된 리디렉션 URI에 `http://localhost:8080/login/oauth2/code/google`을 등록합니다.
3. 같은 프로젝트에서 **Gmail API**를 사용 설정합니다.
4. 클라이언트 ID와 비밀번호를 `backend/.env`에 넣습니다.

### 켜는 순서 정리
**Docker → `docker start mysql-container pgvector` → Ollama → ai-service → backend → 화면**

## 처음 써 보기
1. http://localhost:5173 에서 **게스트로 시작하기**를 누릅니다(누를 때마다 빈 계정이 새로 생깁니다).
2. **거래내역** 화면에서 샘플 CSV를 올립니다(가짜 데이터).
   - `backend/src/test/resources/transactions/card_sample_utf8.csv`
   - `backend/src/test/resources/transactions/bank_sample_euckr.csv`
3. **대시보드**, **구독 목록**, **지출 분석**, **캘린더**에서 찾은 구독을 확인합니다.
4. **AI 챗봇**에 물어봅니다.
   - "이번 달 구독료 얼마야?"
   - "넷플릭스 해지는 어떻게 해?"
   - "뭐 끊으면 돈 아낄 수 있을까?"
   - "밀리의 서재 9900원 매달 15일에 추가해줘" → 확인 카드에서 **실행**

### 메일 연결하기
| 메일 | 방법 |
|---|---|
| Gmail (Google 로그인) | Google로 로그인할 때 메일 읽기 권한에 동의하면 **메일 수집** 화면에서 가져올 수 있습니다. |
| Gmail (앱 비밀번호) | 게스트도 가능합니다. Google 계정 → 보안 → 2단계 인증 → 앱 비밀번호를 만들어 입력합니다. |
| 네이버 메일 | 네이버 메일 환경설정에서 IMAP을 켜고, 보안설정에서 애플리케이션 비밀번호를 만들어 입력합니다. |

앱 비밀번호는 저장하지 않으며, 시연 뒤에는 삭제하는 것을 권장합니다.

### 같은 네트워크에서 접속하기
같은 와이파이(또는 핫스팟)에 있는 휴대폰·다른 컴퓨터에서 `npm run dev`가 보여 주는 `Network` 주소(`http://내IP:5173`)로 접속할 수 있습니다. 이때는 Google 로그인 대신 게스트 로그인만 보입니다. 암호화되지 않은 연결이라 믿을 수 있는 네트워크에서만 쓰세요.

## AI 챗봇과 Spring AI

챗봇은 Spring AI 수업에서 배운 기능을 하나의 챗봇에 합쳐 만들었습니다(`backend/src/main/java/com/subguard/backend/chat/`).

| 기술 | 챗봇에서 하는 일 |
|---|---|
| ChatClient · 스트리밍 | 모든 AI 호출이 하나의 ChatClient를 거치고, 답을 실시간으로 한 글자씩 보여 줍니다. |
| PromptTemplate | 말투(깐깐한 재무설계사·친근한 친구·냉정한 데이터 분석가), 오늘 날짜, 내 구독 데이터를 지시문에 채웁니다. |
| 구조화 출력 · Few-shot | 문장을 등록·금액 변경·숨기기·상담·질문으로 나눕니다. 데이터를 바꾸는 명령은 **확인 카드**에서 '실행'을 눌러야 처리됩니다. |
| Step-back | "계속 쓸까?" 같은 상담은 판단 기준을 먼저 세우고 내 데이터로 답합니다. |
| RAG (VectorStore) | 서비스별 해지 안내와 내 결제 요약을 pgvector에서 찾아 답에 씁니다. 다른 사용자의 문서는 검색되지 않습니다. |
| Advisor | 민감한 요청은 AI를 부르지 않고 막고, 카드·계좌번호는 가려서 보냅니다. |
| Chat Memory | 최근 대화를 기억해 "그거 해지하려면?"처럼 이어서 물을 수 있습니다. |
| Tool Calling | 결제 내역·6개월 추이·해지 추천·지난달 대비 변동을 AI가 필요할 때 조회합니다(조회 전용). |

**숫자는 AI가 계산하지 않습니다.** 이번 달 지출 같은 숫자는 서버가 대시보드와 같은 코드로 계산한 값을 넣기 때문에, 챗봇과 대시보드의 숫자가 항상 같습니다.

## 보안과 개인정보
- **메일 본문을 저장하지 않습니다.** 정보 추출에만 쓰고, 보낸 사람·제목·짧은 미리보기와 추출한 값(가맹점·금액·날짜)만 저장합니다.
- **앱 비밀번호를 저장하지 않습니다.** 메일을 가져오는 그 순간에만 씁니다.
- **내 데이터만 보입니다.** 모든 API가 로그인한 사용자의 데이터만 다루고, 챗봇의 검색·도구도 본인 데이터만 조회합니다.
- **외부 AI에는 가린 데이터만 보냅니다.** 카드번호 같은 숫자는 가리고, 이미 계산된 금액·날짜·서비스 이름만 보냅니다.
- **비밀값은 저장소에 없습니다.** DB 비밀번호와 API 키는 git에 올라가지 않는 `backend/.env`에 둡니다.
- 세션 쿠키는 `HttpOnly`·`SameSite=Lax`라서 다른 사이트가 로그인 세션을 이용할 수 없습니다.

## 테스트
```powershell
cd backend; ./mvnw test
```
```powershell
cd frontend; npx tsc --noEmit; npm run lint; npm run build
```
```powershell
cd ai-service; .venv\Scripts\Activate.ps1; python -m pytest
```
backend 테스트 중 `BackendApplicationTests`는 MySQL이 켜져 있어야 합니다. 챗봇 테스트는 가짜 AI 모델을 써서 실제 Groq를 부르지 않습니다.

## 한계와 앞으로 할 일
- 탐지 정확도를 실제 데이터로 수치화하지 않았습니다.
- 휴대폰 화면에 맞춘 반응형 화면이 없습니다.
- 내 컴퓨터에서 실행하는 형태라, 밖에서 접속하려면 HTTPS 배포가 필요합니다.
- 챗봇 대화 기억은 서버 메모리에 있어 서버를 다시 켜면 사라집니다.
- 챗봇의 해지 안내 자료는 14개 서비스와 일반 안내 하나뿐입니다.

## 더 자세히
기능마다 어떤 규칙으로 동작하는지(메일 분류 기준, 신뢰도 계산, 이상결제 기준, 해지 추천 규칙 등)는 [docs/details.md](docs/details.md)에 정리했습니다.
