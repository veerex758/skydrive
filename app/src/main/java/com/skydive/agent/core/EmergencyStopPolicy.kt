package com.skydive.agent.core

/**
 * Fail-closed gate shared by the UI/controller layer.
 * An unreadable persisted safety state must never be treated as permission to run.
 */
object EmergencyStopPolicy {
    fun blocksOperations(
        safetyStateReady: Boolean,
        emergencyStopActive: Boolean
    ): Boolean = !safetyStateReady || emergencyStopActive
}
