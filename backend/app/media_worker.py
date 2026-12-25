from __future__ import annotations

import asyncio
import logging
import os
import socket
from uuid import uuid4

from app.core.config import get_settings
from app.core.database import Database
from psycopg.types.json import Jsonb

from app.worker import claim_one, process_media_video, process_media_image
from app.media.local_diffusion import local_video_models_ready, local_image_models_ready
from app.media.image_providers import configured_image_providers, image_provider_ready
from app.media.audio import piper_voice_ready
from app.media.storyboard import local_storyboard_model_ready

logger = logging.getLogger("sazehban.media_worker")


async def _write_heartbeat(database: Database, worker_id: str):
    video_ready = local_video_models_ready()
    remote_image_enabled = os.getenv("SAZEHBAN_IMAGE_EXTERNAL_ENABLED", "false").lower() == "true"
    image_providers = configured_image_providers()
    image_ready = (remote_image_enabled and image_provider_ready(image_providers)) or local_image_models_ready()
    narration_ready = piper_voice_ready()
    storyboard_ready = local_storyboard_model_ready()
    capabilities = {
        "video": video_ready,
        "image": image_ready,
        "persian_narration": narration_ready,
        "storyboard": storyboard_ready,
        "ambient_music": True,
    }
    media_ready = video_ready or image_ready
    async with database.connection() as connection:
        await connection.execute(
            """INSERT INTO service_heartbeats(
                   worker_id,worker_type,is_ready,capabilities,last_seen
               ) VALUES (%s,'media',%s,%s,now())
               ON CONFLICT (worker_id) DO UPDATE SET
                   is_ready=EXCLUDED.is_ready,
                   capabilities=EXCLUDED.capabilities,
                   last_seen=now()""",
            (worker_id, media_ready, Jsonb(capabilities)),
        )


async def _heartbeat_loop(database: Database, worker_id: str):
    while True:
        try:
            await _write_heartbeat(database, worker_id)
        except Exception:
            logger.exception("Could not publish media worker heartbeat")
        await asyncio.sleep(30)


async def run_media_worker():
    settings = get_settings()
    if not settings.database_url:
        raise RuntimeError("DATABASE_URL is required for the media worker")
    database = Database(settings.database_url, min_size=1, max_size=3)
    await database.open()
    remote_image_enabled = os.getenv("SAZEHBAN_IMAGE_EXTERNAL_ENABLED", "false").lower() == "true"
    image_providers = configured_image_providers()
    image_ready = (remote_image_enabled and image_provider_ready(image_providers)) or local_image_models_ready()
    video_ready = local_video_models_ready()
    worker_id = f"{socket.gethostname()}-media-{uuid4().hex[:8]}"
    logger.info("Media worker started: %s (image=%s, video=%s)", worker_id, image_ready, video_ready)
    heartbeat_task = asyncio.create_task(_heartbeat_loop(database, worker_id))
    try:
        while True:
            processed = False
            async with database.connection() as connection:
                organizations = await (await connection.execute(
                    "SELECT id FROM organizations ORDER BY created_at"
                )).fetchall()
            for item in organizations:
                if image_ready:
                    image_job = await claim_one(database, item["id"], worker_id, "ai_media_image")
                    if image_job:
                        processed = True
                        await process_media_image(database, image_job, settings)
                if video_ready:
                    video_job = await claim_one(database, item["id"], worker_id, "ai_media_video")
                    if video_job:
                        processed = True
                        await process_media_video(database, video_job, settings)
            if not processed:
                await asyncio.sleep(settings.worker_poll_seconds)
    finally:
        heartbeat_task.cancel()
        await asyncio.gather(heartbeat_task, return_exceptions=True)
        async with database.connection() as connection:
            await connection.execute("DELETE FROM service_heartbeats WHERE worker_id=%s", (worker_id,))
        await database.close()


if __name__ == "__main__":
    asyncio.run(run_media_worker())
