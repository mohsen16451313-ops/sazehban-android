from __future__ import annotations

import math
import os
from typing import Any

import httpx

from app.ai.router import EngineRequest, EngineResponse, ProviderError, TaskType
from app.core.config import ProviderConfig

_TASK_MAP = {"text": TaskType.TEXT, "code": TaskType.CODE}


class OpenAICompatibleEngine:
    """OpenAI-compatible adapter. Credentials are read from server environment only."""

    def __init__(self, config: ProviderConfig):
        self.provider_key = config.provider_key
        self.priority = config.priority
        self.enabled = config.enabled
        self.organization_id = None
        self.supported_tasks = {_TASK_MAP[name] for name in config.tasks}
        self._config = config
        self._api_key = os.getenv(config.api_key_env, "") if config.api_key_env else ""
        self._client = httpx.AsyncClient(timeout=50.0, follow_redirects=False)

    async def close(self) -> None:
        await self._client.aclose()

    async def estimate_cost_minor(self, request: EngineRequest) -> int:
        input_chars = (sum(len(item.get("content", "")) for item in request.context_messages)
                       if request.context_messages else len(request.prompt))
        input_tokens = max(1, math.ceil(input_chars / 4))
        estimated = (input_tokens * self._config.input_cost_minor_per_1k
                     + request.max_output_tokens * self._config.output_cost_minor_per_1k)
        return math.ceil(estimated / 1000)

    async def execute(self, request: EngineRequest) -> EngineResponse:
        if self._config.auth_required and not self._api_key:
            raise ProviderError("Provider credential is unavailable",
                                retryable=False, code="PROVIDER_NOT_CONFIGURED")
        system = (
            "You are Sazehban, a precise organizational assistant. Reply in the user's "
            "language. Never invent project records, prices, legal facts or live information. "
            "Clearly state uncertainty. Do not claim to have changed business data; actions "
            "require authorized APIs."
        )
        if request.task == TaskType.CODE:
            system += " For code tasks, provide secure maintainable code and explain tests."
        try:
            response = await self._client.post(
                f"{self._config.base_url}/chat/completions",
                headers=({"Authorization": f"Bearer {self._api_key}"}
                         if self._api_key else {}) | {
                             "Content-Type": "application/json",
                             # Reused for retries of the same durable queue job.
                             "Idempotency-Key": request.request_id,
                         },
                json={"model": self._config.model,
                      "messages": ([{"role": "system", "content": system}]
                                   + (list(request.context_messages)
                                      if request.context_messages else
                                      [{"role": "user", "content": request.prompt}])),
                      "max_tokens": request.max_output_tokens},
                timeout=request.timeout_seconds,
            )
        except (httpx.TimeoutException, httpx.NetworkError):
            raise ProviderError("Provider network failure", retryable=True, code="NETWORK_ERROR")
        if (response.status_code in {408, 425, 429} or response.status_code >= 500):
            raise ProviderError("Provider temporarily unavailable", retryable=True,
                                code=f"HTTP_{response.status_code}")
        if response.status_code >= 400:
            raise ProviderError("Provider rejected the request", retryable=False,
                                code=f"HTTP_{response.status_code}")
        try:
            data: dict[str, Any] = response.json()
            content = data["choices"][0]["message"]["content"]
            usage = data.get("usage") or {}
            if not isinstance(content, str) or not content.strip():
                raise ValueError("empty response")
            input_chars = (sum(len(item.get("content", "")) for item in request.context_messages)
                           if request.context_messages else len(request.prompt))
            input_tokens = int(usage.get("prompt_tokens") or math.ceil(input_chars / 4))
            output_tokens = int(usage.get("completion_tokens") or math.ceil(len(content) / 4))
        except (ValueError, KeyError, TypeError, IndexError):
            raise ProviderError("Provider response format is invalid",
                                retryable=False, code="INVALID_RESPONSE")
        actual = math.ceil((input_tokens * self._config.input_cost_minor_per_1k
                            + output_tokens * self._config.output_cost_minor_per_1k) / 1000)
        return EngineResponse(self.provider_key, content, actual, input_tokens, output_tokens)


def configured_engines(configs, *, external_enabled: bool = False, local_enabled: bool = True):
    return [
        OpenAICompatibleEngine(config)
        for config in configs
        if config.enabled and (
            (config.provider_type == "external" and external_enabled)
            or (config.provider_type == "self_hosted" and local_enabled)
        )
    ]
