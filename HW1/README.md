# HW1 — Multithreaded HTTP/1.1 Web Server

Author: Ansh Chaudhary

## Overview

A multithreaded HTTP/1.1 static web server built from scratch
in Java as part of the CIS 5550 Internet and Web Systems
curriculum at the University of Pennsylvania.

This server serves as the networking foundation for a
distributed web search engine.

## Features

- TCP socket programming
- HTTP/1.1 request parsing
- GET and HEAD request support
- Persistent TCP connections
- Concurrent client handling using multiple threads
- Static file serving for text, HTML and binary files
- HTTP error handling
- Request body processing
- Directory traversal protection
- Buffered file streaming

## Technologies

- Java 21
- Java Networking API
- Java I/O Streams
- Multithreading
- TCP/IP
- HTTP/1.1
- HashMap

## Architecture

The server is organized into six primary methods.

| Method | Responsibility |
|--------|----------------|
| main() | Accept connections and create worker threads |
| handleClient() | Process multiple requests per connection |
| readHeaders() | Read incoming HTTP headers |
| serveFile() | Locate and transmit requested files |
| sendHeaders() | Construct HTTP response headers |
| sendError() | Return HTTP error responses |

## Running the Server

Compile from the HW1 directory.

```bash
javac --source-path src src/cis5550/webserver/Server.java
```

Start the server.

```bash
java -cp src cis5550.webserver.Server 8000 website
```

## Testing

Compile and run the provided testing suite.

```bash
javac --source-path src src/cis5550/test/HW1Test.java
java -cp src cis5550.test.HW1Test
```

## Performance Results

All 13 published test cases passed successfully.

| Test | Result |
|------|--------|
| Single request | Passed |
| Persistent connections | Passed |
| HTTP error handling | Passed |
| GET requests with bodies | Passed |
| Text file transmission | Passed |
| Binary file transmission | Passed |
| Concurrent requests | Passed |
| 1,000-request stress test | Passed |
| 10,000-request stress test | Passed |
| Throughput | 14,513 requests/sec |
| Failed requests in stress2 | 0 |

## Future Improvements

- Custom thread pool
- Conditional HTTP requests
- HTTP range requests
- Cloud deployment