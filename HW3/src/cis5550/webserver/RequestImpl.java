package cis5550.webserver;

import java.util.*;
import java.net.*;
import java.nio.charset.*;

class RequestImpl implements Request {

    String method;
    String url;
    String protocol;
    InetSocketAddress remoteAddr;

    Map<String, String> headers;
    Map<String, String> queryParams;
    Map<String, String> params;

    byte[] bodyRaw;

    Server server;

    // HW3: Session variables
    private SessionImpl currentSession;
    private ResponseImpl response;


    // Constructor
    RequestImpl(
            String methodArg,
            String urlArg,
            String protocolArg,
            Map<String, String> headersArg,
            Map<String, String> queryParamsArg,
            Map<String, String> paramsArg,
            InetSocketAddress remoteAddrArg,
            byte[] bodyRawArg,
            Server serverArg) {

        method = methodArg;
        url = urlArg;
        remoteAddr = remoteAddrArg;
        protocol = protocolArg;
        headers = headersArg;
        queryParams = queryParamsArg;
        params = paramsArg;
        bodyRaw = bodyRawArg;
        server = serverArg;
    }


    // HTTP request method
    public String requestMethod() {
        return method;
    }

    // Set path parameters
    public void setParams(Map<String, String> paramsArg) {
        params = paramsArg;
    }

    // Client port
    public int port() {
        return remoteAddr.getPort();
    }

    // Requested URL
    public String url() {
        return url;
    }

    // HTTP protocol version
    public String protocol() {
        return protocol;
    }

    // Request content type
    public String contentType() {
        return headers.get("content-type");
    }

    // Client IP address
    public String ip() {
        return remoteAddr.getAddress().getHostAddress();
    }

    // Request body as a String
    public String body() {
        return new String(bodyRaw, StandardCharsets.UTF_8);
    }

    // Request body as bytes
    public byte[] bodyAsBytes() {
        return bodyRaw;
    }

    // Request body length
    public int contentLength() {
        return bodyRaw.length;
    }

    // Retrieve a specific header
    public String headers(String name) {
        return headers.get(name.toLowerCase(Locale.ROOT));
    }

    // Retrieve all header names
    public Set<String> headers() {
        return headers.keySet();
    }

    // Retrieve a specific query parameter
    public String queryParams(String param) {
        return queryParams.get(param);
    }

    // Retrieve all query parameter names
    public Set<String> queryParams() {
        return queryParams.keySet();
    }

    // Retrieve a specific path parameter
    public String params(String param) {
        return params.get(param);
    }

    // Retrieve all path parameters
    public Map<String, String> params() {
        return params;
    }


    // ==========================================
    // HW3: SESSION MANAGEMENT
    // ==========================================

    // Connect the existing session and response
    void setSessionContext(
            SessionImpl session,
            ResponseImpl response) {

        this.currentSession = session;
        this.response = response;
    }


    // Retrieve or create a session
    @Override
    public Session session() {

        // Return existing session if available
        if (currentSession != null) {
            return currentSession;
        }

        // Create a new session
        currentSession = server.createSession();

        // Send session cookie to browser
        response.header(
            "Set-Cookie",
            "SessionID=" + currentSession.id() +
            "; Path=/; HttpOnly"
        );

        return currentSession;
    }
}