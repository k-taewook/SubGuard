# 한국어 NER 모델(KoELECTRA, 모두의 말뭉치 라벨)을 처음 요청 때 한 번만 불러와 기관명·날짜·수량 개체를 찾는다
import logging
import os
import threading
from dataclasses import dataclass

log = logging.getLogger(__name__)

DEFAULT_MODEL = "Leo97/KoELECTRA-small-v3-modu-ner"
_CHUNK_CHARS = 300
_MIN_SCORE = 0.6

_lock = threading.Lock()
_pipeline = None
_load_failed = False


@dataclass
class NerEntity:
    text: str
    label: str
    start: int
    end: int
    score: float


def _get_pipeline():
    global _pipeline, _load_failed
    if _pipeline is not None or _load_failed:
        return _pipeline
    with _lock:
        if _pipeline is None and not _load_failed:
            try:
                from transformers import pipeline

                _pipeline = pipeline(
                    "token-classification",
                    model=os.environ.get("AI_NER_MODEL", DEFAULT_MODEL),
                    aggregation_strategy="simple",
                )
            except Exception:  # 모델 다운로드·로드 실패 시 규칙 기반만으로 동작한다
                log.exception("NER 모델을 불러오지 못했습니다. 규칙 기반 추출만 사용합니다.")
                _load_failed = True
    return _pipeline


def available() -> bool:
    return _get_pipeline() is not None


def _chunks(text: str, limit: int) -> list[tuple[int, str]]:
    # 모델 입력 길이를 넘지 않도록 줄바꿈·공백에서 끊어 자르고, 원문에서의 시작 위치를 함께 돌려준다
    text = text[:limit]
    chunks: list[tuple[int, str]] = []
    start = 0
    while start < len(text):
        end = min(len(text), start + _CHUNK_CHARS)
        if end < len(text):
            cut = max(text.rfind("\n", start, end), text.rfind(" ", start, end))
            if cut > start:
                end = cut + 1
        chunks.append((start, text[start:end]))
        start = end
    return chunks


def find_entities(text: str, limit: int = 1500) -> list[NerEntity]:
    ner = _get_pipeline()
    if ner is None or not text.strip():
        return []
    entities: list[NerEntity] = []
    for offset, chunk in _chunks(text, limit):
        for item in ner(chunk):
            if item["score"] < _MIN_SCORE:
                continue
            start, end = item["start"] + offset, item["end"] + offset
            entities.append(NerEntity(text[start:end].strip(), item["entity_group"], start, end, float(item["score"])))
    return [e for e in entities if e.text]
