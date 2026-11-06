from fastapi import FastAPI
from pydantic import BaseModel, Field
from typing import List

app = FastAPI(title="TolbaPrint AI Analyzer", version="0.1.0")


class PrinterInput(BaseModel):
    name: str = ""
    brand: str = ""
    model: str = ""
    status: str = ""
    response_ms: int = 0
    paper_status: str = ""
    toner_status: str = ""
    protocols: List[str] = Field(default_factory=list)
    channels: List[str] = Field(default_factory=list)


class AnalysisResult(BaseModel):
    risk_score: int
    health_grade: str
    recommended_protocol_order: List[str]
    recommendations: List[str]


def risk(printer: PrinterInput) -> int:
    score = 0
    if printer.status.upper() == "OFFLINE":
        score += 40
    if printer.status.upper() == "SLOW":
        score += 25
    if printer.response_ms > 1500:
        score += 25
    if printer.paper_status.lower() in {"empty", "low"}:
        score += 20
    if printer.toner_status.lower() in {"empty", "low"}:
        score += 20
    if "IPP" not in [p.upper() for p in printer.protocols]:
        score += 8
    return min(score, 100)


def grade(score: int) -> str:
    if score <= 20:
        return "A"
    if score <= 40:
        return "B"
    if score <= 60:
        return "C"
    if score <= 80:
        return "D"
    return "E"


def protocol_order(printer: PrinterInput) -> List[str]:
    protocols = [p.upper() for p in printer.protocols]
    ordered = []
    if "IPP" in protocols:
        ordered.append("IPP")
    if "RAW" in protocols:
        ordered.append("RAW")
    if "LPD" in protocols:
        ordered.append("LPD")
    if "BLUETOOTH" in [c.upper() for c in printer.channels]:
        ordered.insert(0, "BLUETOOTH")
    return ordered or ["RAW"]


def tips(printer: PrinterInput, score: int) -> List[str]:
    out = []
    if printer.paper_status.lower() in {"empty", "low"}:
        out.append("Check tray levels before printing and force manual source selection.")
    if printer.toner_status.lower() in {"empty", "low"}:
        out.append("Switch to mono/draft until toner is replaced.")
    if printer.response_ms > 1500:
        out.append("Prefer RAW if IPP latency is high.")
    if "WIFI_DIRECT" in [c.upper() for c in printer.channels]:
        out.append("Keep peer close and disable battery saver for stable Wi-Fi Direct sessions.")
    if score >= 70:
        out.append("Run full diagnostics and rescan capabilities before sending bulk jobs.")
    if not out:
        out.append("Printer is healthy. Keep current protocol defaults.")
    return out


@app.get("/health")
def health():
    return {"ok": True, "service": "TolbaPrint AI Analyzer"}


@app.post("/analyze", response_model=AnalysisResult)
def analyze(printer: PrinterInput):
    score = risk(printer)
    return AnalysisResult(
        risk_score=score,
        health_grade=grade(score),
        recommended_protocol_order=protocol_order(printer),
        recommendations=tips(printer, score),
    )
