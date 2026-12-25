package estate.listing.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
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
 * 매물 등록, 수정, 상태 변경, 호가 추가 본문의 해석과 검증(004 research R8, R10)과 입력한 주소 본문의 해석(005 research R3). 004 research R8 표의
 * 순서에서 처음 걸린 필드 하나를 400으로 알린다.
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

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final Set<String> CREATE_FIELDS = Set.of("complexId", "dong", "ho", "exclusiveArea", "address",
            "visitAt", "askingPrice", "priceSource", "checkedOn");
    private static final Set<String> UPDATE_FIELDS = Set.of("dong", "ho", "exclusiveArea", "address", "visitAt",
            "version");
    private static final Set<String> STATUS_FIELDS = Set.of("status");
    private static final Set<String> ASKING_PRICE_FIELDS = Set.of("askingPrice", "priceSource", "checkedOn");
    private static final Set<String> LOCATION_FIELDS = Set.of("address");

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
            Map.entry("status", RETRY));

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
                choice(node, "priceSource", PriceSource.values(), PriceSource::dbValue), checkedOn(node));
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
                choice(node, "priceSource", PriceSource.values(), PriceSource::dbValue), checkedOn(node));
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

    private LocalDate checkedOn(JsonNode node) {
        JsonNode value = node.path("checkedOn");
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
        throw invalid("checkedOn");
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
