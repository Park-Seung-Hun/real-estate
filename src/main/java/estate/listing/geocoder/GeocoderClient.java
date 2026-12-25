package estate.listing.geocoder;

import java.net.URI;
import java.net.http.HttpClient;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;

import estate.listing.geocoder.GeocodeResult.Status;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 브이월드 지오코더로 주소를 좌표로 변환한다(research R4). 재시도하지 않는다.
 * 주소, 키, 요청 주소, 응답 본문, 예외 객체는 로그에 넘기지 않고 이유의 종류만 남긴다(research R7).
 */
@Component
public class GeocoderClient {

    private static final Logger log = LoggerFactory.getLogger(GeocoderClient.class);

    private static final Set<String> ERROR_CODES = Set.of("PARAM_REQUIRED", "INVALID_TYPE", "INVALID_RANGE",
            "INVALID_KEY", "INCORRECT_KEY", "UNAVAILABLE_KEY", "OVER_REQUEST_LIMIT", "SYSTEM_ERROR", "UNKNOWN_ERROR");

    private final GeocoderProperties properties;
    private final ObjectMapper json;
    private final RestClient restClient;

    public GeocoderClient(GeocoderProperties properties, ObjectMapper json) {
        this.properties = properties;
        this.json = json;
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(properties.connectTimeout()).build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(properties.readTimeout());
        this.restClient = RestClient.builder().requestFactory(requestFactory).build();
    }

    /** 지번으로 먼저 찾고 없으면 도로명으로 한 번 더 찾는다. 예외를 던지지 않는다. */
    public GeocodeResult geocode(String address) {
        GeocodeResult parcel = request(address, "PARCEL");
        return parcel.status() == Status.NOT_FOUND ? request(address, "ROAD") : parcel;
    }

    private GeocodeResult request(String address, String type) {
        URI uri;
        try {
            uri = buildUri(address, type);
        } catch (RuntimeException e) {
            return unavailable("요청 주소를 만들지 못함");
        }
        ResponseEntity<byte[]> response;
        try {
            response = restClient.get().uri(uri).retrieve().toEntity(byte[].class);
        } catch (RestClientResponseException e) {
            return unavailable("HTTP " + e.getStatusCode().value());
        } catch (ResourceAccessException e) {
            return unavailable((e.getCause() != null ? e.getCause() : e).getClass().getSimpleName());
        } catch (RuntimeException e) {
            return unavailable(e.getClass().getSimpleName());
        }
        if (response.getStatusCode().value() != 200) {
            return unavailable("HTTP " + response.getStatusCode().value());
        }
        try {
            return parse(json.readTree(response.getBody()).path("response"));
        } catch (RuntimeException e) {
            return unavailable("해석하지 못한 응답");
        }
    }

    /** 값은 모두 템플릿 변수로 넘겨 엄격 인코딩한다. */
    private URI buildUri(String address, String type) {
        Map<String, Object> values = new HashMap<>();
        values.put("key", properties.key());
        values.put("address", address);
        UriComponentsBuilder builder = UriComponentsBuilder.fromUriString(properties.baseUrl())
                .queryParam("service", "address")
                .queryParam("version", "2.0")
                .queryParam("request", "GetCoord")
                .queryParam("key", "{key}")
                .queryParam("address", "{address}")
                .queryParam("type", type)
                .queryParam("format", "json")
                .queryParam("crs", "EPSG:4326")
                .queryParam("refine", "true")
                .queryParam("simple", "false");
        if (properties.domain() != null) {
            builder.queryParam("domain", "{domain}");
            values.put("domain", properties.domain());
        }
        return builder.encode().buildAndExpand(values).toUri();
    }

    private static GeocodeResult parse(JsonNode response) {
        String status = response.path("status").asString("");
        if (status.equals("NOT_FOUND")) {
            return without(Status.NOT_FOUND);
        }
        if (status.equals("ERROR")) {
            String code = response.path("error").path("code").asString("");
            String reason = ERROR_CODES.contains(code) ? code : "알 수 없는 코드";
            if (code.equals("OVER_REQUEST_LIMIT")) {
                warn(reason);
                return without(Status.LIMIT_EXCEEDED);
            }
            return unavailable(reason);
        }
        JsonNode point = response.path("result").path("point");
        double lng = Double.parseDouble(point.path("x").asString(""));
        double lat = Double.parseDouble(point.path("y").asString(""));
        // NaN은 어떤 비교도 참이 아니라 범위 안인지를 먼저 확인하고 부정한다
        if (!status.equals("OK") || !(lng >= -180 && lng <= 180 && lat >= -90 && lat <= 90)) {
            return unavailable("해석하지 못한 응답");
        }
        String matched = response.path("refined").path("text").asString("");
        return new GeocodeResult(Status.FOUND, lat, lng, matched.isBlank() ? null : matched);
    }

    private static GeocodeResult unavailable(String reason) {
        warn(reason);
        return without(Status.UNAVAILABLE);
    }

    private static void warn(String reason) {
        log.warn("지오코더 호출 실패: {}", reason);
    }

    private static GeocodeResult without(Status status) {
        return new GeocodeResult(status, null, null, null);
    }
}
