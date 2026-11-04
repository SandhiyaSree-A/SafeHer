package com.safeher.app

import com.safeher.app.data.model.AlertStateMachine
import com.safeher.app.data.model.SosAlert

fun main() {
    println("==========================================================")
    println("Running SafeHer AlertStateMachine State Transition Tests")
    println("==========================================================")

    // 1. Can acknowledge only when active
    check(AlertStateMachine.canAcknowledge(SosAlert.STATUS_ACTIVE)) { "Should be able to acknowledge active alert" }
    check(!AlertStateMachine.canAcknowledge(SosAlert.STATUS_ACKNOWLEDGED)) { "Should not re-acknowledge acknowledged alert" }
    check(!AlertStateMachine.canAcknowledge(SosAlert.STATUS_RESOLVED)) { "Should not acknowledge resolved alert" }
    println("✔ PASS: canAcknowledge verification")

    // 2. Can resolve only when active or acknowledged
    check(AlertStateMachine.canResolve(SosAlert.STATUS_ACTIVE)) { "Should be able to resolve active alert" }
    check(AlertStateMachine.canResolve(SosAlert.STATUS_ACKNOWLEDGED)) { "Should be able to resolve acknowledged alert" }
    check(!AlertStateMachine.canResolve(SosAlert.STATUS_RESOLVED)) { "Should not resolve already resolved alert" }
    println("✔ PASS: canResolve verification")

    // 3. Valid forward transitions
    check(AlertStateMachine.validateTransition(SosAlert.STATUS_ACTIVE, SosAlert.STATUS_ACKNOWLEDGED) is AlertStateMachine.TransitionResult.Valid)
    check(AlertStateMachine.validateTransition(SosAlert.STATUS_ACTIVE, SosAlert.STATUS_RESOLVED) is AlertStateMachine.TransitionResult.Valid)
    check(AlertStateMachine.validateTransition(SosAlert.STATUS_ACKNOWLEDGED, SosAlert.STATUS_RESOLVED) is AlertStateMachine.TransitionResult.Valid)
    println("✔ PASS: Forward state transitions (active -> ack, active -> res, ack -> res)")

    // 4. Backwards transitions blocked
    check(AlertStateMachine.validateTransition(SosAlert.STATUS_RESOLVED, SosAlert.STATUS_ACTIVE) is AlertStateMachine.TransitionResult.Invalid)
    check(AlertStateMachine.validateTransition(SosAlert.STATUS_RESOLVED, SosAlert.STATUS_ACKNOWLEDGED) is AlertStateMachine.TransitionResult.Invalid)
    check(AlertStateMachine.validateTransition(SosAlert.STATUS_ACKNOWLEDGED, SosAlert.STATUS_ACKNOWLEDGED) is AlertStateMachine.TransitionResult.Invalid)
    println("✔ PASS: Illegal backwards transitions rejected (resolved cannot be reopened)")

    println("==========================================================")
    println("ALL 4 ALERT STATE MACHINE TESTS PASSED SUCCESSFULLY!")
    println("==========================================================")
}
