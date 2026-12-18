package com.rmsftc.utils.test.hardware;

/** A physical simulation owner advanced explicitly, never by a wall-clock thread. */
public interface FakeSteppable {
    void advance(double seconds);
}
