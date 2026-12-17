package com.rmsftc.utils.logger;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Objects;

/**
 * A tiny HTTP server for downloading log files from the robot without
 * a cable: point a browser at {@code http://<robot-ip>:<port>/} for
 * an index of the log directory, click a file to download it. Plain
 * {@code java.net} sockets, no dependencies, API 24-safe.
 *
 * <p><b>Default off, always.</b> Nothing starts this server for you;
 * construct it and call {@link #start()} explicitly, and
 * {@link #stop()} when done. Before enabling it anywhere near a
 * competition, check the current FTC game manual and event rules on
 * wireless communication and external devices — serving files over
 * the network during a match may not be legal, and this helper makes
 * no claim either way. It is meant for the pit, practice, and
 * debugging at home; the safe default at an event is off.
 *
 * <p>Security, such as it is: there is no encryption, and anyone who
 * can reach the port can list and download the directory (set
 * {@link #setAccessToken(String)} to require {@code ?token=...}).
 * Only regular files directly inside the directory are served —
 * path traversal ({@code ../}) is rejected — and only GET/HEAD are
 * answered. Do not point it at a directory with anything sensitive.
 *
 * <pre>
 * LogDownloadServer server = new LogDownloadServer(
 *         new File(FileLogSystem.DEFAULT_DIRECTORY));
 * server.start(); // http://&lt;robot-ip&gt;:20373/
 * // ... at OpMode stop:
 * server.stop();
 * </pre>
 */
public final class LogDownloadServer {

    /** Default port: team 20373. */
    public static final int DEFAULT_PORT = 20373;

    private static final Charset UTF_8 = StandardCharsets.UTF_8;

    private final File directory;
    private final int requestedPort;
    private final InetAddress bindAddress;
    private volatile String accessToken;
    private volatile ServerSocket serverSocket;
    private volatile Thread acceptThread;

    /**
     * A server for {@code directory} on {@link #DEFAULT_PORT}
     * (20373), bound to all interfaces. Not started until
     * {@link #start()}.
     */
    public LogDownloadServer(File directory) {
        this(directory, DEFAULT_PORT, null);
    }

    /**
     * A server for {@code directory} on {@code port} (0 picks a free
     * port, readable from {@link #getPort()} after {@link #start()}),
     * bound to all interfaces. Not started until {@link #start()}.
     */
    public LogDownloadServer(File directory, int port) {
        this(directory, port, null);
    }

    /** Like {@link #LogDownloadServer(File, int)} with a bind address. */
    public LogDownloadServer(File directory, int port, InetAddress bindAddress) {
        this.directory = Objects.requireNonNull(directory, "directory");
        if (port < 0 || port > 65535) {
            throw new IllegalArgumentException("port out of range: " + port);
        }
        this.requestedPort = port;
        this.bindAddress = bindAddress;
    }

    /**
     * Requires {@code ?token=<token>} on every request when set
     * (null or empty disables the check). Set before {@link #start()}.
     */
    public void setAccessToken(String accessToken) {
        this.accessToken = accessToken;
    }

    public File getDirectory() {
        return directory;
    }

    public boolean isRunning() {
        ServerSocket socket = serverSocket;
        return socket != null && !socket.isClosed();
    }

    /** The actual bound port, or the requested port before start. */
    public int getPort() {
        ServerSocket socket = serverSocket;
        return socket == null ? requestedPort : socket.getLocalPort();
    }

    /** Starts accepting downloads on a daemon thread. Idempotent. */
    public synchronized void start() throws IOException {
        if (isRunning()) {
            return;
        }
        if (!directory.exists()) {
            directory.mkdirs();
        }
        ServerSocket socket = bindAddress == null
                ? new ServerSocket(requestedPort)
                : new ServerSocket(requestedPort, 50, bindAddress);
        serverSocket = socket;
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                acceptLoop(socket);
            }
        }, "FTCUtils-log-download");
        thread.setDaemon(true);
        acceptThread = thread;
        thread.start();
        Logger.info("LogDownload", "serving " + directory.getPath()
                + " on port " + socket.getLocalPort());
    }

    /** Stops accepting and closes the listening socket. Idempotent. */
    public synchronized void stop() {
        ServerSocket socket = serverSocket;
        serverSocket = null;
        acceptThread = null;
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
                // Stopping must not throw into OpMode teardown.
            }
        }
    }

    private void acceptLoop(ServerSocket socket) {
        while (!socket.isClosed()) {
            try {
                final Socket client = socket.accept();
                Thread handler = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        handle(client);
                    }
                }, "FTCUtils-log-download-client");
                handler.setDaemon(true);
                handler.start();
            } catch (IOException e) {
                if (!socket.isClosed()) {
                    Logger.warn("LogDownload", "accept failed", e);
                }
                return;
            }
        }
    }

    private void handle(Socket client) {
        try {
            client.setSoTimeout(10_000);
            handle(client.getInputStream(), client.getOutputStream());
        } catch (IOException ignored) {
            // A browser going away mid-download is not a robot fault.
        } finally {
            try {
                client.close();
            } catch (IOException ignored) {
                // Nothing useful to do.
            }
        }
    }

    /** One HTTP request/response exchange over streams (testable). */
    void handle(InputStream in, OutputStream out) throws IOException {
        try {
            BufferedReader reader = new BufferedReader(new InputStreamReader(
                    in, UTF_8));
            String requestLine = reader.readLine();
            // Drain headers; this server needs none of them.
            String header;
            while ((header = reader.readLine()) != null && !header.isEmpty()) {
                // ignored
            }
            if (requestLine == null) {
                return;
            }
            String[] parts = requestLine.split(" ");
            if (parts.length < 2
                    || !("GET".equals(parts[0]) || "HEAD".equals(parts[0]))) {
                respond(out, 405, "Method Not Allowed", "text/plain",
                        "Only GET and HEAD are supported.\n", false);
                return;
            }
            boolean headOnly = "HEAD".equals(parts[0]);
            String target = parts[1];
            String path = target;
            String query = "";
            int question = target.indexOf('?');
            if (question >= 0) {
                path = target.substring(0, question);
                query = target.substring(question + 1);
            }
            String token = accessToken;
            if (token != null && !token.isEmpty()
                    && !queryHasToken(query, token)) {
                respond(out, 403, "Forbidden", "text/plain",
                        "Missing or wrong ?token=.\n", headOnly);
                return;
            }
            path = urlDecode(path);
            if ("/".equals(path) || path.isEmpty()) {
                respond(out, 200, "OK", "text/html; charset=utf-8",
                        indexHtml(token), headOnly);
                return;
            }
            String name = path.startsWith("/") ? path.substring(1) : path;
            File file = resolveInDirectory(name);
            if (file == null || !file.isFile()) {
                respond(out, 404, "Not Found", "text/plain",
                        "No such log file: " + name + "\n", headOnly);
                return;
            }
            respondFile(out, file, headOnly);
        } catch (IOException ignored) {
            // A browser going away mid-download is not a robot fault.
        }
    }

    private boolean queryHasToken(String query, String token) {
        for (String pair : query.split("&")) {
            int equals = pair.indexOf('=');
            if (equals > 0 && "token".equals(pair.substring(0, equals))
                    && token.equals(urlDecode(pair.substring(equals + 1)))) {
                return true;
            }
        }
        return false;
    }

    /**
     * The file for {@code name} when it is a plain filename directly
     * inside the directory; null for anything with a path separator,
     * a parent reference, or a canonical path outside the directory.
     */
    private File resolveInDirectory(String name) throws IOException {
        if (name.isEmpty() || name.indexOf('/') >= 0
                || name.indexOf('\\') >= 0 || name.contains("..")) {
            return null;
        }
        File file = new File(directory, name);
        File canonicalDir = directory.getCanonicalFile();
        File canonicalFile = file.getCanonicalFile();
        if (!canonicalDir.equals(canonicalFile.getParentFile())) {
            return null;
        }
        return file;
    }

    private String indexHtml(String token) {
        File[] files = directory.listFiles();
        StringBuilder html = new StringBuilder();
        html.append("<!DOCTYPE html><html><head><meta charset=\"utf-8\">")
                .append("<title>FTCUtils logs</title></head><body>")
                .append("<h1>FTCUtils logs</h1><ul>");
        if (files != null) {
            Arrays.sort(files, new Comparator<File>() {
                @Override
                public int compare(File a, File b) {
                    return a.getName().compareTo(b.getName());
                }
            });
            for (File file : files) {
                if (!file.isFile()) {
                    continue;
                }
                html.append("<li><a href=\"/")
                        .append(escapeHtml(urlEncode(file.getName())));
                if (token != null && !token.isEmpty()) {
                    html.append("?token=").append(escapeHtml(urlEncode(token)));
                }
                html.append("\">").append(escapeHtml(file.getName()))
                        .append("</a> (").append(file.length())
                        .append(" bytes)</li>");
            }
        }
        html.append("</ul></body></html>");
        return html.toString();
    }

    private void respondFile(OutputStream out, File file, boolean headOnly)
            throws IOException {
        String contentType = file.getName().endsWith(".csv")
                ? "text/csv; charset=utf-8" : "text/plain; charset=utf-8";
        String headers = "HTTP/1.1 200 OK\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Content-Length: " + file.length() + "\r\n"
                + "Content-Disposition: attachment; filename=\""
                + file.getName().replace("\"", "") + "\"\r\n"
                + "Connection: close\r\n\r\n";
        out.write(headers.getBytes(UTF_8));
        if (!headOnly) {
            InputStream in = new FileInputStream(file);
            try {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) >= 0) {
                    out.write(buffer, 0, read);
                }
            } finally {
                in.close();
            }
        }
        out.flush();
    }

    private void respond(OutputStream out, int status, String reason,
                         String contentType, String body, boolean headOnly)
            throws IOException {
        byte[] bytes = body.getBytes(UTF_8);
        String headers = "HTTP/1.1 " + status + " " + reason + "\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Content-Length: " + bytes.length + "\r\n"
                + "Connection: close\r\n\r\n";
        out.write(headers.getBytes(UTF_8));
        if (!headOnly) {
            out.write(bytes);
        }
        out.flush();
    }

    private static String urlDecode(String s) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '%' && i + 2 < s.length()) {
                int hi = Character.digit(s.charAt(i + 1), 16);
                int lo = Character.digit(s.charAt(i + 2), 16);
                if (hi >= 0 && lo >= 0) {
                    out.append((char) (hi * 16 + lo));
                    i += 2;
                    continue;
                }
            }
            out.append(c == '+' ? ' ' : c);
        }
        return out.toString();
    }

    private static String urlEncode(String s) {
        StringBuilder out = new StringBuilder();
        for (byte b : s.getBytes(UTF_8)) {
            char c = (char) (b & 0xFF);
            boolean safe = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '.' || c == '-'
                    || c == '_' || c == '~';
            if (safe) {
                out.append(c);
            } else {
                out.append('%');
                out.append(Character.toUpperCase(Character.forDigit((b >> 4) & 0xF, 16)));
                out.append(Character.toUpperCase(Character.forDigit(b & 0xF, 16)));
            }
        }
        return out.toString();
    }

    private static String escapeHtml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;");
    }
}
