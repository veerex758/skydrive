package com.skydive.agent.core

enum class ApprovalStatus {
    PENDING,
    APPROVED,
    REJECTED
}

data class ProposalStep(
    val title: String,
    val description: String
)

data class ActionProposal(
    val title: String,
    val userRequest: String,
    val steps: List<ProposalStep>,
    val status: ApprovalStatus
)
