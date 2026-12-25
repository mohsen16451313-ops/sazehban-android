import asyncio
from types import SimpleNamespace
from uuid import uuid4

from app.worker import load_chat_history


def test_chat_history_excludes_the_current_user_turn():
    organization_id = uuid4()
    conversation_id = uuid4()
    current_job_id = uuid4()
    captured = {}

    # The SQL orders newest-first; load_chat_history reverses rows for the model.
    rows = [
        {"role_key": "assistant", "content": "پاسخ قبلی"},
        {"role_key": "user", "content": "پرسش قبلی"},
    ]

    class Connection:
        async def execute(self, query, params):
            captured["query"] = query
            captured["params"] = params
            async def fetchall():
                return rows
            return SimpleNamespace(fetchall=fetchall)

    class Context:
        async def __aenter__(self):
            return Connection()

        async def __aexit__(self, *args):
            return False

    class Database:
        def connection(self, tenant_id):
            assert tenant_id == organization_id
            return Context()

    result = asyncio.run(load_chat_history(
        Database(), organization_id, conversation_id, current_job_id
    ))

    assert "metadata->>'job_id' IS DISTINCT FROM %s" in captured["query"]
    assert captured["params"] == (organization_id, conversation_id, str(current_job_id))
    assert result == (
        {"role": "user", "content": "پرسش قبلی"},
        {"role": "assistant", "content": "پاسخ قبلی"},
    )
