import asyncio

from app.ai.providers import OpenAICompatibleEngine
from app.ai.router import EngineRequest, TaskType
from app.core.config import ProviderConfig


def test_openai_compatible_engine_reuses_request_id_as_idempotency_key(monkeypatch):
    config = ProviderConfig(
        provider_key="gateway",
        base_url="https://gateway.example/v1",
        model="chat-model",
        api_key_env="SAZEHBAN_TEST_GATEWAY_KEY",
        priority=1,
        tasks=("text",),
        input_cost_minor_per_1k=0,
        output_cost_minor_per_1k=0,
    )
    monkeypatch.setenv("SAZEHBAN_TEST_GATEWAY_KEY", "test-secret")
    engine = OpenAICompatibleEngine(config)

    class Response:
        status_code = 200
        def json(self):
            return {
                "choices": [{"message": {"content": "پاسخ آزمایشی"}}],
                "usage": {"prompt_tokens": 2, "completion_tokens": 2},
            }

    class Client:
        async def post(self, url, *, headers, json, timeout):
            assert url == "https://gateway.example/v1/chat/completions"
            assert headers["Authorization"] == "Bearer test-secret"
            assert headers["Idempotency-Key"] == "durable-job-123"
            return Response()

        async def aclose(self):
            return None

    engine._client = Client()
    request = EngineRequest(
        request_id="durable-job-123",
        organization_id="org-1",
        task=TaskType.TEXT,
        prompt="سلام",
        max_cost_minor=10,
        max_output_tokens=32,
    )
    result = asyncio.run(engine.execute(request))
    assert result.output == "پاسخ آزمایشی"
    asyncio.run(engine.close())
