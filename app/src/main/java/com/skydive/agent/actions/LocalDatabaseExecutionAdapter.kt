package com.skydive.agent.actions

import com.skydive.agent.core.ApprovedLocalStepResult
import com.skydive.agent.core.TaskRepository

/**
 * Local database work is delegated to one Room transaction in TaskRepository.
 * That transaction validates the stored approval, emergency stop, step/dependency
 * state, idempotency receipt, encrypted insert and task/audit update together.
 */
class LocalDatabaseExecutionAdapter(
    private val repository: TaskRepository
) {
    suspend fun executeApproved(taskId: String, stepId: String): ApprovedLocalStepResult =
        repository.executeApprovedLocalNote(taskId, stepId)
}
