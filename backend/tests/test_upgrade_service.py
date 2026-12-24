import asyncio
from datetime import datetime, timedelta, timezone
import pytest
from app.upgrades.service import SandboxResult, UpgradeProposal, UpgradeService, UpgradeState


class Sandbox:
    async def test_patch(self, **kwargs):
        return SandboxResult(True, "all tests passed", "report-1")


class Repository:
    async def apply_patch(self, **kwargs):
        return "isolated-commit-1"
    async def rollback(self, **kwargs):
        return "rollback-commit-1"


class Verifier:
    async def verify(self, **kwargs):
        return kwargs["signed_approval"] == "valid-signature"


class Audit:
    async def write(self, **kwargs):
        return None


def service():
    return UpgradeService(Sandbox(), Repository(), Verifier(), Audit())


def proposal():
    return UpgradeProposal(
        proposal_id="p1", organization_id="org1", base_commit="base123",
        patch=b"sample diff",
        expires_at=datetime.now(timezone.utc) + timedelta(hours=1),
    )


def test_apply_is_blocked_before_owner_approval():
    item = proposal()
    with pytest.raises(PermissionError):
        asyncio.run(service().apply(item))


def test_tests_and_signed_owner_approval_are_required():
    item = proposal()
    svc = service()
    assert asyncio.run(svc.test(item)).passed
    assert item.state == UpgradeState.TEST_PASSED
    with pytest.raises(PermissionError):
        asyncio.run(svc.approve(
            item, owner_id="owner1", signed_approval="bad",
            approved_patch_sha256=item.patch_sha256,
        ))
    asyncio.run(svc.approve(
        item, owner_id="owner1", signed_approval="valid-signature",
        approved_patch_sha256=item.patch_sha256,
    ))
    assert asyncio.run(svc.apply(item)) == "isolated-commit-1"
    assert item.state == UpgradeState.APPLIED


def test_patch_modification_invalidates_proposal():
    item = proposal()
    item.patch = b"changed"
    with pytest.raises(ValueError, match="Patch changed"):
        asyncio.run(service().test(item))
