package com.rmsftc.utils.ftc.dashboard.pages;

import java.io.IOException;
import java.io.OutputStream;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * Sample camera page: an OpenCV webcam (ArduCam and friends)
 * feed in the browser, fed by JPEG frames your pipeline pushes.
 *
 * <p>FTCUtils takes no EasyOpenCV dependency, so the page does
 * not open the camera itself — your existing
 * {@code OpenCvCamera}/{@code OpenCvPipeline} hands it encoded
 * frames and the page serves them as MJPEG. Wiring, in your
 * pipeline:
 *
 * <pre>{@code
 * OpenCvCameraPage cameraPage = new OpenCvCameraPage()
 *         .fps(15)                 // stream pacing cap
 *         .resolution(640, 480);   // for the status line; the
 *                                  // camera is opened at this
 *                                  // size by your code below
 * dashboard.addPage(cameraPage);
 *
 * class Pipeline extends OpenCvPipeline {
 *     private final MatOfByte jpeg = new MatOfByte();
 *     private final MatOfInt params = new MatOfInt(
 *             Imgcodecs.IMWRITE_JPEG_QUALITY, 70);
 *
 *     public Mat processFrame(Mat input) {
 *         // ... your detection work on input ...
 *         Imgcodecs.imencode(".jpg", input, jpeg, params);
 *         cameraPage.pushFrame(jpeg.toArray());
 *         return input;
 *     }
 * }
 *
 * // wherever you open the camera today:
 * camera.openCameraDeviceAsync(new OpenCvCamera.AsyncCameraOpenListener() {
 *     public void onOpened() {
 *         camera.startStreaming(640, 480, OpenCvCameraRotation.UPRIGHT);
 *     }
 *     public void onError(int errorCode) { }
 * });
 * }</pre>
 *
 * <p>Encoding a full frame every pipeline frame costs CPU on
 * the hub: downscale before encoding, drop the JPEG quality,
 * cap {@link #fps(int)}, or only {@code pushFrame} every other
 * frame if loop times suffer. Frames are only encoded by your
 * code when you push them; with no browser watching, skip the
 * encode entirely by checking {@link #viewers()} {@code > 0}
 * (snapshot requests then just get the last pushed frame).
 *
 * <p>Alternatively supply frames on demand:
 * {@code new OpenCvCameraPage(() -> latestJpegBytes)} — the
 * supplier is polled at the stream frame rate and may return
 * {@code null} for "no new frame".
 *
 * <p>Not in the default DriverStation (see {@link CameraPage});
 * add it standalone or as a panel.
 */
public class OpenCvCameraPage extends CameraPage {

    /** Default stream pacing cap. */
    public static final int DEFAULT_FPS = 15;

    private final Supplier<byte[]> frameSupplier;
    private final Object frameLock = new Object();
    private byte[] latestFrame;
    private long latestFrameMs;
    private long frameSeq;
    private volatile int fps = DEFAULT_FPS;
    private volatile int width;
    private volatile int height;
    private final AtomicLong framesPushed = new AtomicLong();
    private final AtomicLong framesServed = new AtomicLong();

    /**
     * How long a stream may go without a new frame before it
     * ends (the browser reconnects). Without this, a camera
     * that stops producing frames pins the connection thread
     * and viewer slot forever — a disconnect is only detected
     * on a frame write, and no frame ever comes.
     */
    protected volatile long streamIdleTimeoutMs = 30000;

    /** Push-fed page: call {@link #pushFrame(byte[])} from your pipeline. */
    public OpenCvCameraPage() {
        this("opencv-camera", "OpenCV Camera", null);
    }

    /** Supplier-fed page: polled for the newest JPEG frame. */
    public OpenCvCameraPage(Supplier<byte[]> frameSupplier) {
        this("opencv-camera", "OpenCV Camera", frameSupplier);
    }

    public OpenCvCameraPage(String id, String title,
                            Supplier<byte[]> frameSupplier) {
        super(id, title);
        this.frameSupplier = frameSupplier;
    }

    @Override
    public String description() {
        return "OpenCV webcam feed (frames pushed from your pipeline).";
    }

    /** Stream pacing cap, 1-60 fps. The camera/pipeline may run
     *  faster; viewers just see at most this many frames a second. */
    public OpenCvCameraPage fps(int fps) {
        this.fps = Math.max(1, Math.min(60, fps));
        return this;
    }

    public int fps() {
        return fps;
    }

    /** Record the capture resolution for the status line. This
     *  does not resize anything — open/stream the camera at this
     *  size in your own code (see class docs). */
    public OpenCvCameraPage resolution(int width, int height) {
        this.width = Math.max(0, width);
        this.height = Math.max(0, height);
        return this;
    }

    /**
     * Hand the page one JPEG-encoded frame. Thread-safe; call
     * from the pipeline thread. The array is kept as-is (do not
     * reuse/mutate it afterwards — {@code MatOfByte.toArray()}
     * already copies).
     */
    public void pushFrame(byte[] jpeg) {
        if (jpeg == null || jpeg.length == 0) return;
        synchronized (frameLock) {
            latestFrame = jpeg;
            latestFrameMs = System.currentTimeMillis();
            frameSeq++;
            frameLock.notifyAll();
        }
        framesPushed.incrementAndGet();
    }

    /** Age of the newest frame in ms, or -1 if none yet. */
    public long frameAgeMs() {
        synchronized (frameLock) {
            return latestFrame == null ? -1
                    : System.currentTimeMillis() - latestFrameMs;
        }
    }

    @Override
    protected String sourceDescription() {
        String size = width > 0 && height > 0
                ? width + "x" + height + ", " : "";
        return "OpenCV camera (" + size + "up to " + fps + " fps)";
    }

    @Override
    protected String dataFields() {
        return "\"fps\":" + fps
                + ",\"width\":" + width
                + ",\"height\":" + height
                + ",\"framesPushed\":" + framesPushed.get()
                + ",\"framesServed\":" + framesServed.get()
                + ",\"frameAgeMs\":" + frameAgeMs();
    }

    @Override
    protected byte[] snapshotJpeg() {
        pullFromSupplier();
        synchronized (frameLock) {
            return latestFrame;
        }
    }

    private void pullFromSupplier() {
        if (frameSupplier == null) return;
        byte[] jpeg;
        try {
            jpeg = frameSupplier.get();
        } catch (RuntimeException e) {
            return;
        }
        if (jpeg != null && jpeg.length > 0) {
            synchronized (frameLock) {
                if (jpeg != latestFrame) {
                    latestFrame = jpeg;
                    latestFrameMs = System.currentTimeMillis();
                    frameSeq++;
                    frameLock.notifyAll();
                }
            }
        }
    }

    @Override
    protected void writeStream(OutputStream out) throws IOException {
        long intervalMs = Math.max(16, 1000 / Math.max(1, fps));
        long sentSeq = -1;
        long nextSendMs = 0;
        long lastNewFrameMs = System.currentTimeMillis();
        while (true) {
            pullFromSupplier();
            byte[] frame;
            long seq;
            synchronized (frameLock) {
                frame = latestFrame;
                seq = frameSeq;
            }
            long now = System.currentTimeMillis();
            if (seq != sentSeq && frame != null) {
                lastNewFrameMs = now;
            }
            if (now - lastNewFrameMs > streamIdleTimeoutMs) {
                // No new frame for a while: end the stream so
                // the viewer slot/thread are released and the
                // browser's reconnect logic retries.
                return;
            }
            if (frame == null || seq == sentSeq || now < nextSendMs) {
                // Nothing new to send yet (or pacing): poll again
                // shortly. A disconnected client is detected on
                // the next actual frame write.
                try {
                    Thread.sleep(25);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                continue;
            }
            writeFrame(out, frame);
            framesServed.incrementAndGet();
            sentSeq = seq;
            nextSendMs = System.currentTimeMillis() + intervalMs;
        }
    }
}
