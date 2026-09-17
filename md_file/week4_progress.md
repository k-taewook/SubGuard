# 4주차 진행 기록 — 프로젝트 뼈대 구축

> 작업일: 2026-09-17. 전체 15주 계획은 [subguard_capstone_plan.md](subguard_capstone_plan.md) 참고.

## 목표

저장소 구조 확정, DB 스키마 설계, Spring Boot·React+TS·FastAPI 뼈대 구축, Gmail OAuth2 연동 착수. 발표 데모: ERD + 로그인 화면 + 화면 전환되는 빈 대시보드 레이아웃.

## 만든 것

### backend/ (Spring Boot, Java, Maven)
- 엔티티: `User`, `Subscription`, `PaymentHistory`, `MerchantMapping` (`src/main/java/com/subguard/backend/domain/`)
- 리포지토리: 각 엔티티별 Spring Data JPA 인터페이스 (`.../repository/`)
- 컨트롤러: `HealthController`(`GET /api/health`), `AuthController`(`GET /api/auth/me`)
- `SecurityConfig`: CORS(프론트 `http://localhost:5173` 허용), `/api/health`만 permitAll, 나머지는 인증 필요, Google OAuth2 로그인 활성화
- `application.properties`: DB 접속정보·OAuth2 클라이언트 설정을 전부 환경변수로 주입받도록 구성(비밀번호 하드코딩 없음)

### frontend/ (React + TypeScript, Vite)
- `pages/Login.tsx`: Google 로그인 버튼이 있는 로그인 화면
- `pages/DashboardLayout.tsx`: 사이드바 + 5개 화면(대시보드/구독목록/지출분석/수동등록/AI챗봇) 라우팅
- `pages/Overview.tsx`: 백엔드 `/api/health` 호출해서 연결 상태 표시
- `pages/Subscriptions.tsx`, `Spending.tsx`, `CalendarPage.tsx`, `Chatbot.tsx`: 추후 주차 작업을 위한 자리표시(placeholder) 화면
- `api/client.ts`: 백엔드 호출용 fetch 래퍼, Google 로그인 URL 헬퍼

### ai-service/ (FastAPI, Python)
- `app/main.py`: `/health` 엔드포인트만 있는 최소 스캐폴드. 이후 주차에 NER/시계열/RAG 로직 추가 예정.

### db/schema.sql (MySQL)
- `users`, `subscriptions`, `payment_history`, `merchant_mapping` 4개 테이블 DDL
- 외래키: `subscriptions.user_id → users.id`, `payment_history.user_id → users.id`, `payment_history.subscription_id → subscriptions.id`

### 기타
- 루트 `README.md`(서비스별 실행법), `.gitignore`, `.claude/launch.json`(frontend 미리보기 dev 서버 설정)
- `CLAUDE.md`를 실제 SubGuard 구조(backend/frontend/ai-service/db, Spring Boot·React+TS·FastAPI·MySQL)에 맞게 전면 재작성

## 검증 — 무엇을, 어떻게 확인했나

1. **backend 컴파일**: `./mvnw compile` 통과.
2. **frontend 타입체크/빌드**: `npx tsc --noEmit`, `npm run build` 통과. `npm run dev`로 브라우저에서 로그인 화면과 사이드바 화면 전환 실제 확인.
3. **ai-service import**: 가상환경에서 `python -c "from app.main import app"` 통과.
4. **backend ↔ Docker MySQL 연동 (사용자가 직접 수행)**:
   - 사용자가 Docker Desktop 설치 후 MySQL 컨테이너(`mysql-container`)를 직접 생성.
   - `db/schema.sql`을 컨테이너에 적용 (`docker exec -i mysql-container mysql -u root -pXXXX < db/schema.sql`).
   - `subscriptions.billing_day`를 `TINYINT`로 만들었다가 Hibernate 스키마 검증(`ddl-auto=validate`)에서 `Integer` 필드와 타입 불일치 에러 발생 → `db/schema.sql`과 실제 테이블을 `INT`로 수정해 해결.
   - Google OAuth2 클라이언트 미설정 시 `Client id of registration 'google' must not be empty` 에러로 서버 기동 자체가 막히는 것을 확인 → 임시값(`GOOGLE_CLIENT_ID=temp-id`, `GOOGLE_CLIENT_SECRET=temp-secret`)으로 우회해 기동.
   - 최종적으로 Git Bash에서 `./mvnw spring-boot:run` 실행 후 `curl http://localhost:8080/api/health` → `{"status":"ok"}` 응답 확인 완료.

## 겪었던 문제와 원인 (다음에 비슷한 상황 만나면 참고)

| 증상 | 원인 | 해결 |
|---|---|---|
| `docker exec ... < db/schema.sql`에서 "지정된 경로를 찾을 수 없습니다" | 저장소 폴더가 아닌 다른 위치(`C:\Users\kimka`)에서 실행 | 저장소 폴더로 `cd` 후 재실행 |
| `mysql -u root -p < file` 실행 시 `Access denied` | `-p`가 stdin에서 비밀번호를 받으려 했지만 stdin이 이미 파일로 리다이렉트돼 있어 비밀번호 입력이 불가능했음 | `-p<비밀번호>`처럼 공백 없이 붙여서 전달 |
| `'DB_HOST'은(는) 내부 또는 외부 명령... 아닙니다` | cmd(명령 프롬프트)에서 bash 문법(`VAR=값 명령어`)을 그대로 사용 | Git Bash로 전환해 동일 문법 사용 (cmd라면 `set VAR=값` 별도 라인 필요) |
| Hibernate `Schema validation: wrong column type ... billing_day` | `db/schema.sql`의 `TINYINT`와 엔티티의 `Integer`(기본 매핑 `INTEGER`)가 불일치 | 스키마 파일과 실제 테이블 모두 `INT`로 통일 |
| `Client id of registration 'google' must not be empty` | `GOOGLE_CLIENT_ID`/`GOOGLE_CLIENT_SECRET` 환경변수 미설정 상태에서 OAuth2 클라이언트 등록이 빈 값으로 검증에 걸림 | 5주차 전까지는 임시 문자열로 우회, 5주차에 실제 Google Cloud Console 클라이언트 발급 예정 |

## 남은 것 / 다음 주차로 이월

- Google Cloud Console에서 실제 OAuth2 클라이언트(client ID/secret) 발급 — 사용자 본인 계정으로 직접 진행 필요.
- 네이버메일 IMAP/POP3 연동.
- 위 두 가지는 5주차 작업 범위.
