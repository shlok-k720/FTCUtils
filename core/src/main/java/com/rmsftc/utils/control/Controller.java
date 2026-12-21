package com.rmsftc.utils.control;


import com.rmsftc.utils.math.MathOperand;

import java.util.function.DoubleSupplier;

/**
 * A control law: given a setpoint and a measured input, produce an output
 * (for a motor, a power). Controllers compose with {@link #add},
 * {@link #sum(Controller...)} and friends, so a velocity loop is just a
 * PIDF controller plus a feedforward controller:
 *
 * <pre>
 * Controller velocity = Controller.sum(
 *         Controller.pidf(0.001, 0.0, 0.0, 0.0),
 *         Controller.feedforward(0.05, 1.0 / 2800.0, 0.0));
 * // in the loop, with the loop's dt in seconds:
 * double power = velocity.evaluate(targetTicksPerSecond, measuredTicksPerSecond, dtSeconds);
 * </pre>
 *
 * <p>Prefer the dt-aware {@link #evaluate(double, double, double)} in a
 * loop: the integral, derivative, and feedforward-acceleration terms then
 * use the dt you pass (deterministic, testable with a fake clock) instead
 * of measuring wall-clock time between calls. The two-argument
 * {@link #evaluate(double, double)} keeps the old behavior for those
 * terms (dt from {@link System#nanoTime()}), and stateless controllers
 * behave identically either way.
 */
@FunctionalInterface
public interface Controller extends MathOperand<Controller> {
    double evaluate(double setpoint, double input);

    /**
     * Evaluates with an explicit time step (seconds) since the previous
     * evaluation. Stateful terms (integral, derivative, feedforward
     * acceleration) use {@code dtSeconds}; a non-finite or non-positive dt
     * means "no time passed" for those terms (no integral growth, no
     * derivative/acceleration kick). The default implementation ignores dt
     * and delegates to {@link #evaluate(double, double)}; compositions
     * built by this interface forward dt (and {@link #reset()}) to every
     * part.
     */
    default double evaluate(double setpoint, double input, double dtSeconds) {
        return evaluate(setpoint, input);
    }

    default double getError(double setpoint, double input) {
        return setpoint - input;
    }

    /**
     * Evaluates from the error alone, when there is no setpoint/input
     * pair (Pedro Pathing's {@code calculate(error)}): the error is
     * {@code setpoint - input}, so this is {@code evaluate(error, 0)}.
     */
    default double evaluate(double error) {
        return evaluate(error, 0.0);
    }

    /**
     * Evaluates with the measured input's velocity (Pedro Pathing's
     * {@code calculate(target, error, velocity)}), so a derivative term
     * can use {@code -kD * velocity} instead of differentiating the
     * error itself. Separate from the dt overload — same arity,
     * different meaning. Default ignores velocity; compositions and
     * the derivative term forward/use it.
     */
    default double evaluateWithVelocity(double setpoint, double input, double velocity) {
        return evaluate(setpoint, input);
    }

    /** Clears any state (integral, previous error/setpoint). Stateless controllers ignore this. */
    default void reset() {}

    Controller zero = constant(0.0);
    Controller setpoint = (setpoint, input) -> setpoint;
    Controller error = proportional(1.0);
    Controller negError = proportional(-1.0);

    static Controller constant(double constant) {
        return (setpoint, input) -> constant;
    }

    static Controller constant(DoubleSupplier constant) {
        return (setpoint, input) -> constant.getAsDouble();
    }

    static Controller proportional(DoubleSupplier kP) {
        return (setpoint, input) -> kP.getAsDouble() * (setpoint - input);
    }

    static Controller proportional(double kP) {
        return proportional(() -> kP);
    }

    /**
     * SVA feedforward: {@code kS * sign(setpoint) + kV * setpoint
     * + kA * d(setpoint)/dt}. For a velocity loop the setpoint is the
     * target velocity (ticks/sec), so {@code kS} overcomes static
     * friction, {@code kV} is roughly {@code 1 / freeSpeedTicksPerSecond},
     * and {@code kA} adds power while the target itself is ramping. The
     * output is a power. At a zero setpoint the {@code kS} term is zero
     * (no push at rest). The acceleration term needs a dt: pass it via
     * {@link #evaluate(double, double, double)} (first call, and any call
     * with dt &le; 0, has zero acceleration); the two-argument evaluate
     * measures dt from the wall clock instead.
     */
    static Controller feedforward(DoubleSupplier kS, DoubleSupplier kV, DoubleSupplier kA) {
        return new TimedController() {
            double previousSetpoint = 0.0;
            boolean hasPreviousSetpoint = false;

            private double output(double setpoint, double acceleration) {
                return kS.getAsDouble() * Math.signum(setpoint)
                        + kV.getAsDouble() * setpoint
                        + kA.getAsDouble() * acceleration;
            }

            @Override
            public double evaluate(double setpoint, double input) {
                findDt(setpoint, input);
                double acceleration = hasPreviousSetpoint && dt > 0.0
                        ? (setpoint - previousSetpoint) / dt : 0.0;
                previousSetpoint = setpoint;
                hasPreviousSetpoint = true;
                return output(setpoint, acceleration);
            }

            @Override
            public double evaluate(double setpoint, double input, double dtSeconds) {
                double acceleration = 0.0;
                if (hasPreviousSetpoint && Double.isFinite(dtSeconds) && dtSeconds > 0.0) {
                    acceleration = (setpoint - previousSetpoint) / dtSeconds;
                    previousSetpoint = setpoint;
                } else if (!hasPreviousSetpoint) {
                    previousSetpoint = setpoint;
                    hasPreviousSetpoint = true;
                }
                // dt <= 0: keep the previous setpoint, so the change is
                // still seen (over the next real dt) instead of being lost.
                return output(setpoint, acceleration);
            }

            @Override
            public void reset() {
                super.reset();
                previousSetpoint = 0.0;
                hasPreviousSetpoint = false;
            }
        };
    }

    static Controller feedforward(double kS, double kV, double kA) {
        return feedforward(() -> kS, () -> kV, () -> kA);
    }

    // Compositions are real Controllers (not lambdas) so dt and reset()
    // reach every part: a summed PIDF + feedforward must reset its
    // integral when the sum is reset, and must see the loop dt.

    @Override
    default Controller add(Controller other) {
        Controller self = this;
        return new Controller() {
            @Override public double evaluate(double setpoint, double input) {
                return self.evaluate(setpoint, input) + other.evaluate(setpoint, input);
            }
            @Override public double evaluate(double setpoint, double input, double dtSeconds) {
                return self.evaluate(setpoint, input, dtSeconds)
                        + other.evaluate(setpoint, input, dtSeconds);
            }
            @Override public double evaluateWithVelocity(double setpoint, double input, double velocity) {
                return self.evaluateWithVelocity(setpoint, input, velocity)
                        + other.evaluateWithVelocity(setpoint, input, velocity);
            }
            @Override public void reset() { self.reset(); other.reset(); }
        };
    }

    @Override
    default Controller subtract(Controller other) {
        Controller self = this;
        return new Controller() {
            @Override public double evaluate(double setpoint, double input) {
                return self.evaluate(setpoint, input) - other.evaluate(setpoint, input);
            }
            @Override public double evaluate(double setpoint, double input, double dtSeconds) {
                return self.evaluate(setpoint, input, dtSeconds)
                        - other.evaluate(setpoint, input, dtSeconds);
            }
            @Override public double evaluateWithVelocity(double setpoint, double input, double velocity) {
                return self.evaluateWithVelocity(setpoint, input, velocity)
                        - other.evaluateWithVelocity(setpoint, input, velocity);
            }
            @Override public void reset() { self.reset(); other.reset(); }
        };
    }

    @Override
    default Controller multiply(Controller other) {
        Controller self = this;
        return new Controller() {
            @Override public double evaluate(double setpoint, double input) {
                return self.evaluate(setpoint, input) * other.evaluate(setpoint, input);
            }
            @Override public double evaluate(double setpoint, double input, double dtSeconds) {
                return self.evaluate(setpoint, input, dtSeconds)
                        * other.evaluate(setpoint, input, dtSeconds);
            }
            @Override public double evaluateWithVelocity(double setpoint, double input, double velocity) {
                return self.evaluateWithVelocity(setpoint, input, velocity)
                        * other.evaluateWithVelocity(setpoint, input, velocity);
            }
            @Override public void reset() { self.reset(); other.reset(); }
        };
    }

    @Override
    default Controller divide(Controller other) {
        Controller self = this;
        return new Controller() {
            @Override public double evaluate(double setpoint, double input) {
                return self.evaluate(setpoint, input) / other.evaluate(setpoint, input);
            }
            @Override public double evaluate(double setpoint, double input, double dtSeconds) {
                return self.evaluate(setpoint, input, dtSeconds)
                        / other.evaluate(setpoint, input, dtSeconds);
            }
            @Override public double evaluateWithVelocity(double setpoint, double input, double velocity) {
                return self.evaluateWithVelocity(setpoint, input, velocity)
                        / other.evaluateWithVelocity(setpoint, input, velocity);
            }
            @Override public void reset() { self.reset(); other.reset(); }
        };
    }

    @Override
    default Controller remainder(Controller other) {
        Controller self = this;
        return new Controller() {
            @Override public double evaluate(double setpoint, double input) {
                return self.evaluate(setpoint, input) % other.evaluate(setpoint, input);
            }
            @Override public double evaluate(double setpoint, double input, double dtSeconds) {
                return self.evaluate(setpoint, input, dtSeconds)
                        % other.evaluate(setpoint, input, dtSeconds);
            }
            @Override public double evaluateWithVelocity(double setpoint, double input, double velocity) {
                return self.evaluateWithVelocity(setpoint, input, velocity)
                        % other.evaluateWithVelocity(setpoint, input, velocity);
            }
            @Override public void reset() { self.reset(); other.reset(); }
        };
    }

    default Controller negate() {
        Controller self = this;
        return new Controller() {
            @Override public double evaluate(double setpoint, double input) {
                return -self.evaluate(setpoint, input);
            }
            @Override public double evaluate(double setpoint, double input, double dtSeconds) {
                return -self.evaluate(setpoint, input, dtSeconds);
            }
            @Override public double evaluateWithVelocity(double setpoint, double input, double velocity) {
                return -self.evaluateWithVelocity(setpoint, input, velocity);
            }
            @Override public void reset() { self.reset(); }
        };
    }

    default Controller abs() {
        Controller self = this;
        return new Controller() {
            @Override public double evaluate(double setpoint, double input) {
                return Math.abs(self.evaluate(setpoint, input));
            }
            @Override public double evaluate(double setpoint, double input, double dtSeconds) {
                return Math.abs(self.evaluate(setpoint, input, dtSeconds));
            }
            @Override public double evaluateWithVelocity(double setpoint, double input, double velocity) {
                return Math.abs(self.evaluateWithVelocity(setpoint, input, velocity));
            }
            @Override public void reset() { self.reset(); }
        };
    }

    default Controller times(double scalar) {
        Controller self = this;
        return new Controller() {
            @Override public double evaluate(double setpoint, double input) {
                return scalar * self.evaluate(setpoint, input);
            }
            @Override public double evaluate(double setpoint, double input, double dtSeconds) {
                return scalar * self.evaluate(setpoint, input, dtSeconds);
            }
            @Override public double evaluateWithVelocity(double setpoint, double input, double velocity) {
                return scalar * self.evaluateWithVelocity(setpoint, input, velocity);
            }
            @Override public void reset() { self.reset(); }
        };
    }

    static Controller sum(Controller... controllers) {
        Controller[] parts = controllers.clone();
        return new Controller() {
            @Override public double evaluate(double setpoint, double input) {
                double sum = 0.0;
                for (Controller controller : parts) {
                    sum += controller.evaluate(setpoint, input);
                }
                return sum;
            }
            @Override public double evaluate(double setpoint, double input, double dtSeconds) {
                double sum = 0.0;
                for (Controller controller : parts) {
                    sum += controller.evaluate(setpoint, input, dtSeconds);
                }
                return sum;
            }
            @Override public double evaluateWithVelocity(double setpoint, double input, double velocity) {
                double sum = 0.0;
                for (Controller controller : parts) {
                    sum += controller.evaluateWithVelocity(setpoint, input, velocity);
                }
                return sum;
            }
            @Override public void reset() {
                for (Controller controller : parts) controller.reset();
            }
        };
    }

    static Controller multiply(Controller... controllers) {
        Controller[] parts = controllers.clone();
        return new Controller() {
            @Override public double evaluate(double setpoint, double input) {
                double product = 1.0;
                for (Controller controller : parts) {
                    product *= controller.evaluate(setpoint, input);
                }
                return product;
            }
            @Override public double evaluate(double setpoint, double input, double dtSeconds) {
                double product = 1.0;
                for (Controller controller : parts) {
                    product *= controller.evaluate(setpoint, input, dtSeconds);
                }
                return product;
            }
            @Override public double evaluateWithVelocity(double setpoint, double input, double velocity) {
                double product = 1.0;
                for (Controller controller : parts) {
                    product *= controller.evaluateWithVelocity(setpoint, input, velocity);
                }
                return product;
            }
            @Override public void reset() {
                for (Controller controller : parts) controller.reset();
            }
        };
    }

    // ----------------------- Timed Controllers -----------------------

    abstract class TimedController implements Controller {
        double previousTime;
        double dt;

        public double findDt(double target, double error) {
            if (previousTime == 0) {
                previousTime = System.nanoTime();
                dt = 0;
                return 0;
            }
            // One capture: reading nanoTime() twice (once for dt, once for
            // previousTime) measured a shorter interval than the real one.
            long now = System.nanoTime();
            dt = (now - previousTime) * 1e-9;
            previousTime = now;
            return 0;
        }

        /** A usable explicit dt, or 0 for non-finite / non-positive. */
        static double usableDt(double dtSeconds) {
            return Double.isFinite(dtSeconds) && dtSeconds > 0.0 ? dtSeconds : 0.0;
        }

        @Override
        public void reset() {
            previousTime = 0;
            dt = 0;
        }
    }

    static Controller integral(
            DoubleSupplier kI, DoubleSupplier iZone, DoubleSupplier decay, DoubleSupplier maxI) {
        return new TimedController() {
            double integral = 0;

            private double accumulate(double setpoint, double input, double stepDt) {
                // The interface contract is evaluate(setpoint, input): the
                // integral accumulates the ERROR (setpoint - input), not the
                // raw input. Integrating the input meant the I-term never
                // grew with a zero input, so it could not correct
                // steady-state error.
                double error = setpoint - input;
                if (stepDt > 0.0 && Math.abs(error) < iZone.getAsDouble()) {
                    integral *= decay.getAsDouble();
                    integral += error * stepDt;
                    double cap = maxI.getAsDouble();
                    integral = Math.max(-cap, Math.min(cap, integral));
                }
                return kI.getAsDouble() * integral;
            }

            @Override
            public double evaluate(double setpoint, double input) {
                findDt(setpoint, input);
                return accumulate(setpoint, input, dt);
            }

            @Override
            public double evaluate(double setpoint, double input, double dtSeconds) {
                return accumulate(setpoint, input, usableDt(dtSeconds));
            }

            @Override
            public void reset() {
                super.reset();
                integral = 0;
            }
        };
    }

    static Controller integral(double kI, double iZone, double decay, double maxI) {
        return integral(() -> kI, () -> iZone, () -> decay, () -> maxI);
    }

    static Controller integral(DoubleSupplier kI) {
        return integral(kI, () -> Double.POSITIVE_INFINITY, () -> 1.0, () -> Double.POSITIVE_INFINITY);
    }
    static Controller integral(double kI) {
        return integral(() -> kI);
    }

    static Controller derivative(DoubleSupplier kD) {
        return new TimedController() {
            double prevError = 0;
            boolean firstUpdate = true;

            @Override
            public double evaluate(double setpoint, double input) {
                // Differentiate the ERROR, per the interface contract.
                // Differentiating the raw input instead made the D-term
                // respond to measurement changes with the wrong sign.
                double error = setpoint - input;
                findDt(setpoint, input);

                if (dt <= 1e-4 || firstUpdate) {
                    firstUpdate = false;
                    prevError = error;
                    return 0;
                }
                double output = kD.getAsDouble() * (error - prevError) / dt;
                prevError = error;
                return output;
            }

            @Override
            public double evaluate(double setpoint, double input, double dtSeconds) {
                double error = setpoint - input;
                double stepDt = usableDt(dtSeconds);
                if (firstUpdate) {
                    firstUpdate = false;
                    prevError = error;
                    return 0;
                }
                if (stepDt == 0.0) {
                    // No time passed: no derivative, and keep prevError so
                    // the change is still seen over the next real dt.
                    return 0;
                }
                double output = kD.getAsDouble() * (error - prevError) / stepDt;
                prevError = error;
                return output;
            }

            @Override
            public double evaluateWithVelocity(double setpoint, double input, double velocity) {
                // d(error)/dt = -d(input)/dt for a fixed setpoint.
                return -kD.getAsDouble() * velocity;
            }

            @Override
            public void reset() {
                super.reset();
                prevError = 0;
                firstUpdate = true;
            }
        };
    }

    static Controller derivative(double kD) {
        return derivative(() -> kD);
    }

    static Controller pid(DoubleSupplier p, DoubleSupplier i, DoubleSupplier d) {
        return sum(proportional(p), integral(i), derivative(d));
    }

    static Controller pid(double p, double i, double d) {
        return pid(() -> p, () -> i, () -> d);
    }

    static Controller pidf(DoubleSupplier p, DoubleSupplier i, DoubleSupplier d, DoubleSupplier f) {
        return sum(proportional(p), integral(i), derivative(d), constant(f));
    }

    static Controller pidf(double p, double i, double d, double f) {
        return pidf(() -> p, () -> i, () -> d, () -> f);
    }

    /**
     * A velocity loop with gains {@code kP} (proportional), {@code kV}
     * (velocity feedforward), {@code kS} (static friction) — Pedro
     * Pathing's {@code pvs}. Returns this library's
     * {@link VelocityController}, so gravity/copy/gain Vars come with it.
     */
    static VelocityController pvs(double kP, double kV, double kS) {
        return new VelocityController(c -> {
            c.p.set(kP);
            c.kV.set(kV);
            c.kS.set(kS);
        });
    }


    // ----------------------- Controller Composition -----------------------

    static PiecewiseController piecewise(Controller base) {
        if (base instanceof PiecewiseController) return (PiecewiseController) base;
        return new PiecewiseController(base);
    }

    default PiecewiseController piecewise() {
        return piecewise(this);
    }

    default PiecewiseController with(Controller other, double threshold) {
        return piecewise().put(threshold, other);
    }
}
