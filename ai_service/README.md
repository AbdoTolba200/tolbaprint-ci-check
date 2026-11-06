# TolbaPrint AI Service (Python)

Python microservice for printer analysis and recommendations.

## Run
```bash
pip install -r requirements.txt
uvicorn app:app --host 0.0.0.0 --port 8787
```

## Endpoints
- `GET /health`
- `POST /analyze`

### Sample payload
```json
{
  "name": "HP LaserJet",
  "brand": "HP",
  "model": "M404dn",
  "status": "SLOW",
  "response_ms": 1800,
  "paper_status": "low",
  "toner_status": "ok",
  "protocols": ["IPP", "RAW", "LPD"],
  "channels": ["LAN", "MDNS"]
}
```
