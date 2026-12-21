package com.rmsftc.utils.ftc.hardware;

/**
 * How a {@link ServoEx} turns its stored target into a command each
 * {@link ServoEx#update(double)}. Built-ins: {@link #STANDARD} (go to a
 * position 0..1, the servo's own loop does the work),
 * {@link #CONTINUOUS} (spin at a power -1..1), and {@link #POSITION}
 * (closed-loop position through the {@code PositionController}, for a
 * continuous servo with an external encoder, or a standard servo with
 * position feedback). Custom modes implement this interface and register
 * with {@link ServoModes#register} (globally) or
 * {@link ServoEx#registerMode} (one servo), exactly like
 * {@link MotorMode}.
 *
 * <p>A mode only <em>computes</em> the command; it still goes through
 * the servo's limiter and write cache. Return non-finite to write
 * nothing this loop.
 */
@FunctionalInterface
public interface ServoMode {
    /** Command is the clamped target position (0..1) from {@link ServoEx#setPosition}. */
    ServoMode STANDARD = new ServoMode() {
        @Override public double compute(ServoEx servo, double dtSeconds) {
            return servo.getTargetPosition();
        }
        @Override public String name() { return "STANDARD"; }
        @Override public String toString() { return "ServoMode.STANDARD"; }
    };

    /** Command is the target power (-1..1) from {@link ServoEx#setPower}. */
    ServoMode CONTINUOUS = new ServoMode() {
        @Override public double compute(ServoEx servo, double dtSeconds) {
            return servo.getTargetPower();
        }
        @Override public String name() { return "CONTINUOUS"; }
        @Override public String toString() { return "ServoMode.CONTINUOUS"; }
    };

    /**
     * Closed-loop position: position controller evaluated at the
     * (limit-clamped) target against measured position, both in sensor
     * units. On a continuous servo the output is power. On a standard
     * servo the output is a correction in servo-fraction units added
     * to the current commanded fraction (hardware position) — never
     * sensor units plus power. Entering resets the controller.
     */
    ServoMode POSITION = new ServoMode() {
        @Override public double compute(ServoEx servo, double dtSeconds) {
            double target = servo.getTargetPosition();
            double out = servo.getPositionController()
                    .evaluate(target, servo.getPosition(), dtSeconds);
            return servo.isContinuous() ? out : servo.hardwarePosition() + out;
        }
        @Override public String name() { return "POSITION"; }
        @Override public void onEnter(ServoEx servo) {
            servo.getPositionController().reset();
        }
        @Override public String toString() { return "ServoMode.POSITION"; }
    };

    /**
     * Closed-loop velocity (continuous servo + position sensor):
     * velocity controller at target vs measured velocity, output power.
     * Entering resets the controller.
     */
    ServoMode VELOCITY = new ServoMode() {
        @Override public double compute(ServoEx servo, double dtSeconds) {
            return servo.getVelocityController()
                    .evaluate(servo.getTargetVelocity(), servo.getVelocity(), dtSeconds);
        }
        @Override public String name() { return "VELOCITY"; }
        @Override public void onEnter(ServoEx servo) {
            servo.getVelocityController().reset();
        }
        @Override public String toString() { return "ServoMode.VELOCITY"; }
    };

    static ServoMode of(String name, ServoMode mode) {
        java.util.Objects.requireNonNull(name, "name");
        java.util.Objects.requireNonNull(mode, "mode");
        return new ServoMode() {
            @Override public double compute(ServoEx servo, double dtSeconds) {
                return mode.compute(servo, dtSeconds);
            }
            @Override public String name() { return name; }
            @Override public void onEnter(ServoEx servo) { mode.onEnter(servo); }
            @Override public void onExit(ServoEx servo) { mode.onExit(servo); }
            @Override public String toString() { return "ServoMode[" + name + "]"; }
        };
    }

    default ServoMode withName(String name) { return of(name, this); }

    /** Command for this loop, before limiter/cache. */
    double compute(ServoEx servo, double dtSeconds);

    default String name() { return "CUSTOM"; }

    default void onEnter(ServoEx servo) {}

    default void onExit(ServoEx servo) {}
}
