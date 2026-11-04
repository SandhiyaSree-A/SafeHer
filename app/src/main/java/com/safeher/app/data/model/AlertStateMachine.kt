package com.safeher.app.data.model

object AlertStateMachine {

    sealed interface TransitionResult {
        object Valid : TransitionResult
        data class Invalid(val reason: String) : TransitionResult
    }

    fun canAcknowledge(currentStatus: String): Boolean {
        return currentStatus == SosAlert.STATUS_ACTIVE
    }

    fun canResolve(currentStatus: String): Boolean {
        return currentStatus == SosAlert.STATUS_ACTIVE || currentStatus == SosAlert.STATUS_ACKNOWLEDGED
    }

    fun validateTransition(currentStatus: String, targetStatus: String): TransitionResult {
        if (currentStatus == SosAlert.STATUS_RESOLVED) {
            return TransitionResult.Invalid("Resolved alert cannot be transitioned backwards.")
        }
        return when (targetStatus) {
            SosAlert.STATUS_ACKNOWLEDGED -> {
                if (currentStatus == SosAlert.STATUS_ACTIVE) TransitionResult.Valid
                else TransitionResult.Invalid("Only active alerts can be acknowledged. Current: $currentStatus")
            }
            SosAlert.STATUS_RESOLVED -> {
                if (currentStatus == SosAlert.STATUS_ACTIVE || currentStatus == SosAlert.STATUS_ACKNOWLEDGED) {
                    TransitionResult.Valid
                } else {
                    TransitionResult.Invalid("Cannot resolve alert with status: $currentStatus")
                }
            }
            else -> TransitionResult.Invalid("Unsupported target status: $targetStatus")
        }
    }
}

