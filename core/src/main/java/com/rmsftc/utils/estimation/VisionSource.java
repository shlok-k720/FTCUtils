package com.rmsftc.utils.estimation;

/**
 * Where a vision fix came from. A typed label (not a free-form string)
 * so stats and logs stay comparable. The estimator treats every source
 * the same; the label is carried on the measurement for reporting.
 */
public enum VisionSource {
    /** FTC SDK AprilTag detection (ArduCam / webcam). */
    APRIL_TAG,
    /** Limelight botpose. */
    LIMELIGHT,
    /** A pose a human or another system asserted (e.g. known start). */
    MANUAL,
    /** Source not recorded. */
    UNKNOWN
}
