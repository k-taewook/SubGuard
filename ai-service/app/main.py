# NER/시계열/RAG 등 AI 파이프라인을 담당하는 FastAPI 서비스 진입점
from fastapi import FastAPI

app = FastAPI(title="SubGuard AI Service")


@app.get("/health")
def health() -> dict[str, str]:
    return {"status": "ok"}
