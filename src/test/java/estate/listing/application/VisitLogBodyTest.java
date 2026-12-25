package estate.listing.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import estate.common.web.Problem;
import estate.common.web.ProblemCode;
import estate.common.web.ProblemException;
import estate.listing.application.ListingBodies.ChecklistEntry;
import estate.listing.application.ListingBodies.CreateVisitLog;
import estate.listing.application.ListingBodies.SaveChecklist;
import estate.listing.application.ListingBodies.UpdateVisitLog;
import estate.support.MutableClock;

/**
 * 007 B4: 기록 작성, 기록 수정, 체크리스트 저장 본문의 경계(007 research R4 표, contracts CreateVisitLog, UpdateVisitLog, SaveChecklist).
 * 스프링 없이 본다. 본문은 숫자 표기와 이스케이프가 바뀌지 않게 JSON 글자로 쓴다. 오늘은 한국 시간 2026-12-25다.
 */
class VisitLogBodyTest {

    /** 본문에서 그 필드를 뺀다는 표시. */
    private static final String ABSENT = "<absent>";
    private static final String TODAY = "2026-12-25";
    private static final List<String> STORED = List.of("채광", "통풍");

    private static final String RETRY = "잠시 후 다시 시도해 주세요.";
    private static final String UNREADABLE_BODY = "요청 본문을 읽을 수 없습니다.";
    private static final String UNKNOWN_FIELD = "알 수 없는 필드가 있습니다.";
    private static final String VISITED_ON = "방문일은 오늘이나 그 이전 날짜로 입력해 주세요.";
    private static final String MEMO = "메모는 2,000자 이하로 입력해 주세요.";
    private static final String SCORE = "점수는 1에서 5 사이여야 합니다.";
    private static final String TOO_MANY = "항목은 30개까지 둘 수 있습니다.";
    private static final String LABEL = "항목 이름은 1자 이상 20자 이하로 입력해 주세요.";
    private static final String SAME_LABEL = "같은 이름의 항목이 있습니다.";

    private final MutableClock clock = new MutableClock();
    private final ListingBodies bodies = new ListingBodies(new ObjectMapper(), clock);

    @BeforeEach
    void setUp() {
        clock.freezeAt(Instant.parse("2026-12-25T03:00:00Z"));
    }

    @Test
    @DisplayName("007/FR-003 007/FR-014: 올바른 세 본문은 보낸 값 그대로 해석된다")
    void readsValidBodies() {
        assertThat(bodies.createVisitLog(create()))
                .isEqualTo(new CreateVisitLog(LocalDate.of(2026, 10, 18), Set.of(1L, 3L), "거실이 밝음", 4));
        assertThat(bodies.updateVisitLog(update(), STORED))
                .isEqualTo(new UpdateVisitLog(LocalDate.of(2026, 10, 18), Set.of("통풍"), "거실이 밝음", 4));
        assertThat(bodies.checklist(checklist(item("3", "\"채광\""), item(ABSENT, "\"층간 소음\""), item("null", "\"주차\""))))
                .isEqualTo(new SaveChecklist("v1", List.of(new ChecklistEntry(3L, "채광"), new ChecklistEntry(null, "층간 소음"),
                        new ChecklistEntry(null, "주차"))));
    }

    @Test
    @DisplayName("007/FR-003 007/US1-5: 세 본문 모두 깨진 JSON, 빈 본문, 객체가 아닌 본문은 #의 읽을 수 없다는 문구다")
    void rejectsUnreadableBody() {
        for (String body : List.of("{\"visitedOn\": ", "", "[]")) {
            rejected(() -> bodies.createVisitLog(body), "#", UNREADABLE_BODY);
            rejected(() -> bodies.updateVisitLog(body, STORED), "#", UNREADABLE_BODY);
            rejected(() -> bodies.checklist(body), "#", UNREADABLE_BODY);
        }
    }

    @Test
    @DisplayName("007/FR-003 007/FR-014: 세 본문과 항목 안의 알 수 없는 필드는 #의 알 수 없는 필드 문구다")
    void rejectsUnknownField() {
        rejected(() -> bodies.createVisitLog(create("authorId", "1")), "#", UNKNOWN_FIELD);
        rejected(() -> bodies.updateVisitLog(update("authorId", "1"), STORED), "#", UNKNOWN_FIELD);
        rejected(() -> bodies.checklist(json(Map.of("version", "\"v1\"", "items", "[]", "householdId", "1"))), "#", UNKNOWN_FIELD);
        rejected(() -> bodies.checklist(checklist("{\"label\": \"채광\", \"sortOrder\": 1}")), "#", UNKNOWN_FIELD);
    }

    @Test
    @DisplayName("007/FR-003: 방문일은 오늘과 0001-01-01을 받는다")
    void acceptsVisitedOnBoundaries() {
        for (String date : List.of(TODAY, "0001-01-01")) {
            assertThat(bodies.createVisitLog(create("visitedOn", quoted(date))).visitedOn()).isEqualTo(LocalDate.parse(date));
            assertThat(bodies.updateVisitLog(update("visitedOn", quoted(date)), STORED).visitedOn()).isEqualTo(LocalDate.parse(date));
        }
    }

    @Test
    @DisplayName("007/FR-003 007/US1-5: 내일, 연도 0000, 없는 날짜, 다섯 자리 연도, 다른 형식, 빈 값과 글자가 아닌 방문일은 400이다")
    void rejectsVisitedOn() {
        for (String raw : List.of(ABSENT, "null", "20261018", "\"\"", "\"2026-12-26\"", "\"0000-01-01\"", "\"2026-02-30\"",
                "\"10000-01-01\"", "\"+10000-01-01\"", "\"2026-1-5\"", "\"2026/10/18\"")) {
            rejectedInBoth("visitedOn", raw, VISITED_ON);
        }
    }

    @Test
    @DisplayName("007/FR-003: 방문일의 오늘은 한국 시간 0시에 바뀐다(두 시각은 UTC로 같은 날)")
    void todayChangesAtSeoulMidnight() {
        clock.freezeAt(Instant.parse("2026-12-24T14:59:59Z"));
        rejectedInBoth("visitedOn", quoted(TODAY), VISITED_ON);

        clock.freezeAt(Instant.parse("2026-12-24T15:00:00Z"));
        assertThat(bodies.createVisitLog(create("visitedOn", quoted(TODAY))).visitedOn()).isEqualTo(LocalDate.parse(TODAY));
        assertThat(bodies.updateVisitLog(update("visitedOn", quoted(TODAY)), STORED).visitedOn()).isEqualTo(LocalDate.parse(TODAY));
    }

    @Test
    @DisplayName("007/FR-003: 체크한 항목 번호는 빈 배열을 받고 겹친 번호를 하나로 본다")
    void acceptsCheckedItemIds() {
        assertThat(bodies.createVisitLog(create("checkedItemIds", "[]")).checkedItemIds()).isEmpty();
        assertThat(bodies.createVisitLog(create("checkedItemIds", "[3, 1, 3]")).checkedItemIds()).containsExactlyInAnyOrder(1L, 3L);
    }

    @Test
    @DisplayName("007/FR-003: 체크한 항목 번호가 없거나 배열이 아니거나 1 이상의 정수가 아닌 원소가 있으면 400이다")
    void rejectsCheckedItemIds() {
        for (String raw : List.of(ABSENT, "null", "3", "[0]", "[3, \"1\"]", "[1.5]", "[9223372036854775808]")) {
            rejected(() -> bodies.createVisitLog(create("checkedItemIds", raw)), "#/checkedItemIds", RETRY);
        }
    }

    @Test
    @DisplayName("007/FR-003: 체크한 항목 이름은 빈 배열을 받고 겹친 이름을 하나로 본다")
    void acceptsCheckedLabels() {
        assertThat(bodies.updateVisitLog(update("checkedLabels", "[]"), STORED).checkedLabels()).isEmpty();
        assertThat(bodies.updateVisitLog(update("checkedLabels", "[\"통풍\", \"채광\", \"통풍\"]"), STORED).checkedLabels())
                .containsExactlyInAnyOrder("채광", "통풍");
    }

    @Test
    @DisplayName("007/FR-003: 체크한 항목 이름이 없거나 배열이 아니거나 글자가 아닌 원소나 그 기록에 저장되지 않은 이름이 있으면 400이다")
    void rejectsCheckedLabels() {
        for (String raw : List.of(ABSENT, "null", "\"채광\"", "[\"채광\", 1]", "[\"채광\", \"소음\"]")) {
            rejected(() -> bodies.updateVisitLog(update("checkedLabels", raw), STORED), "#/checkedLabels", RETRY);
        }
    }

    @Test
    @DisplayName("007/FR-003: 메모는 앞뒤 공백을 뺀 2,000자(이모지는 한 글자)까지 받고 안의 줄바꿈을 유지하며, 없음과 null과 공백만은 비운다")
    void acceptsMemo() {
        String longest = "가".repeat(1998) + "😀😀";
        assertMemo(quoted(longest), longest);
        assertMemo("\"  " + longest + "\\n\"", longest);
        assertMemo("\" \\n첫 줄\\n둘째 줄\\t \"", "첫 줄\n둘째 줄");
        for (String empty : List.of(ABSENT, "null", "\"\"", "\" \\n\\t \"")) {
            assertMemo(empty, null);
        }
    }

    @Test
    @DisplayName("007/FR-003 007/US1-5: 메모가 2,001자이거나 글자가 아니면 400이다")
    void rejectsMemo() {
        for (String raw : List.of(quoted("가".repeat(2000) + "😀"), "123")) {
            rejectedInBoth("memo", raw, MEMO);
        }
    }

    @Test
    @DisplayName("007/FR-003: 메모의 U+0000과 짝이 없는 서로게이트는 길이와 같은 문구의 400이고, 짝이 맞는 이모지는 받는다")
    void rejectsUnstorableMemo() {
        for (String raw : List.of("\"메모\\u0000\"", "\"메모\\ud83d\"", "\"\\ude00메모\"", "\"메모\\ud800\"",
                "\"메모\\udfff\"")) {
            rejectedInBoth("memo", raw, MEMO);
        }
        assertMemo("\"메모\\ud83d\\ude00\"", "메모😀");
    }

    @Test
    @DisplayName("007/FR-003: 점수는 1과 5를 받고, 없음과 null은 비운다")
    void acceptsScore() {
        assertScore("1", 1);
        assertScore("5", 5);
        assertScore("null", null);
        assertScore(ABSENT, null);
    }

    @Test
    @DisplayName("007/FR-003: 점수가 0, 6, 실수, 글자면 400이다")
    void rejectsScore() {
        for (String raw : List.of("0", "6", "4.5", "4.0", "\"4\"")) {
            rejectedInBoth("score", raw, SCORE);
        }
    }

    @Test
    @DisplayName("007/FR-014: 체크리스트의 version이 없거나 글자가 아니면 400이다")
    void rejectsVersion() {
        for (String raw : List.of(ABSENT, "null", "1")) {
            rejected(() -> bodies.checklist(checklistBody(raw, "[]")), "#/version", RETRY);
        }
    }

    @Test
    @DisplayName("007/FR-014: 항목은 0개와 30개를 받고 보낸 순서를 유지한다")
    void acceptsItemCounts() {
        assertThat(bodies.checklist(checklist()).items()).isEmpty();
        assertThat(bodies.checklist(checklist(items(30))).items()).extracting(ChecklistEntry::label)
                .containsExactlyElementsOf(IntStream.range(0, 30).mapToObj(i -> "항목" + i).toList());
    }

    @Test
    @DisplayName("007/FR-014 007/US3-6: 항목이 31개면 #/items의 개수 문구이고, 배열이 아니거나 객체가 아닌 원소는 #/items의 다시 시도 문구다")
    void rejectsItems() {
        rejected(() -> bodies.checklist(checklist(items(31))), "#/items", TOO_MANY);
        for (String raw : List.of(ABSENT, "null", "{}", "[\"채광\"]")) {
            rejected(() -> bodies.checklist(checklistBody("\"v1\"", raw)), "#/items", RETRY);
        }
    }

    @Test
    @DisplayName("007/FR-014: 항목 번호가 1 이상의 정수가 아니거나 앞 항목과 같은 번호면 그 항목의 번호를 가리키는 400이다")
    void rejectsItemId() {
        for (String raw : List.of("0", "\"4\"", "1.5", "3", "9223372036854775808")) {
            rejected(() -> bodies.checklist(checklist(item("3", "\"채광\""), item(raw, "\"통풍\""))),
                    "#/items/1/checklistItemId", RETRY);
        }
    }

    @Test
    @DisplayName("007/FR-014: 항목 이름은 앞뒤 공백을 뺀 1자와 20자(이모지는 한 글자)를 받는다")
    void acceptsLabelBoundaries() {
        String longest = "가".repeat(19) + "😀";
        assertThat(bodies.checklist(checklist(item(ABSENT, "\" 창 \""), item(ABSENT, "\" " + longest + " \""))).items())
                .containsExactly(new ChecklistEntry(null, "창"), new ChecklistEntry(null, longest));
    }

    @Test
    @DisplayName("007/FR-014 007/US3-5: 항목 이름이 없거나 비었거나 21자거나 글자가 아니거나 저장할 수 없는 글자가 있으면 그 항목 이름을 가리키는 400이다")
    void rejectsLabel() {
        for (String raw : List.of(ABSENT, "null", "7", "\"\"", "\"  \"", quoted("가".repeat(20) + "😀"),
                "\"이름\\u0000\"", "\"이름\\ud83d\"", "\"\\ude00이름\"")) {
            rejected(() -> bodies.checklist(checklist(item("3", "\"채광\""), item(ABSENT, raw))), "#/items/1/label", LABEL);
        }
        assertThat(bodies.checklist(checklist(item(ABSENT, "\"이름\\ud83d\\ude00\""))).items())
                .containsExactly(new ChecklistEntry(null, "이름😀"));
    }

    @Test
    @DisplayName("007/FR-014 007/US3-5: 앞뒤 공백을 뺀 이름이 앞 항목과 같으면 뒤의 항목을 가리키고, 그 이름이 21자면 앞 항목의 길이 문구가 먼저다")
    void rejectsSameLabel() {
        rejected(() -> bodies.checklist(checklist(item("3", "\"채광\""), item("4", "\"통풍\""), item(ABSENT, "\" 채광 \""))),
                "#/items/2/label", SAME_LABEL);
        String tooLong = quoted("가".repeat(21));
        rejected(() -> bodies.checklist(checklist(item("3", tooLong), item(ABSENT, tooLong))), "#/items/0/label", LABEL);
    }

    @Test
    @DisplayName("007/FR-003 007/FR-014: 여러 필드가 틀리면 research R4 표의 순서에서 처음 걸린 하나만 알린다")
    void reportsFirstInTableOrder() {
        rejected(() -> bodies.createVisitLog(create("visitedOn", "null", "checkedItemIds", "null")), "#/visitedOn", VISITED_ON);
        rejected(() -> bodies.createVisitLog(create("checkedItemIds", "null", "memo", "1")), "#/checkedItemIds", RETRY);
        rejected(() -> bodies.createVisitLog(create("memo", "1", "score", "0")), "#/memo", MEMO);
        rejected(() -> bodies.updateVisitLog(update("visitedOn", "null", "checkedLabels", "null"), STORED), "#/visitedOn", VISITED_ON);
        rejected(() -> bodies.updateVisitLog(update("checkedLabels", "[\"소음\"]", "memo", "1"), STORED), "#/checkedLabels", RETRY);
        rejected(() -> bodies.updateVisitLog(update("memo", "1", "score", "0"), STORED), "#/memo", MEMO);
        rejected(() -> bodies.checklist(checklistBody("null", "null")), "#/version", RETRY);
        rejected(() -> bodies.checklist(checklist(item("3", "\"\""), item("0", "\"통풍\""))), "#/items/0/label", LABEL);
        rejected(() -> bodies.checklist(checklist(item("0", "\"\""))), "#/items/0/checklistItemId", RETRY);
    }

    @Test
    @DisplayName("007/FR-003 007/FR-014: 거절한 예외의 메시지는 코드 이름뿐이고 보낸 메모, 이름, 날짜와 원인 예외가 없다")
    void exceptionHasNoInput() {
        String memo = "가짜메모WR11";
        String label = "가짜이름WR22";
        assertHidden(rejected(() -> bodies.createVisitLog("{\"memo\": \"" + memo + "\", "), "#", UNREADABLE_BODY), memo);
        assertHidden(rejected(() -> bodies.createVisitLog(create("memo", "\"" + memo + "\\u0000\"")), "#/memo", MEMO), memo);
        assertHidden(rejected(() -> bodies.createVisitLog(create("visitedOn", "\"2026-02-30\"", "memo", quoted(memo))),
                "#/visitedOn", VISITED_ON), memo, "2026-02-30");
        assertHidden(rejected(() -> bodies.updateVisitLog(update("checkedLabels", "[\"" + label + "\"]"), STORED),
                "#/checkedLabels", RETRY), label);
        assertHidden(rejected(() -> bodies.checklist(checklist(item("3", quoted(label)), item("4", quoted(label)))),
                "#/items/1/label", SAME_LABEL), label);
    }

    private static void assertHidden(ProblemException e, String... sent) {
        assertThat(e.getMessage()).isEqualTo("VALIDATION_FAILED");
        assertThat(e.getCause()).isNull();
        assertThat(e.toString()).doesNotContain(sent);
        assertThat(e.problem().toString()).doesNotContain(sent);
    }

    private void assertMemo(String raw, String expected) {
        assertThat(bodies.createVisitLog(create("memo", raw)).memo()).isEqualTo(expected);
        assertThat(bodies.updateVisitLog(update("memo", raw), STORED).memo()).isEqualTo(expected);
    }

    private void assertScore(String raw, Integer expected) {
        assertThat(bodies.createVisitLog(create("score", raw)).score()).isEqualTo(expected);
        assertThat(bodies.updateVisitLog(update("score", raw), STORED).score()).isEqualTo(expected);
    }

    private void rejectedInBoth(String field, String raw, String detail) {
        rejected(() -> bodies.createVisitLog(create(field, raw)), "#/" + field, detail);
        rejected(() -> bodies.updateVisitLog(update(field, raw), STORED), "#/" + field, detail);
    }

    /** 400 VALIDATION_FAILED이고 errors가 이 하나뿐이다. */
    private static ProblemException rejected(ThrowingCallable call, String pointer, String detail) {
        ProblemException e = catchThrowableOfType(ProblemException.class, call);
        assertThat(e).as("거절되어야 하는 본문: %s", pointer).isNotNull();
        assertThat(e.problem().code()).isEqualTo(ProblemCode.VALIDATION_FAILED);
        assertThat(e.problem().errors()).containsExactly(new Problem.FieldError(pointer, detail));
        return e;
    }

    // 본문의 필드는 표와 반대 순서로 적는다. 본문에 나온 순서로 확인하는 구현이면 순서 테스트가 실패한다
    private static String create(String... changes) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("score", "4");
        fields.put("memo", "\"거실이 밝음\"");
        fields.put("checkedItemIds", "[3, 1]");
        fields.put("visitedOn", "\"2026-10-18\"");
        return changed(fields, changes);
    }

    private static String update(String... changes) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("score", "4");
        fields.put("memo", "\"거실이 밝음\"");
        fields.put("checkedLabels", "[\"통풍\"]");
        fields.put("visitedOn", "\"2026-10-18\"");
        return changed(fields, changes);
    }

    private static String checklist(String... items) {
        return checklistBody("\"v1\"", "[" + String.join(", ", items) + "]");
    }

    private static String checklistBody(String version, String items) {
        return changed(new LinkedHashMap<>(), "items", items, "version", version);
    }

    private static String item(String id, String label) {
        return changed(new LinkedHashMap<>(), "label", label, "checklistItemId", id);
    }

    private static String[] items(int count) {
        return IntStream.range(0, count).mapToObj(i -> item(ABSENT, "\"항목" + i + "\"")).toArray(String[]::new);
    }

    /** changes는 필드 이름과 JSON 값을 번갈아 적는다. */
    private static String changed(Map<String, String> fields, String... changes) {
        for (int i = 0; i < changes.length; i += 2) {
            fields.put(changes[i], changes[i + 1]);
        }
        return json(fields);
    }

    private static String json(Map<String, String> fields) {
        return fields.entrySet().stream().filter(field -> !field.getValue().equals(ABSENT))
                .map(field -> "\"" + field.getKey() + "\": " + field.getValue()).collect(Collectors.joining(", ", "{", "}"));
    }

    private static String quoted(String text) {
        return "\"" + text + "\"";
    }
}
