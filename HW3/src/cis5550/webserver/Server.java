package cis5550.webserver;

import cis5550.tools.Logger;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ConcurrentHashMap;
import java.security.KeyStore;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import javax.net.ssl.*;
import static java.nio.charset.StandardCharsets.*;

public class Server {

    private static final Logger logger =
        Logger.getLogger(Server.class);

    private static final Server instance = new Server();


    // ==========================================
    // SERVER CONFIGURATION
    // ==========================================

    private int portNumber = 80;
    private int securePortNumber = -1;
    private volatile Path root;
    private boolean started;


    // ==========================================
    // HW2: ROUTING TABLE
    // ==========================================

    private record RouteEntry(
        String method,
        String path,
        Route handler
    ) {}

    private final List<RouteEntry> routes =
        new CopyOnWriteArrayList<>();


    // ==========================================
    // HW3: SESSION STORAGE
    // ==========================================

    private final ConcurrentHashMap<String, SessionImpl> sessions =
        new ConcurrentHashMap<>();

    private final SecureRandom random = new SecureRandom();


    // ==========================================
    // PUBLIC SERVER API
    // ==========================================

    public static void port(int n) {
        instance.portNumber = n;
    }

    public static void securePort(int n) {
        instance.securePortNumber = n;
    }

    public static void get(String path, Route handler) {
        register("GET", path, handler);
    }

    public static void post(String path, Route handler) {
        register("POST", path, handler);
    }

    public static void put(String path, Route handler) {
        register("PUT", path, handler);
    }

    private static void register(
            String method,
            String path,
            Route handler) {

        instance.routes.add(
            new RouteEntry(method, path, handler)
        );

        instance.startServer();
    }

    public static class staticFiles {

        public static void location(String path) {

            instance.root =
                Path.of(path).toAbsolutePath().normalize();

            instance.startServer();
        }
    }


    // ==========================================
    // AUTOMATIC SERVER STARTUP
    // ==========================================

    private synchronized void startServer() {

        if (started) return;

        started = true;

        // Start background session cleanup
        startSessionCleanup();

        // Start HTTP and HTTPS listeners
        new Thread(this::run, "server-startup").start();
    }


    // ==========================================
    // HW3: GENERATE RANDOM SESSION IDs
    // ==========================================

    private String generateSessionId() {

        byte[] bytes = new byte[16];

        random.nextBytes(bytes);

        return Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString(bytes);
    }


    // ==========================================
    // HW3: CREATE A NEW SESSION
    // ==========================================

    SessionImpl createSession() {

        while (true) {

            String id = generateSessionId();

            SessionImpl session = new SessionImpl(id);

            if (sessions.putIfAbsent(id, session) == null) {
                return session;
            }
        }
    }


    // ==========================================
    // HW3: FIND AN EXISTING SESSION
    // ==========================================

    SessionImpl findSession(String id) {

        if (id == null) {
            return null;
        }

        SessionImpl session = sessions.get(id);

        if (session == null) {
            return null;
        }

        // Check expiration and refresh access time
        if (!session.access()) {

            sessions.remove(id, session);

            return null;
        }

        return session;
    }


    // ==========================================
    // HW3: EXTRACT SESSION ID FROM COOKIES
    // ==========================================

    private String getSessionId(String cookieHeader) {

        if (cookieHeader == null) {
            return null;
        }

        String[] cookies = cookieHeader.split(";");

        for (String cookie : cookies) {

            String[] parts = cookie.trim().split("=", 2);

            if (parts.length == 2 &&
                parts[0].equals("SessionID")) {

                return parts[1];
            }
        }

        return null;
    }


    // ==========================================
    // HW3: BACKGROUND SESSION CLEANUP
    // ==========================================

    private void startSessionCleanup() {

        Thread cleanupThread = new Thread(() -> {

            while (true) {

                try {

                    // Wait five seconds
                    Thread.sleep(5000);

                    // Check all stored sessions
                    for (var entry : sessions.entrySet()) {

                        SessionImpl session = entry.getValue();

                        synchronized (session) {

                            if (session.isExpired()) {

                                sessions.remove(
                                    entry.getKey(),
                                    session
                                );
                            }
                        }
                    }

                } catch (InterruptedException e) {

                    Thread.currentThread().interrupt();

                    return;
                }
            }

        }, "session-cleanup");

        cleanupThread.setDaemon(true);
        cleanupThread.start();
    }


    // ==========================================
    // HW3: CREATE HTTPS SERVER SOCKET
    // ==========================================

    private ServerSocket createSecureSocket()
            throws IOException, GeneralSecurityException {

        // Password specified by HW3
        char[] password = "secret".toCharArray();

        // Load certificate and private key
        KeyStore keyStore = KeyStore.getInstance("JKS");

        try (FileInputStream file =
                 new FileInputStream("keystore.jks")) {

            keyStore.load(file, password);
        }

        // Prepare keys for TLS
        KeyManagerFactory keyManagerFactory =
            KeyManagerFactory.getInstance(
                KeyManagerFactory.getDefaultAlgorithm()
            );

        keyManagerFactory.init(keyStore, password);

        // Configure TLS
        SSLContext sslContext =
            SSLContext.getInstance("TLS");

        sslContext.init(
            keyManagerFactory.getKeyManagers(),
            null,
            null
        );

        // Create secure socket
        SSLServerSocketFactory factory =
            sslContext.getServerSocketFactory();

        return factory.createServerSocket(securePortNumber);
    }


    // ==========================================
    // HW3: START HTTP AND HTTPS LISTENERS
    // ==========================================

    private void run() {

        // Start HTTP listener
        Thread httpThread = new Thread(() -> {

            try {

                ServerSocket server =
                    new ServerSocket(portNumber);

                logger.info(
                    "HTTP listening on port " + portNumber
                );

                serverLoop(server);

            } catch (IOException e) {

                logger.error(
                    "HTTP error: " + e.getMessage()
                );
            }

        }, "http-listener");

        httpThread.start();

        // Start HTTPS listener if enabled
        if (securePortNumber != -1) {

            Thread httpsThread = new Thread(() -> {

                try {

                    ServerSocket secureServer =
                        createSecureSocket();

                    logger.info(
                        "HTTPS listening on port " +
                        securePortNumber
                    );

                    serverLoop(secureServer);

                } catch (IOException |
                         GeneralSecurityException e) {

                    logger.error(
                        "HTTPS error: " + e.getMessage()
                    );
                }

            }, "https-listener");

            httpsThread.start();
        }
    }


    // ==========================================
    // ACCEPT INCOMING CLIENT CONNECTIONS
    // ==========================================

    private void serverLoop(ServerSocket server)
            throws IOException {

        try (server) {

            while (true) {

                Socket client = server.accept();

                // HW3: Disable Nagle's algorithm
                try {
                    client.setTcpNoDelay(true);
                } catch (SocketException e) {
                    client.close();
                    continue;
                }

                // Create a worker thread for each client
                Thread worker = new Thread(() -> {

                    try (client) {

                        handleClient(client);

                    } catch (IOException e) {

                        logger.error(
                            "Connection error: " +
                            e.getMessage()
                        );
                    }
                });

                worker.start();
            }
        }
    }


    // ==========================================
    // HW1: READ HTTP HEADERS
    // ==========================================

    private static String readHeaders(InputStream input)
            throws IOException {

        ByteArrayOutputStream data =
            new ByteArrayOutputStream();

        int lastFour = 0;

        while (data.size() < 65536) {

            int b = input.read();

            if (b == -1) {

                if (data.size() == 0) {
                    return null;
                }

                throw new EOFException();
            }

            data.write(b);

            lastFour = (lastFour << 8) | b;

            // Detect end of headers: \r\n\r\n
            if (lastFour == 0x0D0A0D0A) {

                return data.toString(ISO_8859_1);
            }
        }

        throw new IllegalArgumentException(
            "Headers too large"
        );
    }


    // ==========================================
    // HW1 + HW3: PARSE HTTP HEADERS
    // ==========================================

    private static Map<String, String> parseHeaders(
            String[] lines) {

        Map<String, String> headers = new HashMap<>();

        for (int i = 1; i < lines.length; i++) {

            int colon = lines[i].indexOf(':');

            if (colon <= 0) {
                throw new IllegalArgumentException();
            }

            String name = lines[i]
                .substring(0, colon)
                .toLowerCase(Locale.ROOT);

            String value = lines[i]
                .substring(colon + 1)
                .trim();

            // Validate headers
            if (name.contains(" ") ||
                name.contains("\t") ||
                (headers.containsKey(name) &&
                (name.equals("host") ||
                 name.equals("content-length")))) {

                throw new IllegalArgumentException();
            }

            // HW3: Support multiple Cookie headers
            if (name.equals("cookie")) {

                headers.merge(
                    name,
                    value,
                    (a, b) -> a + "; " + b
                );

            } else {

                headers.put(name, value);
            }
        }

        if (headers.getOrDefault("host", "").isEmpty() ||
            headers.containsKey("transfer-encoding")) {

            throw new IllegalArgumentException();
        }

        return headers;
    }


    // ==========================================
    // HW2: MATCH DYNAMIC URL PARAMETERS
    // ==========================================

    private static Map<String, String> match(
            String pattern,
            String[] path) {

        String[] parts = pattern.split("/", -1);

        if (parts.length != path.length) {
            return null;
        }

        Map<String, String> params = new HashMap<>();

        for (int i = 0; i < parts.length; i++) {

            if (parts[i].startsWith(":")) {

                params.put(
                    parts[i].substring(1),
                    path[i]
                );

            } else if (!parts[i].equals(path[i])) {

                return null;
            }
        }

        return params;
    }


    // ==========================================
    // HW2: QUERY PARAMETERS AND FORM DATA
    // ==========================================

    private static void addParams(
            Map<String, String> params,
            String encoded) {

        for (String pair : encoded.split("&")) {

            if (pair.isEmpty()) continue;

            String[] fields = pair.split("=", 2);

            String key = URLDecoder.decode(
                fields[0],
                UTF_8
            );

            String value = fields.length == 2
                ? URLDecoder.decode(fields[1], UTF_8)
                : "";

            // Combine repeated query parameters
            params.merge(
                key,
                value,
                (a, b) -> a + "," + b
            );
        }
    }


    // ==========================================
    // HANDLE INDIVIDUAL CLIENTS
    // ==========================================

    private void handleClient(Socket client)
            throws IOException {

        InputStream input =
            new BufferedInputStream(
                client.getInputStream()
            );

        OutputStream output = client.getOutputStream();

        // Persistent HTTP connections
        while (true) {

            boolean head = false;

            try {

                // ==================================
                // READ AND PARSE REQUEST
                // ==================================

                String raw = readHeaders(input);

                if (raw == null) {
                    return;
                }

                String[] lines = raw.split("\r\n");

                if (lines.length == 0) {
                    throw new IllegalArgumentException();
                }

                String[] first = lines[0].split(" ", -1);

                head = first[0].equals("HEAD");

                if (first.length != 3 ||
                    first[0].isEmpty() ||
                    first[1].isEmpty() ||
                    first[2].isEmpty()) {

                    throw new IllegalArgumentException();
                }

                String method = first[0];

                String[] target =
                    first[1].split("\\?", 2);

                String path = target[0];

                Map<String, String> headers =
                    parseHeaders(lines);


                // ==================================
                // VALIDATE CONTENT LENGTH
                // ==================================

                String length =
                    headers.getOrDefault(
                        "content-length", "0"
                    );

                if (!length.matches("[0-9]+")) {
                    throw new IllegalArgumentException();
                }

                int size = Integer.parseInt(length);


                // ==================================
                // VALIDATE HTTP VERSION
                // ==================================

                if (!first[2].equals("HTTP/1.1")) {

                    error(
                        output,
                        505,
                        "HTTP Version Not Supported",
                        head,
                        true
                    );

                    return;
                }


                // ==================================
                // READ REQUEST BODY
                // ==================================

                byte[] body = input.readNBytes(size);

                if (body.length != size) {
                    throw new EOFException();
                }

                boolean close = Arrays.stream(
                    headers.getOrDefault(
                        "connection", ""
                    ).split(",")
                ).anyMatch(
                    token -> token.trim()
                        .equalsIgnoreCase("close")
                );


                // ==================================
                // HW3: RETRIEVE EXISTING SESSION
                // ==================================

                String sessionId =
                    getSessionId(headers.get("cookie"));

                SessionImpl existingSession =
                    findSession(sessionId);


                // ==================================
                // HW2: SEARCH ROUTING TABLE
                // ==================================

                boolean matched = false;

                String[] segments = path.split("/", -1);

                for (RouteEntry route : routes) {

                    if (!route.method.equals(method)) {
                        continue;
                    }

                    Map<String, String> params =
                        match(route.path, segments);

                    if (params == null) {
                        continue;
                    }

                    matched = true;


                    // ==============================
                    // EXTRACT QUERY PARAMETERS
                    // ==============================

                    Map<String, String> query =
                        new HashMap<>();

                    if (target.length == 2) {

                        addParams(query, target[1]);
                    }


                    // ==============================
                    // EXTRACT FORM PARAMETERS
                    // ==============================

                    String type =
                        headers.getOrDefault(
                            "content-type", ""
                        ).split(";", 2)[0].trim();

                    if (type.equalsIgnoreCase(
                            "application/x-www-form-urlencoded")) {

                        addParams(
                            query,
                            new String(body, UTF_8)
                        );
                    }


                    // ==============================
                    // CREATE REQUEST AND RESPONSE
                    // ==============================

                    RequestImpl req = new RequestImpl(
                        method,
                        path,
                        first[2],
                        headers,
                        query,
                        params,
                        (InetSocketAddress)
                            client.getRemoteSocketAddress(),
                        body,
                        this
                    );

                    ResponseImpl res =
                        new ResponseImpl(output);


                    // ==============================
                    // HW3: CONNECT SESSION TO REQUEST
                    // ==============================

                    req.setSessionContext(
                        existingSession,
                        res
                    );


                    // ==============================
                    // EXECUTE REGISTERED ROUTE
                    // ==============================

                    try {

                        Object result =
                            route.handler.handle(req, res);

                        // Streaming response
                        if (res.committed()) {
                            return;
                        }

                        res.finish(result, false, close);

                    } catch (Exception e) {

                        if (!res.committed()) {

                            error(
                                output,
                                500,
                                "Internal Server Error",
                                false,
                                true
                            );
                        }

                        return;
                    }

                    break;
                }


                // ==================================
                // HW1: STATIC FILE FALLBACK
                // ==================================

                if (!matched) {

                    serveStatic(
                        output,
                        method,
                        path,
                        head,
                        close
                    );
                }

                if (close) {
                    return;
                }

            } catch (EOFException |
                     IllegalArgumentException e) {

                error(
                    output,
                    400,
                    "Bad Request",
                    head,
                    true
                );

                return;
            }
        }
    }


    // ==========================================
    // HW1: SERVE STATIC FILES
    // ==========================================

    private void serveStatic(
            OutputStream out,
            String method,
            String path,
            boolean head,
            boolean close) throws IOException {

        if (method.equals("POST") ||
            method.equals("PUT")) {

            error(
                out,
                405,
                "Method Not Allowed",
                head,
                close
            );

            return;
        }

        if (!method.equals("GET") && !head) {

            error(
                out,
                501,
                "Not Implemented",
                head,
                close
            );

            return;
        }

        Path directory = root;

        if (directory == null) {

            error(out, 404, "Not Found", head, close);

            return;
        }

        if (!path.startsWith("/") ||
            path.startsWith("//")) {

            throw new IllegalArgumentException();
        }

        String decoded = URI.create(path).getPath();

        // Prevent directory traversal
        if (decoded.contains("..") ||
            decoded.startsWith("//")) {

            error(out, 403, "Forbidden", head, close);

            return;
        }

        Path file;

        try {

            Path base = directory.toRealPath();

            file = base.resolve(
                decoded.substring(1)
            ).toRealPath();

            if (!file.startsWith(base) ||
                !Files.isReadable(file)) {

                throw new AccessDeniedException(path);
            }

            if (!Files.isRegularFile(file)) {

                throw new NoSuchFileException(path);
            }

        } catch (AccessDeniedException e) {

            error(out, 403, "Forbidden", head, close);

            return;

        } catch (NoSuchFileException |
                 NotDirectoryException e) {

            error(out, 404, "Not Found", head, close);

            return;
        }

        ResponseImpl res = new ResponseImpl(out);

        String name = file.getFileName()
            .toString()
            .toLowerCase(Locale.ROOT);

        // Determine file content type
        if (name.endsWith(".html") ||
            name.endsWith(".htm")) {

            res.type("text/html");

        } else if (name.endsWith(".txt")) {

            res.type("text/plain");

        } else if (name.endsWith(".jpg") ||
                   name.endsWith(".jpeg")) {

            res.type("image/jpeg");

        } else {

            res.type("application/octet-stream");
        }

        // Send headers and file contents
        res.sendHeaders(Files.size(file), close);

        if (!head) {
            Files.copy(file, out);
        }

        out.flush();
    }


    // ==========================================
    // SEND HTTP ERROR RESPONSES
    // ==========================================

    private static void error(
            OutputStream out,
            int code,
            String reason,
            boolean head,
            boolean close) throws IOException {

        ResponseImpl res = new ResponseImpl(out);

        res.status(code, reason);
        res.type("text/plain");
        res.finish(code + " " + reason, head, close);
    }
}