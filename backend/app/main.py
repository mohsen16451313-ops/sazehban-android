from fastapi import FastAPI

app = FastAPI(
    title="Sazehban Organization AI API",
    version="0.1.0",
    description="Backend bootstrap. Authenticated business APIs are enabled only after security and persistence adapters are configured.",
    docs_url="/docs",
    redoc_url=None,
)


@app.get("/health/live", tags=["health"])
async def liveness() -> dict[str, str]:
    return {"status": "alive", "service": "sazehban-backend"}


@app.get("/health/ready", tags=["health"])
async def readiness() -> dict[str, str]:
    return {"status": "bootstrap-only", "database": "not-configured", "queue": "not-configured"}
