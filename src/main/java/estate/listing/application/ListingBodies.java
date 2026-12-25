package estate.listing.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import estate.common.Strings;
import estate.common.web.Problem;
import estate.common.web.ProblemCode;
import estate.common.web.ProblemException;
import estate.listing.domain.ListingStatus;
import estate.listing.domain.PriceSource;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 매물 등록, 수정, 상태 변경, 호가 추가 본문의 해석과 검증(004 research R8, R10)과 입력한 주소 본문의 해석(005 research R3),
 * 임장 기록 작성, 기록 수정, 체크리스트 저장 본문의 해석(007 research R4). 004 research R8과 007 research R4 표의 순서에서 처음 걸린 필드 하나를
 * 400으로 알린다.
 * detail은 고정 문구이고, 본문 값은 예외와 로그에 담지 않는다.
 */
@Component
public class ListingBodies {

    public record CreateListing(long complexId, String dong, String ho, BigDecimal exclusiveArea, String address,
            Instant visitAt, long askingPrice, PriceSource priceSource, LocalDate checkedOn) {
    }

    public record UpdateListing(String dong, String ho, BigDecimal exclusiveArea, String address, Instant visitAt,
            long version) {
    }

    public record UpdateStatus(ListingStatus status) {
    }

    public record AddAskingPrice(long askingPrice, PriceSource priceSource, LocalDate checkedOn) {
    }

    public record CreateVisitLog(LocalDate visitedOn, Set<Long> checkedItemIds, String memo, Integer score) {
    }

    public record UpdateVisitLog(LocalDate visitedOn, Set<String> checkedLabels, String memo, Integer score) {
    }

    public record ChecklistEntry(Long checklistItemId, String label) {
    }

    public record SaveChecklist(String version, List<ChecklistEntry> items) {
    }

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final Set<String> CREATE_FIELDS = Set.of("complexId", "dong", "ho", "exclusiveArea", "address",
            "visitAt", "askingPrice", "priceSource", "checkedOn");
    private static final Set<String> UPDATE_FIELDS = Set.of("dong", "ho", "exclusiveArea", "address", "visitAt",
            "version");
    private static final Set<String> STATUS_FIELDS = Set.of("status");
    private static final Set<String> ASKING_PRICE_FIELDS = Set.of("askingPrice", "priceSource", "checkedOn");
    private static final Set<String> LOCATION_FIELDS = Set.of("address");
    private static final Set<String> CREATE_VISIT_LOG_FIELDS = Set.of("visitedOn", "checkedItemIds", "memo", "score");
    private static final Set<String> UPDATE_VISIT_LOG_FIELDS = Set.of("visitedOn", "checkedLabels", "memo", "score");
    private static final Set<String> CHECKLIST_FIELDS = Set.of("version", "items");
    private static final Set<String> CHECKLIST_ENTRY_FIELDS = Set.of("checklistItemId", "label");

    private static final String RETRY = "잠시 후 다시 시도해 주세요.";
    private static final Map<String, String> DETAILS = Map.ofEntries(
            Map.entry("complexId", RETRY),
            Map.entry("dong", "동은 1자 이상 20자 이하로 입력해 주세요."),
            Map.entry("ho", "호는 20자 이하로 입력해 주세요."),
            Map.entry("exclusiveArea", "전용면적은 1.00부터 999.99까지 입력해 주세요."),
            Map.entry("address", "주소는 1자 이상 100자 이하로 입력해 주세요."),
            Map.entry("visitAt", "방문 일시를 날짜와 시각으로 입력해 주세요."),
            Map.entry("askingPrice", "호가는 1만원부터 9,999,999만원까지 정수로 입력해 주세요."),
            Map.entry("priceSource", "호가 출처를 목록에서 골라 주세요."),
            Map.entry("checkedOn", "호가 확인 날짜는 오늘이나 그 이전 날짜로 입력해 주세요."),
            Map.entry("version", RETRY),
            Map.entry("status", RETRY),
            Map.entry("visitedOn", "방문일은 오늘이나 그 이전 날짜로 입력해 주세요."),
            Map.entry("checkedItemIds", RETRY),
            Map.entry("checkedLabels", RETRY),
            Map.entry("memo", "메모는 2,000자 이하로 입력해 주세요."),
            Map.entry("score", "점수는 1에서 5 사이여야 합니다."),
            Map.entry("items", RETRY));

    // 둘째 자리로 반올림한 값이 1.00~999.99가 되는 원값의 범위
    private static final BigDecimal AREA_FROM = new BigDecimal("0.995");
    private static final BigDecimal AREA_BELOW = new BigDecimal("999.995");

    // LocalDateTime과 LocalDate의 parse는 부호가 붙은 다섯 자리 넘는 연도도 받으므로 모양을 먼저 확인한다
    private static final Pattern DATE_TIME = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}");
    private static final Pattern DATE = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");

    private final ObjectMapper json;
    private final Clock clock;

    ListingBodies(ObjectMapper json, Clock clock) {
        this.json = json;
        this.clock = clock;
    }

    // 생성자 인자는 왼쪽부터 평가하므로 인자 순서가 필드 확인 순서다
    public CreateListing create(String body) {
        JsonNode node = object(body, CREATE_FIELDS);
        return new CreateListing(integer(node, "complexId", 1, Long.MAX_VALUE), text(node, "dong", 1, 20), ho(node),
                exclusiveArea(node), text(node, "address", 1, 100), visitAt(node),
                price(node),
                choice(node, "priceSource", PriceSource.values(), PriceSource::dbValue), date(node, "checkedOn"));
    }

    public UpdateListing update(String body) {
        JsonNode node = object(body, UPDATE_FIELDS);
        return new UpdateListing(text(node, "dong", 1, 20), ho(node), exclusiveArea(node),
                text(node, "address", 1, 100), visitAt(node), integer(node, "version", 0, Long.MAX_VALUE));
    }

    public UpdateStatus status(String body) {
        JsonNode node = object(body, STATUS_FIELDS);
        return new UpdateStatus(choice(node, "status", ListingStatus.values(), ListingStatus::dbValue));
    }

    public AddAskingPrice askingPrice(String body) {
        JsonNode node = object(body, ASKING_PRICE_FIELDS);
        return new AddAskingPrice(price(node),
                choice(node, "priceSource", PriceSource.values(), PriceSource::dbValue), date(node, "checkedOn"));
    }

    public CreateVisitLog createVisitLog(String body) {
        JsonNode node = object(body, CREATE_VISIT_LOG_FIELDS);
        return new CreateVisitLog(date(node, "visitedOn"), checkedItemIds(node), memo(node), score(node));
    }

    /** storedLabels는 그 기록에 저장된 항목 이름이다. */
    public UpdateVisitLog updateVisitLog(String body, Collection<String> storedLabels) {
        JsonNode node = object(body, UPDATE_VISIT_LOG_FIELDS);
        return new UpdateVisitLog(date(node, "visitedOn"), checkedLabels(node, storedLabels), memo(node), score(node));
    }

    /** 항목 번호가 현재 항목에 있는지는 확인하지 않는다(버전 비교 뒤의 일). */
    public SaveChecklist checklist(String body) {
        JsonNode node = object(body, CHECKLIST_FIELDS);
        JsonNode version = node.path("version");
        if (!version.isString()) {
            throw invalid("version");
        }
        return new SaveChecklist(version.stringValue(), checklistEntries(node));
    }

    /** 앞뒤 공백을 뺀 주소. */
    public String location(String body) {
        return text(object(body, LOCATION_FIELDS), "address", 1, 100);
    }

    private JsonNode object(String body, Set<String> fields) {
        JsonNode node = null;
        if (body != null && !body.isBlank()) {
            try {
                // 기본 설정은 소수를 double로 읽어 받은 글자와 다른 값이 된다
                node = json.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree(body);
            } catch (JacksonException | NumberFormatException e) {
                // 지수가 int 범위를 넘는 수는 NumberFormatException이다. 두 예외 모두 메시지에 본문 일부가 있어 원인으로 붙이지 않는다
                node = null;
            }
        }
        if (node == null || !node.isObject()) {
            throw invalidBody("요청 본문을 읽을 수 없습니다.");
        }
        if (!fields.containsAll(node.propertyNames())) {
            throw invalidBody("알 수 없는 필드가 있습니다.");
        }
        return node;
    }

    private static long integer(JsonNode node, String field, long min, long max) {
        JsonNode value = node.path(field);
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < min
                || value.longValue() > max) {
            throw invalid(field);
        }
        return value.longValue();
    }

    /** 앞뒤 공백을 뺀 값. 글자 수는 코드 포인트로 센다. */
    private static String text(JsonNode node, String field, int min, int max) {
        JsonNode value = node.path(field);
        if (!value.isString()) {
            throw invalid(field);
        }
        String text = Strings.strip(value.stringValue());
        int length = text.codePointCount(0, text.length());
        if (length < min || length > max) {
            throw invalid(field);
        }
        return text;
    }

    private static String ho(JsonNode node) {
        if (isEmpty(node.path("ho"))) {
            return null;
        }
        String ho = text(node, "ho", 0, 20);
        return ho.isEmpty() ? null : ho;
    }

    private static BigDecimal exclusiveArea(JsonNode node) {
        JsonNode value = node.path("exclusiveArea");
        if (!value.isNumber()) {
            throw invalid("exclusiveArea");
        }
        BigDecimal area = value.decimalValue();
        // 범위를 먼저 확인한다: 1e999999999 같은 값에 setScale을 부르면 거대한 수를 만든다
        if (area.compareTo(AREA_FROM) < 0 || area.compareTo(AREA_BELOW) >= 0 || area.stripTrailingZeros().scale() > 4) {
            throw invalid("exclusiveArea");
        }
        return area.setScale(2, RoundingMode.HALF_UP);
    }

    private static Instant visitAt(JsonNode node) {
        JsonNode value = node.path("visitAt");
        if (isEmpty(value)) {
            return null;
        }
        if (value.isString() && DATE_TIME.matcher(value.stringValue()).matches()) {
            try {
                LocalDateTime time = LocalDateTime.parse(value.stringValue());
                if (time.getYear() > 0) {
                    return time.atZone(SEOUL).toInstant();
                }
            } catch (DateTimeParseException e) {
                // 없는 날짜와 시각은 아래 400. 예외 메시지에 입력 값이 있어 버린다
            }
        }
        throw invalid("visitAt");
    }

    private static long price(JsonNode node) {
        return integer(node, "askingPrice", 1, 9_999_999);
    }

    private LocalDate date(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (value.isString() && DATE.matcher(value.stringValue()).matches()) {
            try {
                LocalDate date = LocalDate.parse(value.stringValue());
                if (date.getYear() > 0 && !date.isAfter(LocalDate.ofInstant(clock.instant(), SEOUL))) {
                    return date;
                }
            } catch (DateTimeParseException e) {
                // 없는 날짜는 아래 400. 예외 메시지에 입력 값이 있어 버린다
            }
        }
        throw invalid(field);
    }

    private static Set<Long> checkedItemIds(JsonNode node) {
        Set<Long> ids = new HashSet<>();
        for (JsonNode value : array(node, "checkedItemIds")) {
            if (!isId(value)) {
                throw invalid("checkedItemIds");
            }
            ids.add(value.longValue());
        }
        return ids;
    }

    private static Set<String> checkedLabels(JsonNode node, Collection<String> storedLabels) {
        Set<String> labels = new HashSet<>();
        for (JsonNode value : array(node, "checkedLabels")) {
            if (!value.isString() || !storedLabels.contains(value.stringValue())) {
                throw invalid("checkedLabels");
            }
            labels.add(value.stringValue());
        }
        return labels;
    }

    private static String memo(JsonNode node) {
        if (isEmpty(node.path("memo"))) {
            return null;
        }
        String memo = text(node, "memo", 0, 2000);
        if (!isStorable(memo)) {
            throw invalid("memo");
        }
        return memo.isEmpty() ? null : memo;
    }

    private static Integer score(JsonNode node) {
        return isEmpty(node.path("score")) ? null : (int) integer(node, "score", 1, 5);
    }

    private static List<ChecklistEntry> checklistEntries(JsonNode node) {
        JsonNode items = array(node, "items");
        if (items.size() > 30) {
            throw validationFailed("#/items", "항목은 30개까지 둘 수 있습니다.");
        }
        List<ChecklistEntry> entries = new ArrayList<>();
        Set<Long> ids = new HashSet<>();
        Set<String> labels = new HashSet<>();
        for (JsonNode item : items) {
            if (!item.isObject()) {
                throw invalid("items");
            }
            if (!CHECKLIST_ENTRY_FIELDS.containsAll(item.propertyNames())) {
                throw invalidBody("알 수 없는 필드가 있습니다.");
            }
            String pointer = "#/items/" + entries.size();
            JsonNode idValue = item.path("checklistItemId");
            Long id = null;
            if (!isEmpty(idValue)) {
                if (!isId(idValue) || !ids.add(idValue.longValue())) {
                    throw validationFailed(pointer + "/checklistItemId", RETRY);
                }
                id = idValue.longValue();
            }
            JsonNode labelValue = item.path("label");
            String label = labelValue.isString() ? Strings.strip(labelValue.stringValue()) : "";
            int length = label.codePointCount(0, label.length());
            if (length < 1 || length > 20 || !isStorable(label)) {
                throw validationFailed(pointer + "/label", "항목 이름은 1자 이상 20자 이하로 입력해 주세요.");
            }
            if (!labels.add(label)) {
                throw validationFailed(pointer + "/label", "같은 이름의 항목이 있습니다.");
            }
            entries.add(new ChecklistEntry(id, label));
        }
        return entries;
    }

    /** 현재 항목에 없는 번호. 확인은 버전 비교 뒤에 저장 서비스가 한다. */
    static ProblemException unknownItem(int index) {
        return validationFailed("#/items/" + index + "/checklistItemId", RETRY);
    }

    private static JsonNode array(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (!value.isArray()) {
            throw invalid(field);
        }
        return value;
    }

    private static boolean isId(JsonNode value) {
        return value.isIntegralNumber() && value.canConvertToLong() && value.longValue() >= 1;
    }

    // PostgreSQL text는 U+0000을 저장하지 못하고, 짝이 없는 서로게이트는 다른 글자로 바뀌어 저장된다
    private static boolean isStorable(String text) {
        return text.codePoints()
                .noneMatch(c -> c == 0 || c >= Character.MIN_SURROGATE && c <= Character.MAX_SURROGATE);
    }

    private static <E> E choice(JsonNode node, String field, E[] choices, Function<E, String> dbValue) {
        JsonNode value = node.path(field);
        if (!value.isString()) {
            throw invalid(field);
        }
        return Arrays.stream(choices).filter(c -> dbValue.apply(c).equals(value.stringValue())).findFirst()
                .orElseThrow(() -> invalid(field));
    }

    private static boolean isEmpty(JsonNode value) {
        return value.isMissingNode() || value.isNull();
    }

    private static ProblemException invalid(String field) {
        return validationFailed("#/" + field, DETAILS.get(field));
    }

    private static ProblemException invalidBody(String detail) {
        return validationFailed("#", detail);
    }

    private static ProblemException validationFailed(String pointer, String detail) {
        return new ProblemException(ProblemCode.VALIDATION_FAILED, List.of(new Problem.FieldError(pointer, detail)));
    }
}
