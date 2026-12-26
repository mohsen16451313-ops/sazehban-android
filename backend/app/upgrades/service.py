"""Hash-bound owner-approved upgrade workflow; no in-process self-modification."""
from __future__ import annotations

from dataclasses import dataclass
from datetime import datetime, timezone
from enum import Enum
from hashlib import sha256
from typing import Protocol


class UpgradeState(str, Enum):
    PROPOSED = "PROPOSED"
    TESTING = "TESTING"
    TEST_PASSED = "TEST_PASSED"
    APPROVED = "APPROVED"
    APPLIED = "APPLIED"
    REJECTED = "REJECTED"
    ROLLED_BACK = "ROLLED_BACK"


@dataclass
class UpgradeProposal:
    proposal_id: str
    organization_id: str
    base_commit: str
    patch: bytes
    expires_at: datetime
    state: UpgradeState = UpgradeState.PROPOSED
    patch_sha256: str = ""
    approved_by: str | None = None
    applied_commit: str | None = None
    rollback_commit: str | None = None

    def __post_init__(self) -> None:
        if len(self.patch) > 1_000_000:
            raise ValueError("Patch exceeds 1 MB proposal limit")
        if not self.proposal_id or not self.organization_id or not self.base_commit:
            raise ValueError("Proposal identity and base commit are required")
        self.patch_sha256 = sha256(self.patch).hexdigest()


@dataclass(frozen=True)
class SandboxResult:
    passed: bool
    summary: str
    test_report_ref: str | None = None


class SandboxRunner(Protocol):
    async def test_patch(self, *, base_commit: str, patch: bytes,
                         timeout_seconds: int) -> SandboxResult: ...


class RepositoryAdapter(Protocol):
    async def apply_patch(self, *, base_commit: str, patch: bytes,
                          expected_patch_sha256: str) -> str: ...
    async def rollback(self, *, applied_commit: str, base_commit: str) -> str: ...


class OwnerApprovalVerifier(Protocol):
    async def verify(self, *, organization_id: str, owner_id: str,
                     proposal_id: str, patch_sha256: str,
                     signed_approval: str) -> bool: ...


class UpgradeAudit(Protocol):
    async def write(self, *, organization_id: str, actor_id: str | None,
                    action: str, proposal_id: str, metadata: dict) -> None: ...


class UpgradeService:
    def __init__(self, sandbox: SandboxRunner, repository: RepositoryAdapter,
                 verifier: OwnerApprovalVerifier, audit: UpgradeAudit) -> None:
        self._sandbox = sandbox
        self._repository = repository
        self._verifier = verifier
        self._audit = audit

    @staticmethod
    def _assert_unexpired(proposal: UpgradeProposal) -> None:
        if datetime.now(timezone.utc) >= proposal.expires_at:
            raise ValueError("Upgrade proposal has expired")

    @staticmethod
    def _assert_patch_unchanged(proposal: UpgradeProposal) -> None:
        if sha256(proposal.patch).hexdigest() != proposal.patch_sha256:
            raise ValueError("Patch changed after proposal creation")

    async def test(self, proposal: UpgradeProposal) -> SandboxResult:
        if proposal.state != UpgradeState.PROPOSED:
            raise ValueError("Only a new proposal can be tested")
        self._assert_unexpired(proposal)
        self._assert_patch_unchanged(proposal)
        proposal.state = UpgradeState.TESTING
        result = await self._sandbox.test_patch(
            base_commit=proposal.base_commit, patch=proposal.patch,
            timeout_seconds=900,
        )
        proposal.state = UpgradeState.TEST_PASSED if result.passed else UpgradeState.REJECTED
        await self._audit.write(
            organization_id=proposal.organization_id, actor_id=None,
            action="UPGRADE_TEST_PASSED" if result.passed else "UPGRADE_TEST_FAILED",
            proposal_id=proposal.proposal_id,
            metadata={"patch_sha256": proposal.patch_sha256,
                      "test_report_ref": result.test_report_ref},
        )
        return result

    async def approve(self, proposal: UpgradeProposal, *, owner_id: str,
                      signed_approval: str, approved_patch_sha256: str) -> None:
        self._assert_unexpired(proposal)
        self._assert_patch_unchanged(proposal)
        if proposal.state != UpgradeState.TEST_PASSED:
            raise PermissionError("Passing sandbox tests are required")
        if approved_patch_sha256 != proposal.patch_sha256:
            raise PermissionError("Approval does not match the proposed patch")
        valid = await self._verifier.verify(
            organization_id=proposal.organization_id, owner_id=owner_id,
            proposal_id=proposal.proposal_id, patch_sha256=proposal.patch_sha256,
            signed_approval=signed_approval,
        )
        if not valid:
            raise PermissionError("Owner approval signature is invalid")
        proposal.approved_by = owner_id
        proposal.state = UpgradeState.APPROVED
        await self._audit.write(
            organization_id=proposal.organization_id, actor_id=owner_id,
            action="UPGRADE_APPROVED", proposal_id=proposal.proposal_id,
            metadata={"patch_sha256": proposal.patch_sha256},
        )

    async def apply(self, proposal: UpgradeProposal) -> str:
        self._assert_unexpired(proposal)
        self._assert_patch_unchanged(proposal)
        if proposal.state != UpgradeState.APPROVED or not proposal.approved_by:
            raise PermissionError("Explicit owner approval is required")
        commit = await self._repository.apply_patch(
            base_commit=proposal.base_commit, patch=proposal.patch,
            expected_patch_sha256=proposal.patch_sha256,
        )
        proposal.applied_commit = commit
        proposal.state = UpgradeState.APPLIED
        await self._audit.write(
            organization_id=proposal.organization_id, actor_id=proposal.approved_by,
            action="UPGRADE_APPLIED", proposal_id=proposal.proposal_id,
            metadata={"applied_commit": commit, "patch_sha256": proposal.patch_sha256},
        )
        return commit

    async def rollback(self, proposal: UpgradeProposal, *, actor_id: str) -> str:
        if proposal.state != UpgradeState.APPLIED or not proposal.applied_commit:
            raise ValueError("Only an applied proposal can be rolled back")
        rollback_commit = await self._repository.rollback(
            applied_commit=proposal.applied_commit, base_commit=proposal.base_commit,
        )
        proposal.rollback_commit = rollback_commit
        proposal.state = UpgradeState.ROLLED_BACK
        await self._audit.write(
            organization_id=proposal.organization_id, actor_id=actor_id,
            action="UPGRADE_ROLLED_BACK", proposal_id=proposal.proposal_id,
            metadata={"rollback_commit": rollback_commit},
        )
        return rollback_commit
