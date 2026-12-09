package au.local.foxtellive;

import java.net.InetAddress;
import java.net.URI;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

public final class LanRemoteTest {
    public static void main(String[] args) throws Exception {
        InetAddress loopback = InetAddress.getByName("127.0.0.1");
        byte[] page = "<h1>FauxIQ Companion</h1>".getBytes(StandardCharsets.UTF_8);
        int port;
        try (LanRemote server = new LanRemote(loopback, 0, page, null, () -> true)) {
            port = URI.create(server.url()).getPort();
            request(port, "/", "FauxIQ Companion");
        }
        // Completed HTTP requests leave sockets in TIME_WAIT on the listener's port.
        for (int restart = 0; restart < 3; restart++) {
            try (LanRemote server = new LanRemote(loopback, port, page, null, () -> true)) {
                if (!server.boundTo(loopback)) throw new AssertionError("Restarted companion is unavailable");
                request(port, "/status", "Pairing needed");
            }
        }
        System.out.println("Companion page and repeated same-port restarts passed");
        remoteActions(loopback, page);
    }

    private static void request(int port, String path, String expected) throws Exception {
        expect(request(port, "GET", path, "", ""), 200, expected);
    }

    private static void remoteActions(InetAddress loopback, byte[] page) throws Exception {
        AtomicReference<String> command = new AtomicReference<>();
        String action = "{\"action\":\"remote-key\",\"id\":\"7\"}";
        try (LanRemote server = new LanRemote(loopback, 0, page, (method, path, query, body) -> {
            command.set(method + " " + path + " " + body);
            return LanRemote.Reply.json(200, "{}");
        }, () -> true)) {
            int port = URI.create(server.url()).getPort();
            String fromCompanion = "Origin: " + server.url() + "\r\n";
            String json = "Content-Type: application/json\r\n";
            expect(request(port, "POST", "/api/action", fromCompanion + json, action), 401, "pairing code");
            String pairing = request(port, "POST", "/pair", fromCompanion, server.pairCode());
            expect(pairing, 200, "Paired");
            String cookie = pairing.lines().filter(line -> line.startsWith("Set-Cookie: "))
                .findFirst().orElseThrow().split(";", 2)[0].substring("Set-".length()) + "\r\n";
            expect(request(port, "POST", "/api/action",
                "Origin: http://other.example\r\n" + json + cookie, action), 403, "TV address");
            if (command.get() != null) throw new AssertionError("Untrusted request reached the remote handler");
            expect(request(port, "POST", "/api/action", fromCompanion + json + cookie, action), 200, "{}");
            if (!("POST /api/action " + action).equals(command.get())) {
                throw new AssertionError("Paired remote key was not delivered intact");
            }
        }
        System.out.println("Companion remote actions require pairing and the matching origin");
    }

    private static String request(int port, String method, String path, String headers, String body) throws Exception {
        try (Socket connection = new Socket("127.0.0.1", port)) {
            connection.setSoTimeout(2000);
            byte[] content = body.getBytes(StandardCharsets.UTF_8);
            String head = method + " " + path + " HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\n" + headers
                + (content.length == 0 ? "" : "Content-Length: " + content.length + "\r\n") + "\r\n";
            connection.getOutputStream().write(head.getBytes(StandardCharsets.US_ASCII));
            connection.getOutputStream().write(content);
            return new String(connection.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static void expect(String response, int status, String expected) {
        if (!response.startsWith("HTTP/1.1 " + status + " ") || !response.contains(expected)) {
            throw new AssertionError("Expected HTTP " + status + " and response text " + expected);
        }
    }
}
