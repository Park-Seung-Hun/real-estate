package estate.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.servlet.http.Cookie;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 임장 기록 테스트 도우미: {@code new VisitLogs(jdbc)}. 기록과 체크 결과, 체크리스트 항목을 SQL로 넣고 행 전체를 글자로 읽는다.
 * 넣은 행은 {@code @LoginIntegrationTest}의 Reset이 지운다. 메모와 항목 이름은 가짜 값만 쓴다.
 */
public final class VisitLogs {

    /** 새 가구가 받는 체크리스트 기본 항목의 이름을 정해진 순서대로. */
    public static final List<String> DEFAULT_LABELS = List.of("채광", "통풍", "소음", "누수와 결로", "수압과 배수", "주차", "엘리베이터",
            "조망과 향", "동 위치", "주변 환경");
    /** 체크리스트 조회와 저장의 경로. */
    public static final String CHECKLIST = "/api/v1/household/checklist-items";

    private static final ObjectMapper JSON = new ObjectMapper();

    private final JdbcClient jdbc;

    public VisitLogs(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 기록 하나와 체크 결과를 SQL로 넣고 번호를 준다. authorId, score, memo는 null일 수 있다(authorId가 null이면 작성자가 비워진 기록).
     * checks는 넣은 순서가 sort_order(1부터)다. created_at과 updated_at은 at이다.
     */
    public long insert(long listingId, Long authorId, LocalDate visitedOn, Integer score, String memo,
            LinkedHashMap<String, Boolean> checks, Instant at) {
        long id = jdbc.sql("select nextval('visit_log_id_seq')").query(Long.class).single();
        jdbc.sql("""
                insert into visit_log (id, listing_id, author_id, visited_on, score, memo, created_at, updated_at)
                values (:id, :listing, :author, :visitedOn, :score, :memo, :at, :at)""")
                .param("id", id).param("listing", listingId).param("author", authorId).param("visitedOn", visitedOn)
                .param("score", score).param("memo", memo).param("at", Timestamp.from(at)).update();
        int sortOrder = 1;
        for (Map.Entry<String, Boolean> check : checks.entrySet()) {
            insertCheck(id, check.getKey(), sortOrder++, check.getValue());
        }
        return id;
    }

    /** 체크 결과 행 하나를 SQL로 넣는다. */
    public void insertCheck(long visitLogId, String label, int sortOrder, boolean checked) {
        jdbc.sql("insert into visit_log_check (visit_log_id, item_label, sort_order, checked) values (:id, :label, :sort, :checked)")
                .param("id", visitLogId).param("label", label).param("sort", sortOrder).param("checked", checked).update();
    }

    /** 항목 하나를 SQL로 넣고 번호를 준다. */
    public long addItem(long householdId, String label, int sortOrder) {
        long id = jdbc.sql("select nextval('checklist_item_id_seq')").query(Long.class).single();
        jdbc.sql("insert into checklist_item (id, household_id, label, sort_order) values (:id, :h, :label, :sort)")
                .param("id", id).param("h", householdId).param("label", label).param("sort", sortOrder).update();
        return id;
    }

    public void deleteItem(long checklistItemId) {
        assertThat(jdbc.sql("delete from checklist_item where id = :id").param("id", checklistItemId).update())
                .as("지운 항목 수").isOne();
    }

    /** 이 매물의 기록 행 전체(번호 순서)와 체크 결과 행 전체(기록 번호, sort_order 순서)를 글자로(null은 -). 거절된 요청 전후로 비교한다. */
    public List<String> rows(long listingId) {
        List<String> rows = new ArrayList<>(jdbc.sql("""
                select concat_ws('|', id, listing_id, coalesce(author_id::text, '-'), visited_on, coalesce(score::text, '-'),
                                 coalesce(memo, '-'), to_char(created_at at time zone 'UTC', 'YYYY-MM-DD HH24:MI:SS.US'),
                                 to_char(updated_at at time zone 'UTC', 'YYYY-MM-DD HH24:MI:SS.US'))
                from visit_log where listing_id = :l order by id""").param("l", listingId).query(String.class).list());
        rows.addAll(jdbc.sql("""
                select concat_ws('|', c.visit_log_id, c.item_label, c.sort_order, c.checked)
                from visit_log_check c join visit_log v on v.id = c.visit_log_id
                where v.listing_id = :l order by c.visit_log_id, c.sort_order""").param("l", listingId).query(String.class).list());
        return rows;
    }

    /** {@link #rows}에서 기록 행의 작성자(셋째 열)만 비운(-) 것. 그 매물의 기록이 모두 나간 사람의 것일 때의 기대값이다. */
    public static List<String> withoutAuthor(List<String> rows) {
        return rows.stream().map(row -> row.replaceFirst("^(\\d+\\|\\d+\\|)\\d+\\|", "$1-|")).toList();
    }

    /** 이 가구의 항목 행 전체를 sort_order 순서의 글자로. */
    public List<String> itemRows(long householdId) {
        return jdbc.sql("select concat_ws('|', id, household_id, label, sort_order) from checklist_item where household_id = :h"
                + " order by sort_order, id").param("h", householdId).query(String.class).list();
    }

    /** 작성 본문. memo와 score가 null이면 필드를 넣지 않는다. */
    public static String body(LocalDate visitedOn, List<Long> checkedItemIds, String memo, Integer score) {
        return body(visitedOn, "checkedItemIds", checkedItemIds, memo, score);
    }

    /** 수정 본문. 체크한 항목을 저장된 이름으로 보낸다. memo와 score가 null이면 필드를 넣지 않는다. */
    public static String updateBody(LocalDate visitedOn, List<String> checkedLabels, String memo, Integer score) {
        return body(visitedOn, "checkedLabels", checkedLabels, memo, score);
    }

    private static String body(LocalDate visitedOn, String checkedField, List<?> checked, String memo, Integer score) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("visitedOn", visitedOn.toString());
        body.put(checkedField, checked);
        if (memo != null) {
            body.put("memo", memo);
        }
        if (score != null) {
            body.put("score", score);
        }
        return JSON.writeValueAsString(body);
    }

    /** 기록 목록과 작성의 경로. listingId는 번호가 아닌 값일 수 있다. */
    public static String path(String listingId) {
        return ListingWrite.LISTINGS + listingId + "/visit-logs";
    }

    /** Origin을 붙인 기록 작성(POST) 요청. 쿠키는 부르는 쪽이 붙인다. */
    public static MockHttpServletRequestBuilder createRequest(String listingId, String body) {
        return Https.https(post(path(listingId))).header(HttpHeaders.ORIGIN, RealServerClient.ORIGIN)
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    /** 기록 하나의 수정과 삭제의 경로. visitLogId는 번호가 아닌 값일 수 있다. */
    public static String logPath(String visitLogId) {
        return "/api/v1/household/visit-logs/" + visitLogId;
    }

    /** Origin을 붙인 기록 수정(PUT) 요청. 쿠키는 부르는 쪽이 붙인다. */
    public static MockHttpServletRequestBuilder updateRequest(String visitLogId, String body) {
        return Https.https(put(logPath(visitLogId))).header(HttpHeaders.ORIGIN, RealServerClient.ORIGIN)
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    /** Origin을 붙인 기록 삭제(DELETE) 요청. 쿠키는 부르는 쪽이 붙인다. */
    public static MockHttpServletRequestBuilder deleteRequest(String visitLogId) {
        return Https.https(delete(logPath(visitLogId))).header(HttpHeaders.ORIGIN, RealServerClient.ORIGIN);
    }

    /** 기록 목록(GET)이 200이고 그 visitLogs 배열을 준다. */
    public static JsonNode list(MockMvc mvc, Cookie cookie, long listingId) throws Exception {
        JsonNode logs = read(mvc, cookie, path(String.valueOf(listingId))).path("visitLogs");
        assertThat(logs.isArray()).as("visitLogs가 배열").isTrue();
        return logs;
    }

    /** {@link #list}가 준 배열의 기록 번호를 그 순서대로. */
    public static List<Long> ids(JsonNode visitLogs) {
        List<Long> ids = new ArrayList<>();
        visitLogs.forEach(log -> ids.add(log.path("visitLogId").longValue()));
        return ids;
    }

    /** 체크리스트 조회(GET)가 200이고 그 본문을 준다. */
    public static JsonNode checklist(MockMvc mvc, Cookie cookie) throws Exception {
        return read(mvc, cookie, CHECKLIST);
    }

    /** 체크리스트의 항목 하나. 저장 본문에서 id가 null이면 새 항목이다. */
    public record Item(Long id, String label) {
    }

    /** 체크리스트 조회나 저장의 본문에 든 항목을 그 순서대로. */
    public static List<Item> items(JsonNode checklist) {
        List<Item> items = new ArrayList<>();
        checklist.path("items").forEach(item -> items.add(new Item(item.path("checklistItemId").longValue(), item.path("label").stringValue())));
        return items;
    }

    /** {@link #items}의 항목 번호를 그 순서대로. */
    public static List<Long> itemIds(JsonNode checklist) {
        return items(checklist).stream().map(Item::id).toList();
    }

    /** 체크리스트 저장 본문. version은 checklist가 준 본문의 것이다. 새 항목에는 번호 필드를 넣지 않는다. */
    public static String checklistBody(JsonNode checklist, List<Item> items) {
        List<Map<String, Object>> entries = new ArrayList<>();
        for (Item item : items) {
            Map<String, Object> entry = new LinkedHashMap<>();
            if (item.id() != null) {
                entry.put("checklistItemId", item.id());
            }
            entry.put("label", item.label());
            entries.add(entry);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("version", checklist.path("version").stringValue());
        body.put("items", entries);
        return JSON.writeValueAsString(body);
    }

    /** Origin을 붙인 체크리스트 저장(PUT) 요청. 쿠키는 부르는 쪽이 붙인다. */
    public static MockHttpServletRequestBuilder saveChecklistRequest(String body) {
        return Https.https(put(CHECKLIST)).header(HttpHeaders.ORIGIN, RealServerClient.ORIGIN)
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    /** 체크리스트 저장(PUT)이 200임을 확인하고 그 본문을 준다. */
    public static JsonNode saveChecklist(MockMvc mvc, Cookie cookie, String body) throws Exception {
        MvcResult result = mvc.perform(saveChecklistRequest(body).cookie(cookie)).andReturn();
        assertThat(result.getResponse().getStatus()).as("체크리스트 저장").isEqualTo(200);
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private static JsonNode read(MockMvc mvc, Cookie cookie, String path) throws Exception {
        MvcResult result = mvc.perform(Https.https(get(path)).cookie(cookie)).andReturn();
        assertThat(result.getResponse().getStatus()).as(path).isEqualTo(200);
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    /** 체크, 메모, 점수가 없는 기록의 {@link #create(MockMvc, Cookie, long, String)}. */
    public static long create(MockMvc mvc, Cookie cookie, long listingId, LocalDate visitedOn) throws Exception {
        return create(mvc, cookie, listingId, body(visitedOn, List.of(), null, null));
    }

    /** 기록 작성(POST)이 201임을 확인하고 번호를 준다. */
    public static long create(MockMvc mvc, Cookie cookie, long listingId, String body) throws Exception {
        MvcResult result = mvc.perform(createRequest(String.valueOf(listingId), body).cookie(cookie)).andReturn();
        assertThat(result.getResponse().getStatus()).as("기록 작성").isEqualTo(201);
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("visitLogId").longValue();
    }
}
