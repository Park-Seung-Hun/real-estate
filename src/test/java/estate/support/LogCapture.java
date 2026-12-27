package estate.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.function.Executable;
import org.slf4j.LoggerFactory;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;

/** 로그 유출 테스트 도우미. {@code OutputCaptureExtension}이 붙잡은 출력을 본다. */
public final class LogCapture {

    /** 알림 발송 실패 로그의 문구. */
    public static final String DELIVERY_FAILED = "알림 발송 실패";

    private static final String MARKER = "log-capture-marker";

    private LogCapture() {
    }

    /** estate와 HTTP 클라이언트 로거를 DEBUG로 바꾸고 scenario를 돌린 뒤 되돌린다. */
    public static void atDebugLevel(CapturedOutput output, Executable scenario) throws Throwable {
        atDebugLevel(output, List.of("estate", "org.springframework.web.client"), scenario);
    }

    /** loggers를 DEBUG로 바꾸고 scenario를 돌린 뒤 되돌린다. */
    public static void atDebugLevel(CapturedOutput output, List<String> loggers, Executable scenario) throws Throwable {
        LoggingSystem logging = LoggingSystem.get(LogCapture.class.getClassLoader());
        loggers.forEach(logger -> logging.setLogLevel(logger, LogLevel.DEBUG));
        try {
            scenario.execute();
            for (String logger : loggers) {
                LoggerFactory.getLogger(logger + ".LeakTest").debug("debug-marker-{}", logger);
                assertThat(output.getAll()).as("전제: DEBUG 로그가 남음").contains("debug-marker-" + logger);
            }
        } finally {
            loggers.forEach(logger -> logging.setLogLevel(logger, null));
        }
    }

    /** logStart 뒤의 출력. 표시 한 줄을 남겨 출력을 붙잡고 있는지 확인한다. */
    public static String logSince(int logStart, CapturedOutput output) {
        LoggerFactory.getLogger(LogCapture.class).warn(MARKER);
        String log = output.getAll().substring(logStart);
        assertThat(log).as("로그 출력을 붙잡고 있다").contains(MARKER);
        return log;
    }

    /** {@link #logSince}의 줄에서 표시 한 줄을 뺀 것. */
    public static List<String> linesSince(int logStart, CapturedOutput output) {
        return logSince(logStart, output).lines().filter(line -> !line.contains(MARKER)).toList();
    }

    /** 알림 발송 실패의 로그는 WARN 한 줄이고 그 문장 뒤에 발송 기록 번호와 예외 클래스 이름이 있다. */
    public static void expectDeliveryFailure(String log, long deliveryId) {
        expectDeliveryFailure(log, deliveryId, "\\w+Exception");
    }

    /** {@link #expectDeliveryFailure(String, long)}에서 예외 클래스 이름까지 정한다. exceptionName은 정규식이다. */
    public static void expectDeliveryFailure(String log, long deliveryId, String exceptionName) {
        assertThat(log.lines().filter(line -> line.contains(DELIVERY_FAILED))).singleElement().asString()
                .contains("WARN")
                .containsPattern(DELIVERY_FAILED + ".*(?<!\\d)" + deliveryId + "(?!\\d)")
                .containsPattern(DELIVERY_FAILED + ".*\\b" + exceptionName + "\\b");
    }

    /** 알림 실행 끝의 로그는 INFO 한 줄이고 그 문장은 summary다. */
    public static void expectRunSummary(String log, String summary) {
        assertThat(log.lines().filter(line -> line.contains("알림 발송:"))).singleElement().asString()
                .contains("INFO").endsWith(summary);
    }
}
