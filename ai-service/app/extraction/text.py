# 메일 본문(HTML 또는 일반 텍스트)을 추출에 쓰기 좋은 평문으로 정리한다
import html
import re
from html.parser import HTMLParser

_HTML_HINT = re.compile(r"<\s*(html|body|div|p|table|tr|td|br|span|a)\b", re.IGNORECASE)
_LINE_TAGS = {"p", "div", "br", "tr", "li", "table", "h1", "h2", "h3", "h4", "h5", "h6"}
_SKIP_TAGS = {"script", "style", "head", "title"}


class _TextCollector(HTMLParser):
    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self.parts: list[str] = []
        self._skip = 0

    def handle_starttag(self, tag: str, attrs) -> None:
        if tag in _SKIP_TAGS:
            self._skip += 1
        elif tag in _LINE_TAGS:
            self.parts.append("\n")
        elif tag == "td":
            # 같은 행의 칸("결제금액" | "17,000원")은 한 줄로 이어 붙여야 키워드 근처 판단이 된다
            self.parts.append(" ")

    def handle_endtag(self, tag: str) -> None:
        if tag in _SKIP_TAGS:
            self._skip = max(0, self._skip - 1)
        elif tag in _LINE_TAGS:
            self.parts.append("\n")

    def handle_data(self, data: str) -> None:
        if not self._skip:
            self.parts.append(data)


def to_plain(text: str | None, limit: int = 4000) -> str:
    if not text:
        return ""
    if _HTML_HINT.search(text):
        collector = _TextCollector()
        collector.feed(text)
        text = "".join(collector.parts)
    else:
        text = html.unescape(text)
    text = text.replace("\xa0", " ").replace("​", "")
    lines = (re.sub(r"[ \t]+", " ", line).strip() for line in text.splitlines())
    return "\n".join(line for line in lines if line)[:limit]
