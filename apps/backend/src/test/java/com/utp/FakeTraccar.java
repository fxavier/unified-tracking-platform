package com.utp;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import tools.jackson.databind.json.JsonMapper;

/** Traccar's API as far as UTP uses it, with the behaviour observed in version 6.16. */
class FakeTraccar {

    static final String TOKEN = "test-token";

    record Position(long id, String imei, Instant fixTime, Instant serverTime, double latitude, double longitude) {
    }

    enum Failure {
        ERROR, TIMEOUT, CUT_OFF
    }

    volatile boolean down;
    /** Trackers whose positions cannot be read, and how that fails. */
    final Map<String, Failure> failures = new ConcurrentHashMap<>();
    private long lastId = 4710;
    private final List<String> devices = new ArrayList<>();
    private final List<Position> positions = new ArrayList<>();
    private final JsonMapper json = new JsonMapper();
    private final HttpServer server;

    FakeTraccar() {
        try {
            server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.createContext("/api/", this::handle);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();
    }

    String url() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    /** Traccar received this from the tracker but has not forwarded it. */
    synchronized void received(String imei, Instant fixTime, Instant serverTime, double latitude, double longitude) {
        register(imei);
        positions.add(new Position(++lastId, imei, fixTime, serverTime, latitude, longitude));
    }

    synchronized void register(String imei) {
        if (!devices.contains(imei)) {
            devices.add(imei);
        }
    }

    synchronized List<Instant> positionsOf(String imei) {
        return positions.stream().filter(position -> position.imei().equals(imei)).map(Position::fixTime).sorted().toList();
    }

    synchronized boolean knows(String imei) {
        return devices.contains(imei);
    }

    private void handle(HttpExchange exchange) throws IOException {
        if (exchange.getRequestURI().getPath().equals("/api/positions")) {
            var failure = failures.get(matchingImei(exchange));
            if (failure == Failure.TIMEOUT) {
                try {
                    Thread.sleep(3000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                exchange.close();
                return;
            }
            if (failure != null) {
                respond(exchange, failure == Failure.ERROR ? 500 : 200, failure == Failure.ERROR ? null : new RawText("[{\"id\": 1, \"fixTi"));
                return;
            }
        }
        answer(exchange);
    }

    private record RawText(String text) {
    }

    private synchronized void answer(HttpExchange exchange) throws IOException {
        var request = exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath();
        if (down) {
            respond(exchange, 503, null);
        } else if (!("Bearer " + TOKEN).equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
            respond(exchange, 401, null);
        } else if (request.equals("GET /api/devices")) {
            var all = new ArrayList<Map<String, Object>>();
            for (int i = 0; i < devices.size(); i++) {
                all.add(Map.of("id", i + 1, "uniqueId", devices.get(i), "name", "x"));
            }
            respond(exchange, 200, "all=true".equals(exchange.getRequestURI().getQuery()) ? all : List.of());
        } else if (request.equals("POST /api/devices")) {
            register(json.readTree(exchange.getRequestBody()).get("uniqueId").asString());
            respond(exchange, 200, Map.of());
        } else if (request.equals("GET /api/positions")) {
            respond(exchange, 200, matching(exchange).stream().map(FakeTraccar::toJson).toList());
        } else if (request.equals("DELETE /api/positions")) {
            positions.removeAll(matching(exchange));
            respond(exchange, 204, null);
        } else if (request.startsWith("DELETE /api/positions/")) {
            var id = Long.parseLong(request.substring(request.lastIndexOf('/') + 1));
            respond(exchange, positions.removeIf(position -> position.id() == id) ? 204 : 404, null);
        } else {
            respond(exchange, 404, null);
        }
    }

    private List<Position> matching(HttpExchange exchange) {
        var query = query(exchange);
        var imei = matchingImei(exchange);
        var from = Instant.parse(query.get("from"));
        var to = Instant.parse(query.get("to"));
        return positions.stream().filter(position -> position.imei().equals(imei)
                && !position.fixTime().isBefore(from) && !position.fixTime().isAfter(to)).toList();
    }

    private static Map<String, String> query(HttpExchange exchange) {
        return Arrays.stream(exchange.getRequestURI().getRawQuery().split("&")).map(part -> part.split("=", 2))
                .collect(Collectors.toMap(part -> part[0], part -> URLDecoder.decode(part[1], StandardCharsets.UTF_8)));
    }

    private synchronized String matchingImei(HttpExchange exchange) {
        return devices.get(Integer.parseInt(query(exchange).get("deviceId")) - 1);
    }

    private static Map<String, Object> toJson(Position position) {
        // The same values as HttpTest.report sends, because one position must be recognized however it arrives.
        var fields = new HashMap<String, Object>(Map.of("id", position.id(), "fixTime", position.fixTime().toString(),
                "serverTime", position.serverTime().toString(), "valid", true, "latitude", position.latitude(),
                "longitude", position.longitude(), "altitude", 10.0, "speed", 20.0, "course", 90.0, "accuracy", 8.0));
        fields.put("attributes", Map.of("ignition", true, "batteryLevel", 77.0, "distance", 12.5));
        return fields;
    }

    private void respond(HttpExchange exchange, int status, Object body) throws IOException {
        try (exchange) {
            var bytes = body == null ? new byte[0] : body instanceof RawText(var text) ? text.getBytes(StandardCharsets.UTF_8) : json.writeValueAsBytes(body);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body == null ? -1 : bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }
}
