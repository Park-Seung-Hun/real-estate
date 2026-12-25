package estate.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import java.math.BigDecimal;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.servlet.http.Cookie;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 매물 쓰기 경로 넷(수정, 상태 변경, 호가 추가, 삭제)의 요청을 MockMvc와 실제 서버로 만든다. 본문이 null이면 본문 없이 보낸다.
 * 상태를 바꾸는 요청이라 Origin을 붙인다. 쿠키는 부르는 쪽이 붙인다.
 */
public enum ListingWrite {
    UPDATE("PUT", ""),
    STATUS("PUT", "/status"),
    ADD_PRICE("POST", "/asking-prices"),
    DELETE("DELETE", "");

    public static final String LISTINGS = "/api/v1/household/listings/";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final String method;
    private final String suffix;

    ListingWrite(String method, String suffix) {
        this.method = method;
        this.suffix = suffix;
    }

    public String path(String id) {
        return LISTINGS + id + suffix;
    }

    /** 이 경로가 받아들이는 본문. 수정은 version을 받고 값은 가짜다. 삭제는 본문이 없다. */
    public String validBody(int version) {
        return switch (this) {
            case UPDATE -> """
                    {"dong": "고친동WR11", "ho": "고친호WR22", "exclusiveArea": 59.98, "address": "예시동 고친WR 7-7",
                     "visitAt": "2026-12-20T10:00", "version": %d}""".formatted(version);
            case STATUS -> "{\"status\": \"보류\"}";
            case ADD_PRICE -> "{\"askingPrice\": 95000, \"priceSource\": \"호갱노노\", \"checkedOn\": \"2026-11-30\"}";
            case DELETE -> null;
        };
    }

    /** 성공한 응답의 상태 코드. 호가 추가는 201, 나머지는 204다. */
    public int okStatus() {
        return this == ADD_PRICE ? 201 : 204;
    }

    /** 끝이 잘린 JSON. 삭제는 본문이 없다. */
    public String brokenBody() {
        return this == DELETE ? null : "{\"dong\": ";
    }

    public MockHttpServletRequestBuilder mock(String id, String body) {
        MockHttpServletRequestBuilder builder = Https.https(request(HttpMethod.valueOf(method), path(id)))
                .header(HttpHeaders.ORIGIN, RealServerClient.ORIGIN);
        return body == null ? builder : builder.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    public HttpRequest.Builder real(RealServerClient server, String id, String body) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(server.url(path(id))).header("Origin", RealServerClient.ORIGIN);
        if (body == null) {
            return builder.method(method, HttpRequest.BodyPublishers.noBody());
        }
        return builder.method(method, HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .header("Content-Type", MediaType.APPLICATION_JSON_VALUE);
    }

    /** 필수 값만 담은 올바른 등록(POST) 본문. 방문 일시는 없고 값은 가짜다. 부른 쪽이 고쳐 써도 된다. */
    public static Map<String, Object> createBody(long complexId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("complexId", complexId);
        body.put("dong", "101동");
        body.put("ho", "1203호");
        body.put("exclusiveArea", new BigDecimal("84.97"));
        body.put("address", "예시동 123-4");
        body.put("askingPrice", 92000);
        body.put("priceSource", "네이버 부동산");
        body.put("checkedOn", "2026-11-30");
        return body;
    }

    /** {@link #createBody}에서 주소만 바꿔 등록(POST)하고 201을 확인한 뒤 매물 번호를 준다. */
    public static long register(MockMvc mvc, Cookie cookie, long complexId, String address) throws Exception {
        Map<String, Object> body = createBody(complexId);
        body.put("address", address);
        return registered(mvc, cookie, body).path("listingId").longValue();
    }

    /** 본문을 등록(POST)하고 201을 확인한 뒤 응답 본문을 준다. */
    public static JsonNode registered(MockMvc mvc, Cookie cookie, Map<String, Object> body) throws Exception {
        MvcResult result = mvc.perform(Https.https(post("/api/v1/household/listings")).header(HttpHeaders.ORIGIN, RealServerClient.ORIGIN)
                .cookie(cookie).contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body))).andReturn();
        assertThat(result.getResponse().getStatus()).as("등록").isEqualTo(201);
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    /** 매물 조회(GET)가 200이고 그 본문을 준다. */
    public static JsonNode read(MockMvc mvc, Cookie cookie, long id) throws Exception {
        MvcResult result = mvc.perform(Https.https(get(LISTINGS + id)).cookie(cookie)).andReturn();
        assertThat(result.getResponse().getStatus()).as("조회").isEqualTo(200);
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    /** 매물과 호가 행 전체(암호문은 16진수, null은 -). 거절된 요청 전후로 비교한다. */
    public static List<String> rows(JdbcClient jdbc) {
        List<String> rows = new ArrayList<>(jdbc.sql("""
                select concat_ws('|', id, household_id, complex_id, encode(dong, 'hex'), coalesce(encode(ho, 'hex'), '-'), exclusive_area,
                                 encode(address, 'hex'), coalesce(visit_at::text, '-'), status, version)
                from listing order by id""").query(String.class).list());
        rows.addAll(jdbc.sql("select concat_ws('|', id, listing_id, amount, source, checked_on) from asking_price order by id")
                .query(String.class).list());
        return rows;
    }
}
