from fastapi import APIRouter, Request, Response, status

router = APIRouter(tags=["health"])


@router.get("/health/live")
async def liveness() -> dict[str, str]:
    return {"status": "alive", "service": "sazehban-backend"}


@router.get("/health/ready")
async def readiness(request: Request, response: Response) -> dict[str, str]:
    database = getattr(request.app.state, "database", None)
    if database is None:
        response.status_code = status.HTTP_503_SERVICE_UNAVAILABLE
        return {"status": "not_ready", "database": "not_configured", "queue": "not_configured"}
    try:
        async with database.connection() as connection:
            await connection.execute("SELECT version FROM sazehban_schema_version WHERE singleton=TRUE")
            await connection.execute("SELECT 1 FROM background_jobs LIMIT 1")
    except Exception:
        response.status_code = status.HTTP_503_SERVICE_UNAVAILABLE
        return {"status": "not_ready", "database": "unavailable_or_migrations_missing",
                "queue": "unavailable"}
    return {"status": "ready", "database": "connected", "queue": "postgresql_durable"}
