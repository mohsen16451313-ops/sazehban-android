from __future__ import annotations

from contextlib import asynccontextmanager
import os

from fastapi import FastAPI

from app.api.auth import router as auth_router
from app.api.chat import router as chat_router
from app.api.health import router as health_router
from app.api.engines import router as engines_router
from app.api.audit import router as audit_router
from app.api.org_admin import router as organization_admin_router
from app.api.accounting import router as accounting_router
from app.api.sales import router as sales_router
from app.api.media import router as media_router
from app.core.config import Settings, get_settings
from app.core.database import Database


def create_app(settings: Settings | None = None) -> FastAPI:
    configured = settings or get_settings()

    @asynccontextmanager
    async def lifespan(application: FastAPI):
        database = None
        if configured.database_url:
            database = Database(configured.database_url)
            await database.open()
        application.state.database = database
        application.state.settings = configured
        try:
            yield
        finally:
            if database is not None:
                await database.close()

    docs_enabled = os.getenv("SAZEHBAN_ENABLE_API_DOCS", "false").lower() == "true"
    application = FastAPI(
        title="Sazehban Organization AI API",
        version="0.2.0",
        description="Tenant-aware API for Sazehban AI conversations and business services.",
        docs_url="/docs" if docs_enabled else None,
        redoc_url=None,
        openapi_url="/openapi.json" if docs_enabled else None,
        lifespan=lifespan,
    )
    application.include_router(health_router)
    application.include_router(auth_router)
    application.include_router(chat_router)
    application.include_router(engines_router)
    application.include_router(audit_router)
    application.include_router(organization_admin_router)
    application.include_router(accounting_router)
    application.include_router(sales_router)
    application.include_router(media_router)
    return application


app = create_app()
