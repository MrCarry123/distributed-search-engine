package cis5550.webserver;

import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import static java.nio.charset.StandardCharsets.UTF_8;

public class ResponseImpl implements Response {

    private final OutputStream output;

    private final List<String> headers = new ArrayList<>();

    private String status = "200 OK";

    private String contentType = "text/html";

    private byte[] body = new byte[0];

    private boolean committed;

    public ResponseImpl(OutputStream output) {
        this.output = output;
    }

    public void body(String text) {
        if (!committed)
            body = text.getBytes(UTF_8);
    }

    public void bodyAsBytes(byte[] bytes) {
        if (!committed)
            body = bytes;
    }

    public void type(String value) {
        if (!committed)
            contentType = value;
    }

    public void status(int code, String reason) {
        if (!committed)
            status = code + " " + reason;
    }

    public void header(String name, String value) {

        if (committed) return;

        // The server controls message framing
        if (name.equalsIgnoreCase("Content-Length") ||
            name.equalsIgnoreCase("Transfer-Encoding") ||
            name.equalsIgnoreCase("Connection"))
            return;

        if (name.equalsIgnoreCase("Content-Type"))
            type(value);

        else
            headers.add(name + ": " + value);
    }

    boolean committed() {
        return committed;
    }

    // Construct and send HTTP headers
    void sendHeaders(long length, boolean close)
            throws IOException {

        StringBuilder out =
            new StringBuilder("HTTP/1.1 ")
                .append(status)
                .append("\r\nServer: AnshServer\r\nContent-Type: ")
                .append(contentType)
                .append("\r\n");

        // Add custom headers
        for (String header : headers)
            out.append(header).append("\r\n");

        // Include content length for buffered responses
        if (length >= 0)
            out.append("Content-Length: ")
                .append(length)
                .append("\r\n");

        if (close)
            out.append("Connection: close\r\n");

        committed = true;

        output.write(
            out.append("\r\n")
                .toString()
                .getBytes(UTF_8)
        );
    }

    // Stream data directly to the client
    public void write(byte[] bytes) throws IOException {

        if (!committed)
            sendHeaders(-1, true);

        output.write(bytes);
        output.flush();
    }

    // Send a standard response
    void finish(Object result, boolean head, boolean close)
            throws IOException {

        if (committed) return;

        if (result != null)
            body(result.toString());

        sendHeaders(body.length, close);

        if (!head)
            output.write(body);

        output.flush();
    }

    // Required empty methods for extra credit
    public void redirect(String url, int responseCode) {}

    public void halt(int statusCode, String reasonPhrase) {}
}