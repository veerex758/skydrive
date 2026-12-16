package com.skydive.agent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskLifecycleTest {
    private fun draft() = ManagedTask("task-001", "Prepare a message for review")

    @Test
    fun taskMustFollowTheReviewLifecycleBeforeRunning() {
        val planning = TaskStateMachine.transition(draft(), TaskState.PLANNING)!!
        val review = TaskStateMachine.transition(planning, TaskState.NEEDS_REVIEW)!!
        val approved = TaskStateMachine.approveReviewedPlan(review)!!
        assertTrue(approved.hasCurrentApproval)
        val running = TaskStateMachine.transition(approved, TaskState.RUNNING)!!
        assertEquals(TaskState.RUNNING, running.state)
        val paused = TaskStateMachine.transition(running, TaskState.PAUSED)!!
        assertTrue(paused.hasCurrentApproval)
        assertEquals(TaskState.RUNNING, TaskStateMachine.transition(paused, TaskState.RUNNING)?.state)
    }

    @Test
    fun editingAnApprovedPlanInvalidatesApproval() {
        val review = draft().copy(state = TaskState.NEEDS_REVIEW)
        val approved = TaskStateMachine.approveReviewedPlan(review)!!
        val revised = TaskStateMachine.revisePlan(approved)!!
        assertEquals(TaskState.NEEDS_REVIEW, revised.state)
        assertEquals(2, revised.planRevision)
        assertNull(revised.approvedRevision)
        assertFalse(revised.hasCurrentApproval)
    }

    @Test
    fun illegalTransitionsAreRejected() {
        assertNull(TaskStateMachine.transition(draft(), TaskState.RUNNING))
        assertNull(TaskStateMachine.approveReviewedPlan(draft()))
        assertNull(TaskStateMachine.revisePlan(draft()))
    }

    @Test
    fun terminalStatesCannotBeResumed() {
        val cancelled = draft().copy(state = TaskState.CANCELLED)
        assertNull(TaskStateMachine.transition(cancelled, TaskState.RUNNING))
        assertNull(TaskStateMachine.transition(cancelled, TaskState.PLANNING))
    }
}
