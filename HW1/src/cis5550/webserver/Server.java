package cis5550.webserver;

import cis5550.tools.Logger;
import java.io.*;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.file.*;
import java.util.HashMap;
import java.util.Locale;
import static java.nio.charset.StandardCharsets.*;

public class Server {

    private static final Logger logger =
        Logger.getLogger(Server.class);

    // Start the server and accept incoming clients
    public static void main(String[] args) throws IOException {

        if (args.length != 2) {
            System.out.println("Written by Ansh Chaudhary");
            return;
        }

        int port = Integer.parseInt(args[0]);
        Path root = Path.of(args[1]).toRealPath();

        if (!Files.isDirectory(root)) {
            throw new IOException("Expected a directory: " + root);
        }

        try (ServerSocket server = new ServerSocket(port)) {

            logger.info("Serving " + root + " on port " + port);

            // Continuously accept new clients
            while (true) {

                Socket client = server.accept();

                // Create a new worker thread for each connection
                Thread worker = new Thread(() -> {

                    try (client) {

                        logger.info("Connected: " +
                            client.getRemoteSocketAddress());

                        handleClient(client, root);

                    } catch (IOException e) {

                        logger.error("Connection error: " +
                            e.getMessage());
                    }
                });

                // Start the worker independently
                worker.start();
            }
        }
    }

    // Handle multiple requests from an individual client
    private static void handleClient(Socket client,
                                     Path root) throws IOException {

        InputStream input =
            new BufferedInputStream(client.getInputStream());

        OutputStream output = client.getOutputStream();

        // Persistent connections
        while (true) {

            String request;

            try {
                request = readHeaders(input);

            } catch (EOFException e) {

                sendError(output, "400 Bad Request", false, true);
                return;
            }

            // Client disconnected
            if (request == null) {
                return;
            }

            // Split request into individual lines
            String[] lines = request.split("\r\n", -1);

            // Extract request line
            String[] parts = lines[0].split(" ", -1);

            boolean head = parts[0].equals("HEAD");

            // Validate request line
            if (parts.length != 3 ||
                parts[0].isEmpty() ||
                parts[1].isEmpty() ||
                parts[2].isEmpty()) {

                sendError(output, "400 Bad Request", head, true);
                return;
            }

            // Extract method, URL and HTTP version
            String method = parts[0];
            String url = parts[1];
            String version = parts[2];

            logger.info(lines[0]);

            // Store HTTP headers
            HashMap<String, String> headers = new HashMap<>();

            for (int i = 1;
                 i < lines.length && !lines[i].isEmpty();
                 i++) {

                String[] pair = lines[i].split(":", 2);

                String key = pair[0].trim()
                    .toLowerCase(Locale.ROOT);

                // Validate headers
                if (pair.length != 2 ||
                    key.isEmpty() ||
                    (headers.containsKey(key) &&
                    (key.equals("content-length") ||
                     key.equals("host")))) {

                    sendError(output, "400 Bad Request", head, true);
                    return;
                }

                headers.put(key, pair[1].trim());
            }

            // Check for missing Host header
            if (headers.getOrDefault("host", "").isEmpty() ||
                headers.containsKey("transfer-encoding")) {

                sendError(output, "400 Bad Request", head, true);
                return;
            }

            // Check HTTP version
            if (!version.equals("HTTP/1.1")) {

                sendError(output,
                    "505 HTTP Version Not Supported",
                    head, true);

                return;
            }

            // Read and discard the request body
            String length =
                headers.getOrDefault("content-length", "0");

            try {

                if (!length.matches("[0-9]+")) {
                    throw new NumberFormatException();
                }

                input.skipNBytes(Long.parseLong(length));

            } catch (NumberFormatException | EOFException e) {

                sendError(output, "400 Bad Request", head, true);
                return;
            }

            // Check whether the client wants to disconnect
            boolean close =
                "close".equalsIgnoreCase(headers.get("connection"));

            // 405: POST or PUT
            if (method.equals("POST") || method.equals("PUT")) {

                sendError(output,
                    "405 Method Not Allowed",
                    false, close);
            }

            // 501: Unsupported method
            else if (!method.equals("GET") && !head) {

                sendError(output,
                    "501 Not Implemented",
                    false, close);
            }

            // Serve the requested file
            else {

                serveFile(output, root, url, head, close);
            }

            // End connection if requested
            if (close) {
                return;
            }
        }
    }

    // Read incoming HTTP headers until CRLF CRLF
    private static String readHeaders(InputStream input)
            throws IOException {

        ByteArrayOutputStream data =
            new ByteArrayOutputStream();

        String end = "\r\n\r\n";
        int matched = 0;

        while (matched < end.length()) {

            int b = input.read();

            if (b == -1) {

                if (data.size() == 0) {
                    return null;
                }

                throw new EOFException();
            }

            data.write(b);

            // Check whether received bytes match CRLF CRLF
            if (b == end.charAt(matched)) {
                matched++;
            } else {
                matched = (b == '\r') ? 1 : 0;
            }
        }

        return data.toString(ISO_8859_1);
    }

    // Locate and serve requested files
    private static void serveFile(OutputStream output,
                                  Path root,
                                  String url,
                                  boolean head,
                                  boolean close) throws IOException {

        Path file;

        try {

            // Extract file path from URL
            URI uri = URI.create(url);
            String path = uri.getPath();

            // Validate URL
            if (uri.isAbsolute() ||
                uri.getRawAuthority() != null ||
                path == null ||
                !path.startsWith("/") ||
                uri.getRawFragment() != null) {

                sendError(output, "400 Bad Request", head, close);
                return;
            }

            // Prevent directory traversal
            if (url.contains("..") ||
                path.contains("..") ||
                path.startsWith("//")) {

                sendError(output, "403 Forbidden", head, close);
                return;
            }

            // Combine website directory with requested path
            file = root.resolve(path.substring(1)).toRealPath();

        } catch (IllegalArgumentException e) {

            sendError(output, "400 Bad Request", head, close);
            return;

        } catch (NoSuchFileException | NotDirectoryException e) {

            sendError(output, "404 Not Found", head, close);
            return;

        } catch (FileSystemException e) {

            sendError(output, "403 Forbidden", head, close);
            return;
        }

        // Check file permissions and location
        if (!file.startsWith(root) ||
            !Files.isRegularFile(file) ||
            !Files.isReadable(file)) {

            sendError(output, "403 Forbidden", head, close);
            return;
        }

        logger.info(url + " -> " + file);

        // Determine file type
        String name = file.getFileName()
            .toString().toLowerCase(Locale.ROOT);

        String type = "application/octet-stream";

        if (name.endsWith(".html")) {
            type = "text/html";
        }
        else if (name.endsWith(".txt")) {
            type = "text/plain";
        }
        else if (name.endsWith(".jpg") ||
                 name.endsWith(".jpeg")) {
            type = "image/jpeg";
        }

        // Open the requested file
        try (FileInputStream source =
                 new FileInputStream(file.toFile())) {

            // Get file size
            long size = source.getChannel().size();

            // Send response headers
            sendHeaders(output, "200 OK", type, size, close);

            // Only GET requests receive file contents
            if (!head) {

                byte[] buffer = new byte[8192];

                long remaining = size;

                // Send file in chunks
                while (remaining > 0) {

                    int n = source.read(
                        buffer,
                        0,
                        (int) Math.min(buffer.length, remaining)
                    );

                    if (n == -1) {
                        throw new EOFException(
                            "File changed during transfer"
                        );
                    }

                    output.write(buffer, 0, n);

                    remaining -= n;
                }
            }

            output.flush();
        }
    }

    // Construct and send HTTP response headers
    private static void sendHeaders(OutputStream output,
                                    String status,
                                    String type,
                                    long length,
                                    boolean close) throws IOException {

        String response =
            "HTTP/1.1 " + status + "\r\n" +
            "Content-Type: " + type + "\r\n" +
            "Server: AnshServer\r\n" +
            "Content-Length: " + length + "\r\n" +
            (close ? "Connection: close\r\n" : "") +
            "\r\n";

        output.write(response.getBytes(US_ASCII));
    }

    // Send HTTP error responses
    private static void sendError(OutputStream output,
                                  String status,
                                  boolean head,
                                  boolean close) throws IOException {

        byte[] body = status.getBytes(UTF_8);

        sendHeaders(output,
            status, "text/plain", body.length, close);

        if (!head) {
            output.write(body);
        }

        output.flush();
    }
}