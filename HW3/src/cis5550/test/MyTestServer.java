package cis5550.test;

import static cis5550.webserver.Server.*;

public class MyTestServer {

    public static void main(String[] args) {

        port(8000);
        securePort(8443);

        get("/", (req, res) -> {
            return "Hello World - this is Ansh Chaudhary";
        });
    }
}