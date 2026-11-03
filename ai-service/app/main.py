# NER/시계열/RAG 등 AI 파이프라인을 담당하는 FastAPI 서비스 진입점
import threading
from contextlib import asynccontextmanager
from datetime import date, datetime
from decimal import Decimal

from fastapi import FastAPI
from pydantic import BaseModel

from app.anomaly import detector as anomaly
from app.extraction import ner
from app.extraction.extractor import extract
from app.normalize.normalizer import normalize
from app.periodicity.detector import detect


@asynccontextmanager
async def lifespan(_: FastAPI):
    # 첫 추출 요청이 모델 로드를 기다리지 않도록 시작할 때 백그라운드에서 NER 모델을 불러둔다
    threading.Thread(target=ner.available, daemon=True).start()
    yield


app = FastAPI(title="SubGuard AI Service", lifespan=lifespan)


class ExtractRequest(BaseModel):
    sender: str | None = None
    subject: str | None = None
    body: str | None = None
    receivedAt: datetime | None = None


class EntityResponse(BaseModel):
    text: str
    label: str
    start: int
    end: int
    source: str


class ExtractResponse(BaseModel):
    merchant: str | None
    merchantSource: str | None
    amount: float | None
    currency: str | None
    billedOn: date | None
    billedOnSource: str | None
    nextBillingOn: date | None
    mailType: str
    mailTypeEvidence: str | None
    text: str
    entities: list[EntityResponse]
    nerAvailable: bool


@app.get("/health")
def health() -> dict[str, str]:
    return {"status": "ok"}


# 메일 본문은 추출에만 쓰고 저장하거나 로그에 남기지 않는다
@app.post("/extract")
def extract_mail(request: ExtractRequest) -> ExtractResponse:
    result = extract(request.sender, request.subject, request.body, request.receivedAt)
    return ExtractResponse(
        merchant=result.merchant,
        merchantSource=result.merchantSource,
        amount=float(result.amount) if result.amount is not None else None,
        currency=result.currency,
        billedOn=result.billedOn,
        billedOnSource=result.billedOnSource,
        nextBillingOn=result.nextBillingOn,
        mailType=result.mailType,
        mailTypeEvidence=result.mailTypeEvidence,
        text=result.text,
        entities=[EntityResponse(**vars(e)) for e in result.entities],
        nerAvailable=result.nerAvailable,
    )


class NormalizeRequest(BaseModel):
    names: list[str]


class NormalizedNameResponse(BaseModel):
    raw: str
    normalized: str
    category: str | None
    subscription: bool
    method: str


class NormalizeResponse(BaseModel):
    results: list[NormalizedNameResponse]


# 가맹점명 목록을 받아 같은 서비스끼리 같은 대표 이름으로 묶는다(입력 순서 그대로 반환)
@app.post("/normalize")
def normalize_names(request: NormalizeRequest) -> NormalizeResponse:
    return NormalizeResponse(results=[NormalizedNameResponse(**vars(r)) for r in normalize(request.names)])


class PaymentSeries(BaseModel):
    key: str
    dates: list[date]


class PeriodicityRequest(BaseModel):
    series: list[PaymentSeries]


class PeriodicityResponseItem(BaseModel):
    key: str
    cycle: str | None
    intervalDays: float | None
    intervals: int
    matched: int
    regularity: float
    nextOn: date | None


class PeriodicityResponse(BaseModel):
    results: list[PeriodicityResponseItem]


# 서비스별 결제 날짜 목록을 받아 결제 주기와 다음 결제일을 판별한다(입력 순서 그대로 반환)
@app.post("/periodicity")
def periodicity(request: PeriodicityRequest) -> PeriodicityResponse:
    return PeriodicityResponse(
        results=[PeriodicityResponseItem(**vars(detect(s.key, s.dates))) for s in request.series])


class AnomalyPayment(BaseModel):
    date: date
    amount: Decimal | None = None
    currency: str | None = None
    source: str
    origin: str


class AnomalyCancellation(BaseModel):
    received: date
    endsOn: date
    trial: bool = False


class AnomalySubscription(BaseModel):
    name: str
    category: str | None = None
    known: bool = False
    status: str = "ACTIVE"
    cycle: str | None = None
    payments: list[AnomalyPayment] = []
    rawPayments: list[AnomalyPayment] = []
    cancellations: list[AnomalyCancellation] = []
    trialMails: list[date] = []
    scheduledAmount: Decimal | None = None
    scheduledOn: date | None = None


class AnomalyRequest(BaseModel):
    today: date
    coverage: dict[str, date] = {}
    subscriptions: list[AnomalySubscription]


class AnomalyAlert(BaseModel):
    name: str
    type: str
    severity: str
    date: date
    title: str
    detail: str
    amount: float | None
    previousAmount: float | None
    currency: str | None


class AnomalyResponse(BaseModel):
    alerts: list[AnomalyAlert]


# 구독별 결제 시계열과 해지·체험 메일 날짜로 이상결제를 찾는다(심각한 것·최근 것 먼저)
@app.post("/anomalies")
def anomalies(request: AnomalyRequest) -> AnomalyResponse:
    subs = [anomaly.Subscription(
        name=s.name, category=s.category, known=s.known, status=s.status, cycle=s.cycle,
        payments=[anomaly.Payment(**p.model_dump()) for p in s.payments],
        rawPayments=[anomaly.Payment(**p.model_dump()) for p in s.rawPayments],
        cancellations=[anomaly.Cancellation(**c.model_dump()) for c in s.cancellations],
        trialMails=s.trialMails, scheduledAmount=s.scheduledAmount, scheduledOn=s.scheduledOn)
        for s in request.subscriptions]
    found = anomaly.detect(subs, request.today, request.coverage)
    return AnomalyResponse(alerts=[AnomalyAlert(
        name=a.name, type=a.type, severity=a.severity, date=a.date, title=a.title, detail=a.detail,
        amount=float(a.amount) if a.amount is not None else None,
        previousAmount=float(a.previousAmount) if a.previousAmount is not None else None,
        currency=a.currency) for a in found])
