package estate.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

public final class ProblemExpectations {

    private static final ObjectMapper JSON = new ObjectMapper();

    private ProblemExpectations() {
    }

    public static void expectUnauthenticated(ResultActions actions) throws Exception {
        actions.andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    /** 입력값 하나가 틀린 400의 계약 예시. */
    public static String validationFailed(String pointer, String detail) {
        return """
                {"type": "https://example.com/problems/validation-failed", "title": "입력값이 올바르지 않습니다", "status": 400,
                 "detail": "입력값 하나를 확인해 주세요.", "code": "VALIDATION_FAILED", "errors": [{"pointer": "%s", "detail": "%s"}]}"""
                .formatted(pointer, detail);
    }

    /** MockMvc 응답의 상태 코드, application/problem+json, 본문 JSON이 계약 예시와 키까지 같다. */
    public static void expectExactProblem(MvcResult result, int status, String expectedJson) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(status);
        assertThat(MediaType.parseMediaType(result.getResponse().getContentType()).isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .as("Content-Type이 application/problem+json").isTrue();
        assertThat(JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))).isEqualTo(JSON.readTree(expectedJson));
    }

    /** 실제 서버 응답의 상태 코드, application/problem+json, 본문 JSON이 계약 예시와 키까지 같다. 본문 JSON을 준다. */
    public static JsonNode expectExactProblem(HttpResponse<String> response, int status, String expectedJson) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(MediaType.parseMediaType(response.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElseThrow())
                .isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)).as("Content-Type이 application/problem+json").isTrue();
        JsonNode body = JSON.readTree(response.body());
        assertThat(body).isEqualTo(JSON.readTree(expectedJson));
        return body;
    }
}
