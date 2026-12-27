package cis5550.webserver;

import cis5550.tools.Logger;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import static java.nio.charset.StandardCharsets.*;

public class Server {
    private static final Logger logger = Logger.getLogger(Server.class);
    private static final Server instance = new Server();
    private int portNumber = 80;
    private volatile Path root;
    private boolean started;

    private record RouteEntry(String method, String path, Route handler) {}
    private final List<RouteEntry> routes = new CopyOnWriteArrayList<>();

    public static void port(int n) { instance.portNumber = n; }
    public static void get(String path, Route handler) { register("GET", path, handler); }
    public static void post(String path, Route handler) { register("POST", path, handler); }
    public static void put(String path, Route handler) { register("PUT", path, handler); }

    private static void register(String method, String path, Route handler) {
        instance.routes.add(new RouteEntry(method, path, handler));
        instance.startServer();
    }

    public static class staticFiles {
        public static void location(String path) {
            // The test client may create this directory after the server starts.
            instance.root = Path.of(path).toAbsolutePath().normalize();
            instance.startServer();
        }
    }

    private synchronized void startServer() {
        if (started) return;
        started = true;
        new Thread(this::run, "http-listener").start();
    }

    private void run() {
        try (ServerSocket server = new ServerSocket(portNumber)) {
            logger.info("Listening on port " + portNumber);
            while (true) {
                Socket client = server.accept();
                new Thread(() -> {
                    try (client) {
                        handleClient(client);
                    } catch (IOException e) {
                        logger.error("Connection error: " + e.getMessage());
                    }
                }).start();
            }
        } catch (IOException e) {
            synchronized (this) { started = false; }
            logger.error("Server error: " + e.getMessage());
        }
    }

    private static String readHeaders(InputStream input) throws IOException {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        int lastFour = 0;
        while (data.size() < 65536) {
            int b = input.read();
            if (b == -1) {
                if (data.size() == 0) return null;
                throw new EOFException();
            }
            data.write(b);
            lastFour = (lastFour << 8) | b;
            if (lastFour == 0x0D0A0D0A) return data.toString(ISO_8859_1);
        }
        throw new IllegalArgumentException("Headers too large");
    }

    private static Map<String, String> parseHeaders(String[] lines) {
        Map<String, String> headers = new HashMap<>();
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon <= 0) throw new IllegalArgumentException();
            String name = lines[i].substring(0, colon).toLowerCase(Locale.ROOT);
            String value = lines[i].substring(colon + 1).trim();
            if (name.contains(" ") || name.contains("\t") ||
                (headers.containsKey(name) &&
                 (name.equals("host") || name.equals("content-length"))))
                throw new IllegalArgumentException();
            headers.put(name, value);
        }
        if (headers.getOrDefault("host", "").isEmpty() ||
            headers.containsKey("transfer-encoding")) throw new IllegalArgumentException();
        return headers;
    }

    // Return null on a mismatch, or the captured values for this route.
    private static Map<String, String> match(String pattern, String[] path) {
        String[] parts = pattern.split("/", -1);
        if (parts.length != path.length) return null;
        Map<String, String> params = new HashMap<>();
        for (int i = 0; i < parts.length; i++) {
            if (parts[i].startsWith(":")) params.put(parts[i].substring(1), path[i]);
            else if (!parts[i].equals(path[i])) return null;
        }
        return params;
    }

    // Split before decoding so encoded ampersands and equals signs stay in values.
    private static void addParams(Map<String, String> params, String encoded) {
        for (String pair : encoded.split("&")) {
            if (pair.isEmpty()) continue;
            String[] fields = pair.split("=", 2);
            String key = URLDecoder.decode(fields[0], UTF_8);
            String value = fields.length == 2 ? URLDecoder.decode(fields[1], UTF_8) : "";
            params.merge(key, value, (a, b) -> a + "," + b);
        }
    }

    private void handleClient(Socket client) throws IOException {
        InputStream input = new BufferedInputStream(client.getInputStream());
        OutputStream output = client.getOutputStream();
        while (true) {
            boolean head = false;
            try {
                String raw = readHeaders(input);
                if (raw == null) return;
                String[] lines = raw.split("\r\n");
                if (lines.length == 0) throw new IllegalArgumentException();
                String[] first = lines[0].split(" ", -1);
                head = first[0].equals("HEAD");
                if (first.length != 3 || first[0].isEmpty() ||
                    first[1].isEmpty() || first[2].isEmpty()) throw new IllegalArgumentException();

                String method = first[0];
                String[] target = first[1].split("\\?", 2);
                String path = target[0];
                Map<String, String> headers = parseHeaders(lines);
                String length = headers.getOrDefault("content-length", "0");
                if (!length.matches("[0-9]+")) throw new IllegalArgumentException();
                int size = Integer.parseInt(length);
                if (!first[2].equals("HTTP/1.1")) {
                    error(output, 505, "HTTP Version Not Supported", head, true);
                    return;
                }
                byte[] body = input.readNBytes(size);
                if (body.length != size) throw new EOFException();
                boolean close = Arrays.stream(headers.getOrDefault("connection", "").split(","))
                    .anyMatch(token -> token.trim().equalsIgnoreCase("close"));

                boolean matched = false;
                String[] segments = path.split("/", -1);
                for (RouteEntry route : routes) {
                    if (!route.method.equals(method)) continue;
                    Map<String, String> params = match(route.path, segments);
                    if (params == null) continue;
                    matched = true;

                    Map<String, String> query = new HashMap<>();
                    if (target.length == 2) addParams(query, target[1]);
                    String type = headers.getOrDefault("content-type", "").split(";", 2)[0].trim();
                    if (type.equalsIgnoreCase("application/x-www-form-urlencoded"))
                        addParams(query, new String(body, UTF_8));

                    RequestImpl req = new RequestImpl(method, path, first[2], headers,
                        query, params, (InetSocketAddress) client.getRemoteSocketAddress(), body, this);
                    ResponseImpl res = new ResponseImpl(output);
                    try {
                        Object result = route.handler.handle(req, res);
                        if (res.committed()) return; // End a streamed response by closing the socket.
                        res.finish(result, false, close);
                    } catch (Exception e) {
                        if (!res.committed()) error(output, 500, "Internal Server Error", false, true);
                        return;
                    }
                    break;
                }

                if (!matched) serveStatic(output, method, path, head, close);
                if (close) return;
            } catch (EOFException | IllegalArgumentException e) {
                error(output, 400, "Bad Request", head, true);
                return;
            }
        }
    }

    private void serveStatic(OutputStream out, String method, String path,
                             boolean head, boolean close) throws IOException {
        if (method.equals("POST") || method.equals("PUT")) {
            error(out, 405, "Method Not Allowed", head, close);
            return;
        }
        if (!method.equals("GET") && !head) {
            error(out, 501, "Not Implemented", head, close);
            return;
        }
        Path directory = root;
        if (directory == null) {
            error(out, 404, "Not Found", head, close);
            return;
        }
        if (!path.startsWith("/") || path.startsWith("//")) throw new IllegalArgumentException();
        String decoded = URI.create(path).getPath();
        if (decoded.contains("..") || decoded.startsWith("//")) {
            error(out, 403, "Forbidden", head, close);
            return;
        }
        Path file;
        try {
            Path base = directory.toRealPath();
            file = base.resolve(decoded.substring(1)).toRealPath();
            if (!file.startsWith(base) || !Files.isReadable(file))
                throw new AccessDeniedException(path);
            if (!Files.isRegularFile(file)) throw new NoSuchFileException(path);
        } catch (AccessDeniedException e) {
            error(out, 403, "Forbidden", head, close);
            return;
        } catch (NoSuchFileException | NotDirectoryException e) {
            error(out, 404, "Not Found", head, close);
            return;
        }

        ResponseImpl res = new ResponseImpl(out);
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        if (name.endsWith(".html") || name.endsWith(".htm")) res.type("text/html");
        else if (name.endsWith(".txt")) res.type("text/plain");
        else if (name.endsWith(".jpg") || name.endsWith(".jpeg")) res.type("image/jpeg");
        else res.type("application/octet-stream");
        res.sendHeaders(Files.size(file), close);
        if (!head) Files.copy(file, out);
        out.flush();
    }

    private static void error(OutputStream out, int code, String reason,
                              boolean head, boolean close) throws IOException {
        ResponseImpl res = new ResponseImpl(out);
        res.status(code, reason);
        res.type("text/plain");
        res.finish(code + " " + reason, head, close);
    }
}
