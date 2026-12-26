"""Policy-aware multi-provider AI routing. Secrets stay outside this module."""
from __future__ import annotations

import asyncio
from dataclasses import dataclass
from enum import Enum
from typing import Any, Protocol, Sequence


class TaskType(str, Enum):
    TEXT = "text"
    CODE = "code"
    MEDIA_IMAGE = "media_image"
    MEDIA_VIDEO = "media_video"
    MEDIA_AUDIO = "media_audio"
    MATH = "math"


@dataclass(frozen=True)
class EngineRequest:
    request_id: str
    organization_id: str
    task: TaskType
    prompt: str
    max_cost_minor: int
    max_output_tokens: int
    timeout_seconds: float = 45.0
    context_messages: tuple[dict[str, str], ...] = ()


@dataclass(frozen=True)
class EngineResponse:
    provider_key: str
    output: Any
    actual_cost_minor: int
    input_tokens: int = 0
    output_tokens: int = 0


@dataclass(frozen=True)
class EngineFailure:
    provider_key: str
    task: str
    status: str
    error_code: str


class RouterError(RuntimeError):
    pass


class NoEligibleEngine(RouterError):
    pass


class BudgetExceeded(RouterError):
    pass


class OutputLimitExceeded(RouterError):
    pass


class ProviderError(RouterError):
    def __init__(self, message: str, *, retryable: bool, code: str = "PROVIDER_ERROR"):
        super().__init__(message)
        self.retryable = retryable
        self.code = code


class EngineAdapter(Protocol):
    provider_key: str
    priority: int
    enabled: bool
    organization_id: str | None
    supported_tasks: set[TaskType]

    async def estimate_cost_minor(self, request: EngineRequest) -> int: ...
    async def execute(self, request: EngineRequest) -> EngineResponse: ...


class AuditSink(Protocol):
    async def record(self, event: EngineFailure | dict[str, Any]) -> None: ...


class EngineRouter:
    """Routes to tenant-eligible engines with budget checks and bounded fallback.

    Only explicitly retryable provider failures permit fallback. Authorization,
    validation, output-limit and budget errors are terminal. Prompt content is
    deliberately excluded from audit events.
    """

    def __init__(
        self, engines: Sequence[EngineAdapter], audit: AuditSink,
        *, max_concurrency: int = 4,
    ) -> None:
        if max_concurrency < 1:
            raise ValueError("max_concurrency must be positive")
        self._engines = tuple(engines)
        self._audit = audit
        self._semaphore = asyncio.Semaphore(max_concurrency)

    async def dispatch(self, request: EngineRequest) -> EngineResponse:
        if not request.request_id or not request.organization_id:
            raise ValueError("request_id and organization_id are required")
        if not request.prompt.strip():
            raise ValueError("prompt cannot be empty")
        if request.max_cost_minor < 0 or request.max_output_tokens < 1:
            raise ValueError("invalid request budget")

        candidates = sorted(
            (engine for engine in self._engines
             if engine.enabled
             and request.task in engine.supported_tasks
             and engine.organization_id in (None, request.organization_id)),
            key=lambda engine: engine.priority,
        )
        if not candidates:
            raise NoEligibleEngine(f"No enabled engine supports {request.task.value}")

        last_error: ProviderError | None = None
        eligible_count = 0

        for engine in candidates:
            estimate = await engine.estimate_cost_minor(request)
            if estimate < 0:
                raise RouterError("Provider returned an invalid cost estimate")
            if estimate > request.max_cost_minor:
                await self._audit.record({
                    "request_id": request.request_id,
                    "organization_id": request.organization_id,
                    "provider_key": engine.provider_key,
                    "task": request.task.value,
                    "status": "SKIPPED_BUDGET",
                    "estimated_cost_minor": estimate,
                })
                continue

            eligible_count += 1
            try:
                async with self._semaphore:
                    result = await asyncio.wait_for(
                        engine.execute(request), timeout=request.timeout_seconds
                    )
                if result.provider_key != engine.provider_key:
                    raise RouterError("Provider identity mismatch")
                if result.actual_cost_minor < 0:
                    raise RouterError("Provider returned an invalid actual cost")
                if result.actual_cost_minor > request.max_cost_minor:
                    await self._audit.record({
                        "request_id": request.request_id,
                        "organization_id": request.organization_id,
                        "provider_key": engine.provider_key,
                        "task": request.task.value,
                        "status": "BUDGET_BREACH",
                        "actual_cost_minor": result.actual_cost_minor,
                    })
                    raise BudgetExceeded("Actual provider cost exceeded request cap")
                if result.output_tokens > request.max_output_tokens:
                    await self._audit.record({
                        "request_id": request.request_id,
                        "organization_id": request.organization_id,
                        "provider_key": engine.provider_key,
                        "task": request.task.value,
                        "status": "OUTPUT_LIMIT_BREACH",
                        "output_tokens": result.output_tokens,
                    })
                    raise OutputLimitExceeded("Provider exceeded output token limit")

                await self._audit.record({
                    "request_id": request.request_id,
                    "organization_id": request.organization_id,
                    "provider_key": engine.provider_key,
                    "task": request.task.value,
                    "status": "SUCCESS",
                    "actual_cost_minor": result.actual_cost_minor,
                    "input_tokens": result.input_tokens,
                    "output_tokens": result.output_tokens,
                })
                return result

            except asyncio.TimeoutError:
                last_error = ProviderError("Provider timed out", retryable=True, code="TIMEOUT")
            except ProviderError as exc:
                last_error = exc
                if not exc.retryable:
                    await self._audit.record(EngineFailure(
                        engine.provider_key, request.task.value, "FAILED", exc.code
                    ))
                    raise
            except (BudgetExceeded, OutputLimitExceeded):
                raise

            await self._audit.record(EngineFailure(
                engine.provider_key, request.task.value, "FAILED",
                last_error.code if last_error else "UNKNOWN",
            ))

        if eligible_count == 0:
            raise BudgetExceeded("No provider fits the request cost limit")
        raise last_error or NoEligibleEngine("No provider completed the request")
