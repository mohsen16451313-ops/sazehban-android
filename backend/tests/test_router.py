import asyncio
import pytest
from app.ai.router import BudgetExceeded, EngineRequest, EngineResponse, EngineRouter, OutputLimitExceeded, ProviderError, TaskType


class Audit:
    def __init__(self):
        self.events = []
    async def record(self, event):
        self.events.append(event)


class FakeEngine:
    def __init__(self, key, priority, *, fail=False, estimate=1, actual=1, output_tokens=3):
        self.provider_key = key
        self.priority = priority
        self.enabled = True
        self.organization_id = None
        self.supported_tasks = {TaskType.TEXT}
        self.fail = fail
        self.estimate = estimate
        self.actual = actual
        self.output_tokens = output_tokens
        self.called = 0
    async def estimate_cost_minor(self, request):
        return self.estimate
    async def execute(self, request):
        self.called += 1
        if self.fail:
            raise ProviderError("temporary", retryable=True, code="TEMP")
        return EngineResponse(self.provider_key, "ok", self.actual, 2, self.output_tokens)


def make_request(max_cost=10, max_tokens=100):
    return EngineRequest("r1", "org1", TaskType.TEXT, "hello", max_cost, max_tokens)


def test_router_falls_back_after_retryable_failure():
    audit = Audit()
    first = FakeEngine("first", 1, fail=True)
    second = FakeEngine("second", 2)
    result = asyncio.run(EngineRouter([second, first], audit).dispatch(make_request()))
    assert result.provider_key == "second"
    assert first.called == second.called == 1


def test_router_skips_provider_over_estimated_budget():
    audit = Audit()
    expensive = FakeEngine("expensive", 1, estimate=50)
    affordable = FakeEngine("affordable", 2, estimate=5)
    result = asyncio.run(EngineRouter([expensive, affordable], audit).dispatch(make_request()))
    assert result.provider_key == "affordable"
    assert expensive.called == 0


def test_router_stops_on_actual_cost_breach():
    audit = Audit()
    overrun = FakeEngine("overrun", 1, estimate=2, actual=11)
    fallback = FakeEngine("fallback", 2)
    with pytest.raises(BudgetExceeded):
        asyncio.run(EngineRouter([overrun, fallback], audit).dispatch(make_request()))
    assert fallback.called == 0


def test_router_stops_on_output_token_limit_breach():
    audit = Audit()
    oversized = FakeEngine("oversized", 1, output_tokens=20)
    fallback = FakeEngine("fallback", 2)
    with pytest.raises(OutputLimitExceeded):
        asyncio.run(EngineRouter([oversized, fallback], audit).dispatch(make_request(max_tokens=10)))
    assert fallback.called == 0
