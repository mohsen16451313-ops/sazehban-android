from __future__ import annotations

from contextlib import asynccontextmanager
from typing import AsyncIterator
from uuid import UUID

from psycopg.rows import dict_row
from psycopg_pool import AsyncConnectionPool


class Database:
    def __init__(self, database_url: str, *, min_size: int = 1, max_size: int = 10):
        self.pool = AsyncConnectionPool(
            conninfo=database_url, min_size=min_size, max_size=max_size,
            kwargs={"row_factory": dict_row}, open=False,
        )

    async def open(self) -> None:
        await self.pool.open(wait=True)

    async def close(self) -> None:
        await self.pool.close()

    @asynccontextmanager
    async def connection(self, organization_id: UUID | str | None = None) -> AsyncIterator:
        async with self.pool.connection() as connection:
            async with connection.transaction():
                if organization_id is not None:
                    await connection.execute(
                        "SELECT set_config('app.organization_id', %s, true)",
                        (str(organization_id),),
                    )
                yield connection

    async def ping(self) -> bool:
        async with self.pool.connection() as connection:
            row = await (await connection.execute("SELECT 1 AS ok")).fetchone()
            return bool(row and row["ok"] == 1)
