from __future__ import annotations

import asyncio
import logging
import socket
from uuid import uuid4

from app.core.config import get_settings
from app.core.database import Database
from app.worker import claim_one, process_media_video

logger = logging.getLogger("sazehban.media_worker")


async def run_media_worker():
    settings = get_settings()
    if not settings.database_url:
        raise RuntimeError("DATABASE_URL is required for the media worker")
    database = Database(settings.database_url, min_size=1, max_size=3)
    await database.open()
    worker_id = f"{socket.gethostname()}-media-{uuid4().hex[:8]}"
    logger.info("Local GPU media worker started: %s", worker_id)
    try:
        while True:
            processed = False
            async with database.connection() as connection:
                organizations = await (await connection.execute(
                    "SELECT id FROM organizations ORDER BY created_at"
                )).fetchall()
            for item in organizations:
                job = await claim_one(database, item["id"], worker_id, "ai_media_video")
                if job:
                    processed = True
                    await process_media_video(database, job, settings)
            if not processed:
                await asyncio.sleep(settings.worker_poll_seconds)
    finally:
        await database.close()


if __name__ == "__main__":
    asyncio.run(run_media_worker())
