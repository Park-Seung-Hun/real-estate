package estate.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

import tools.jackson.databind.ObjectMapper;

/**
 * 가짜 지오코더(JVM당 하나). {@code FakeGeocoderServer.willReturn("예시동 1-2", "PARCEL", Reply.body(ok(127.25, 37.5, "가상시 예시동 1-2")))}처럼
 * 주소와 type(PARCEL, ROAD)마다 응답을 정한다. 정하지 않은 조합은 HTTP 200의 {@link #notFound()}다.
 * 정한 응답과 받은 요청은 {@code LoginIntegrationTest}의 Reset이 테스트마다 비운다.
 */
public final class FakeGeocoderServer {

    public static final String KEY = "fake-geocoder-key";
    public static final String MAP_KEY = "fake-map-key";
    public static final String DOMAIN = "https://example.com";

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Map<String, Reply> REPLIES = new ConcurrentHashMap<>();
    private static final List<Request> REQUESTS = new CopyOnWriteArrayList<>();
    private static final HttpServer SERVER = start();

    /** 서버가 보낼 응답이나 동작. */
    public record Reply(int status, String body, boolean dropConnection, Duration delay) {

        /** HTTP 200과 본문. */
        public static Reply body(String body) {
            return status(200, body);
        }

        /** 이 상태 코드와 본문. */
        public static Reply status(int status, String body) {
            return new Reply(status, body, false, Duration.ZERO);
        }

        /** 응답 없이 연결을 끊는다. */
        public static Reply disconnect() {
            return new Reply(0, "", true, Duration.ZERO);
        }

        /** 이 시간을 기다린 뒤 응답한다(읽기 시간 제한보다 길게 주면 시간 초과를 낸다). */
        public Reply after(Duration delay) {
            return new Reply(status, body, dropConnection, delay);
        }
    }

    /** 받은 요청. {@link #query()}는 서버가 디코딩한 값, {@link #rawQuery()}는 받은 그대로의 질의 문자열이다. */
    public record Request(Map<String, String> query, String rawQuery) {

        public String address() {
            return query.get("address");
        }

        public String type() {
            return query.get("type");
        }
    }

    private FakeGeocoderServer() {
    }

    private static HttpServer start() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/req/address", FakeGeocoderServer::handle);
            server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
            server.start();
            Runtime.getRuntime().addShutdownHook(new Thread(() -> server.stop(0)));
            return server;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static String baseUrl() {
        return "http://127.0.0.1:" + SERVER.getAddress().getPort() + "/req/address";
    }

    /** 이 주소와 type의 요청에 reset까지 같은 응답을 되풀이한다. */
    public static void willReturn(String address, String type, Reply reply) {
        REPLIES.put(key(address, type), reply);
    }

    /** 받은 요청의 복사본(받은 순서). */
    public static List<Request> requests() {
        return List.copyOf(REQUESTS);
    }

    /** 정한 응답과 받은 요청을 비운다. */
    public static void reset() {
        REPLIES.clear();
        REQUESTS.clear();
    }

    /** 찾은 응답. 좌표는 Number면 숫자, String이면 문자열로 싣는다. matchedAddress가 null이면 refined가 없다. */
    public static String ok(Object lng, Object lat, String matchedAddress) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("status", "OK");
        if (matchedAddress != null) {
            response.put("refined", Map.of("text", matchedAddress));
        }
        response.put("result", Map.of("crs", "EPSG:4326", "point", Map.of("x", lng, "y", lat)));
        return json(response);
    }

    public static String notFound() {
        return json(Map.of("status", "NOT_FOUND"));
    }

    public static String error(String code, String text) {
        return json(Map.of("status", "ERROR", "error", Map.of("code", code, "text", text)));
    }

    private static String json(Map<String, Object> response) {
        return JSON.writeValueAsString(Map.of("response", response));
    }

    private static String key(String address, String type) {
        return type + "/" + address;
    }

    private static void handle(HttpExchange exchange) {
        try (exchange) {
            String rawQuery = exchange.getRequestURI().getRawQuery();
            Request request = new Request(decode(rawQuery), rawQuery);
            // 시간 초과 사례에서도 받은 수를 셀 수 있게 기다리기 전에 기록한다
            REQUESTS.add(request);
            Reply reply = REPLIES.getOrDefault(key(request.address(), request.type()), Reply.body(notFound()));
            Thread.sleep(reply.delay());
            if (reply.dropConnection()) {
                // 응답 헤더를 보내지 않고 닫아 연결을 끊는다
                return;
            }
            byte[] body = reply.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json;charset=UTF-8");
            exchange.sendResponseHeaders(reply.status(), body.length == 0 ? -1 : body.length);
            exchange.getResponseBody().write(body);
        } catch (IOException ignored) {
            // 클라이언트가 먼저 끊은 경우(읽기 시간 초과)
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static Map<String, String> decode(String rawQuery) {
        Map<String, String> query = new LinkedHashMap<>();
        if (rawQuery == null) {
            return query;
        }
        for (String pair : rawQuery.split("&")) {
            String[] parts = pair.split("=", 2);
            query.put(URLDecoder.decode(parts[0], StandardCharsets.UTF_8),
                    parts.length < 2 ? "" : URLDecoder.decode(parts[1], StandardCharsets.UTF_8));
        }
        return query;
    }
}
