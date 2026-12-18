package com.rmsftc.utils.ftc.dashboard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rmsftc.utils.ftc.dashboard.pages.DriverStationPage;
import com.rmsftc.utils.ftc.dashboard.pages.GamepadPage;
import com.rmsftc.utils.ftc.dashboard.pages.LimelightPage;
import com.rmsftc.utils.ftc.dashboard.pages.OpenCvCameraPage;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Camera sample pages: Limelight MJPEG proxy relay, OpenCV
 * push-frame MJPEG, routes, and DriverStation placement.
 */
class CameraTest {

    private static final byte[] JPEG = {
            (byte) 0xFF, (byte) 0xD8, 1, 2, 3, (byte) 0xFF, (byte) 0xD9};

    private static Request get(String path) {
        return new Request("GET", path, Collections.emptyMap(),
                Collections.emptyMap(), "");
    }

    @Test
    void limelightDefaultsAndValidation() {
        LimelightPage page = new LimelightPage();
        assertEquals("limelight", page.id());
        assertEquals("http://172.29.0.1:5800/", page.streamUrl());
        assertEquals(5800, LimelightPage.DEFAULT_PORT);

        LimelightPage custom = new LimelightPage("10.0.0.5", 5800, "stream");
        assertEquals("http://10.0.0.5:5800/stream", custom.streamUrl());

        assertThrows(IllegalArgumentException.class,
                () -> new LimelightPage("http://172.29.0.1", 5800, "/"));
        assertThrows(IllegalArgumentException.class,
                () -> new LimelightPage("172.29.0.1", 0, "/"));
        assertThrows(IllegalArgumentException.class,
                () -> new LimelightPage("172.29.0.1", 70000, "/"));
        assertTrue(page.html().contains("/stream"),
                "viewer points at the stream route");
        assertTrue(page.dataJson().contains("172.29.0.1:5800"));
    }

    @Test
    void limelightProxiesMjpegUntouched() throws Exception {
        String boundary = "llboundary";
        byte[] upstreamBody = ("--" + boundary + "\r\n"
                + "Content-Type: image/jpeg\r\n"
                + "Content-Length: " + JPEG.length + "\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII);
        AtomicReference<String> requestLine = new AtomicReference<String>();
        ServerSocket server = new ServerSocket(0);
        Thread upstream = new Thread(() -> {
            try (Socket socket = server.accept()) {
                byte[] buf = new byte[4096];
                int read = socket.getInputStream().read(buf);
                requestLine.set(new String(buf, 0, Math.max(0, read),
                        StandardCharsets.US_ASCII));
                OutputStream out = socket.getOutputStream();
                out.write(("HTTP/1.1 200 OK\r\n"
                        + "Content-Type: multipart/x-mixed-replace; "
                        + "boundary=" + boundary + "\r\n\r\n")
                        .getBytes(StandardCharsets.US_ASCII));
                out.write(upstreamBody);
                out.write(JPEG);
                out.write("\r\n".getBytes(StandardCharsets.US_ASCII));
                out.flush();
            } catch (IOException ignored) {
            }
        });
        upstream.setDaemon(true);
        upstream.start();
        try {
            LimelightPage page = new LimelightPage(
                    "127.0.0.1", server.getLocalPort(), "/");
            Response response = page.onApi(get("/stream"));
            assertEquals(200, response.status());
            assertTrue(response.contentType.contains(boundary),
                    "upstream boundary advertised: "
                            + response.contentType);
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            response.streamWriter.write(body);
            String text = new String(body.toByteArray(),
                    StandardCharsets.ISO_8859_1);
            assertTrue(text.contains("--" + boundary), text);
            assertTrue(requestLine.get().startsWith("GET / "),
                    requestLine.get());
            assertEquals(0, page.viewers(), "viewer slot released");
        } finally {
            server.close();
        }
    }

    @Test
    void limelightUnreachableIs503() throws Exception {
        ServerSocket server = new ServerSocket(0);
        int port = server.getLocalPort();
        server.close();
        LimelightPage page = new LimelightPage("127.0.0.1", port, "/");
        Response response = page.onApi(get("/stream"));
        assertEquals(503, response.status());
        assertEquals(503, page.onApi(get("/snapshot")).status(),
                "proxy has no snapshot");
    }

    @Test
    void openCvPushFrameStreamAndSnapshot() throws Exception {
        OpenCvCameraPage page = new OpenCvCameraPage()
                .fps(30).resolution(640, 480);
        assertEquals("opencv-camera", page.id());
        assertEquals(503, page.onApi(get("/snapshot")).status(),
                "no frame yet");

        page.pushFrame(JPEG);
        Response snapshot = page.onApi(get("/snapshot"));
        assertEquals(200, snapshot.status());
        assertEquals("image/jpeg", snapshot.contentType);
        assertEquals(JPEG.length, snapshot.bodyBytes.length);

        Response stream = page.onApi(get("/stream"));
        assertEquals(200, stream.status());
        assertTrue(stream.contentType.contains("multipart/x-mixed-replace"));
        // Read one frame, then break the pipe like a closing tab.
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        OutputStream breaking = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                body.write(b);
            }

            @Override
            public void write(byte[] b, int off, int len)
                    throws IOException {
                body.write(b, off, len);
                if (body.size() > JPEG.length + 40) {
                    throw new IOException("client gone");
                }
            }
        };
        Thread pusher = new Thread(() -> {
            for (int i = 0; i < 50; i++) {
                page.pushFrame(JPEG.clone());
                try {
                    Thread.sleep(40);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });
        pusher.setDaemon(true);
        pusher.start();
        assertThrows(IOException.class,
                () -> stream.streamWriter.write(breaking));
        String text = new String(body.toByteArray(),
                StandardCharsets.ISO_8859_1);
        assertTrue(text.contains("Content-Type: image/jpeg"), text);
        assertEquals(0, page.viewers());
        String data = page.dataJson();
        assertTrue(data.contains("\"fps\":30"), data);
        assertTrue(data.contains("\"width\":640"), data);
        assertTrue(page.html().contains("opencv-camera"));
    }

    @Test
    void openCvSupplierAndFpsClamp() {
        OpenCvCameraPage page = new OpenCvCameraPage(() -> JPEG)
                .fps(1000);
        assertEquals(60, page.fps());
        assertEquals(200, page.onApi(get("/snapshot")).status());
        assertEquals(1, new OpenCvCameraPage().fps(0).fps());
    }

    @Test
    void camerasAreOptInDriverStationPanels() {
        assertFalse(DriverStationPage.PANEL_IDS.contains("limelight"),
                "not a default panel");
        assertFalse(DriverStationPage.PANEL_IDS.contains("opencv-camera"),
                "not a default panel");
        DriverStationPage station = new DriverStationPage(
                new GamepadPage(() -> null),
                new LimelightPage(), new OpenCvCameraPage());
        PanelPageGroup.Placement limelight =
                station.placementOf("limelight");
        assertEquals(4, limelight.row());
        assertEquals(2, limelight.columnSpan());
        PanelPageGroup.Placement opencv =
                station.placementOf("opencv-camera");
        assertEquals(5, opencv.row());
        assertEquals(2, opencv.columnSpan());
        assertEquals(200, station.onApi(get(
                "/api/page/driverstation/opencv-camera/data")).status());
        assertEquals(200, station.onApi(get(
                "/api/page/driverstation/limelight/data")).status());
    }

    @Test
    void headStreamDoesNotConnectOrTakeViewerSlot() {
        // Unreachable upstream: HEAD must still answer headers
        // without preparing (no upstream connection to leak).
        LimelightPage page = new LimelightPage("127.0.0.1", 1, "/");
        Response head = page.onApi(new Request("HEAD", "/stream",
                Collections.emptyMap(), Collections.emptyMap(), ""));
        assertEquals(200, head.status());
        assertEquals(0, page.viewers());
    }

    @Test
    void viewerCapReservedBeforeStreamWrites() throws Exception {
        OpenCvCameraPage page = new OpenCvCameraPage();
        page.maxViewers(1);
        page.pushFrame(JPEG);
        Response first = page.onApi(get("/stream"));
        assertEquals(200, first.status());
        assertEquals(1, page.viewers(),
                "slot reserved at request time, not first write");
        assertEquals(503, page.onApi(get("/stream")).status(),
                "second concurrent viewer refused");
        // Drain/release the first stream via a breaking pipe.
        OutputStream breaking = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw new IOException("client gone");
            }

            @Override
            public void write(byte[] b, int off, int len)
                    throws IOException {
                throw new IOException("client gone");
            }
        };
        try {
            first.streamWriter.write(breaking);
        } catch (IOException expected) {
            // client-gone path releases the slot
        }
        assertEquals(0, page.viewers());
    }

    @Test
    void openCvStreamEndsWhenFramesStop() throws Exception {
        OpenCvCameraPage page = new OpenCvCameraPage() {
            {
                streamIdleTimeoutMs = 300;
            }
        };
        // No frame ever: stream must end on its own instead of
        // pinning the viewer slot/thread forever.
        Response stream = page.onApi(get("/stream"));
        assertEquals(200, stream.status());
        long started = System.currentTimeMillis();
        stream.streamWriter.write(new ByteArrayOutputStream());
        assertTrue(System.currentTimeMillis() - started < 5000,
                "idle stream ended");
        assertEquals(0, page.viewers());
    }

    @Test
    void limelightHostValidationAndIpv6() {
        assertEquals("http://[fd00::1]:5800/",
                new LimelightPage("fd00::1", 5800, "/").streamUrl());
        assertEquals("http://[fd00::1]:5800/",
                new LimelightPage("[fd00::1]", 5800, "/").streamUrl());
        assertEquals("http://limelight.local:5800/",
                new LimelightPage("limelight.local", 5800, "/")
                        .streamUrl());
        assertThrows(IllegalArgumentException.class,
                () -> new LimelightPage("user@172.29.0.1", 5800, "/"));
        assertThrows(IllegalArgumentException.class,
                () -> new LimelightPage("172.29.0.1#x", 5800, "/"));
        assertThrows(IllegalArgumentException.class,
                () -> new LimelightPage("172.29.0.1?x=1", 5800, "/"));
    }
}
