package com.skydive.agent.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ActionProposalTest {
    @Test
    fun proposalCanStartPending() {
        val proposal = ActionProposal(
            title = "Test",
            userRequest = "Open settings",
            steps = listOf(ProposalStep("Review", "Show the proposed plan")),
            status = ApprovalStatus.PENDING
        )
        assertEquals(ApprovalStatus.PENDING, proposal.status)
        assertEquals(1, proposal.steps.size)
    }
}
