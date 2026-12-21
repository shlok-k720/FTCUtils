package com.rmsftc.utils.ballistics.examples

import com.rmsftc.utils.ballistics.CurrentShot
import com.rmsftc.utils.ballistics.degrees
import com.rmsftc.utils.ballistics.feet
import com.rmsftc.utils.ballistics.inches
import com.rmsftc.utils.ballistics.isMatch
import com.rmsftc.utils.ballistics.shadowShooter
import com.rmsftc.utils.estimation.PoseVelocity
import com.rmsftc.utils.math.Pose
import kotlin.math.PI

/**
 * Shadow-mode wiring, in Kotlin. Compile-checked by the test build;
 * not run as a test. Same pattern as the Java example: existing
 * shot code keeps driving, the solver only observes and logs the
 * delta. Placeholder numbers — measure yours.
 */
class ShooterShadowExampleKt {

    private val shadow = shadowShooter {
        config {
            launchHeight(1.0.feet)
            targetHeight(38.0.inches)
            fixedLaunchAngle(64.0.degrees)
            launchOffsetInches(6.0, 0.0)
            velocityScale(1.0) // calibrate from shadow logs
            commandedVelocityBoundsInchesPerSecond(0.0, 420.0)
        }
        velocityToleranceInchesPerSecond(5.0)
        headingToleranceDegrees(1.0)
        logIntervalMillis(250)
    }

    /**
     * Call every loop with what your existing code is commanding.
     * Returns a telemetry line; drives nothing.
     */
    fun loop(
        robotPose: Pose,
        robotVelocity: PoseVelocity,
        currentCommandedInchesPerSecond: Double,
    ): String {
        val current = CurrentShot.velocityAndHeading(
            currentCommandedInchesPerSecond, robotPose.heading(),
        )
        val comparison = shadow.observe(robotPose, robotVelocity, 132.0, 132.0, current)
        // Existing aim/spin code goes here, untouched.
        return if (comparison.isMatch) {
            "shadow: solver agrees (${comparison.summary()})"
        } else {
            "shadow: solver differs (${comparison.summary()})"
        }
    }

    /** End-of-session evidence: did the solver agree with trusted shots? */
    fun sessionSummary(): String = shadow.stats().toString()
}

fun main() {
    val example = ShooterShadowExampleKt()
    println(example.loop(Pose(60.0, 60.0, PI / 4), PoseVelocity.zero(), 300.0))
    println(example.loop(Pose(60.0, 60.0, PI / 4), PoseVelocity(0.0, 30.0, 0.0), 300.0))
    println(example.sessionSummary())
}
