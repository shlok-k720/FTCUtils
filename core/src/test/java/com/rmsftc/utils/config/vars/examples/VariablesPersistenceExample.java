package com.rmsftc.utils.config.vars.examples;

import java.io.IOException;

import com.rmsftc.utils.config.vars.InMemoryVarStorage;
import com.rmsftc.utils.config.vars.MatchLockScope;
import com.rmsftc.utils.config.vars.Validator;
import com.rmsftc.utils.config.vars.Var;
import com.rmsftc.utils.config.vars.VarChange;
import com.rmsftc.utils.config.vars.VarChangeSource;
import com.rmsftc.utils.config.vars.VarStorage;
import com.rmsftc.utils.config.vars.VarStorages;
import com.rmsftc.utils.config.vars.Variables;

/**
 * Variables persistence, provenance, and the match lock, in Java.
 * Compile-checked by the test build; not run as a test.
 *
 * <p>The storage swap is the whole robot/sim difference: a file on the
 * robot, in-memory (seeded) in ftcsim. Everything else — load at boot,
 * attributed dashboard tuning, auto-save, locking for the match — is
 * identical.
 */
public final class VariablesPersistenceExample {

    // Named vars register themselves and persist by name.
    private final Var<Double> maxSpeed =
            new Var<>("Max speed", 0.8, Validator.inRange(0.0, 1.0));
    private final Var<Double> shooterKP = new Var<>("Shooter kP", 0.1);

    /** Call once at OpMode init, before anything reads the vars. */
    public void init(boolean sim) throws IOException {
        VarStorage storage;
        if (sim) {
            InMemoryVarStorage memory = VarStorages.inMemory();
            memory.seed("Max speed", 0.6, "ftcsim");
            storage = memory;
        } else {
            storage = VarStorages.file("/sdcard/FIRST/variables.txt");
        }
        Variables.setStorage(storage);
        Variables.setAutoSave(true); // tuning survives a restart
        Variables.load("boot");      // stored values + history, if any
    }

    /** A dashboard tuning write, attributed to whoever made it. */
    public void onDashboardTune(double newMaxSpeed, String who) {
        maxSpeed.set(newMaxSpeed, who, VarChangeSource.DASHBOARD);
        // Auto-save already persisted it; no explicit save needed.
    }

    /** Who changed max speed last, and from what to what? */
    public String lastMaxSpeedChange() {
        VarChange<Double> change = maxSpeed.getLastChange();
        if (change == null) {
            return "never changed";
        }
        return change.getActor() + " via " + change.getSource()
                + ": " + change.getOldValue() + " -> " + change.getNewValue();
    }

    /** Run the match with tuning frozen: every set inside throws. */
    public void runMatch() {
        try (MatchLockScope lock = Variables.acquireMatchLock("opmode", "match")) {
            double speed = maxSpeed.get(); // reads are fine
            double gain = shooterKP.get();
            System.out.println("match at max speed " + speed + ", kP " + gain);
            // maxSpeed.set(0.5) here would throw MatchLockException.
        }
        // Unlocked again: dashboard tuning works.
    }

    public static void main(String[] args) throws IOException {
        VariablesPersistenceExample example = new VariablesPersistenceExample();
        example.init(true);
        example.onDashboardTune(0.7, "shlok");
        System.out.println(example.lastMaxSpeedChange());
        example.runMatch();
    }
}
