package estate.notification;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 알림 모듈은 알림 채널 모듈을 모른다(결정 기록 0003, 009 research R2). */
class ModuleBoundaryTest {

    @Test
    @DisplayName("009/FR-027: 알림 모듈의 소스 어디에도 estate.channel이 없다")
    void notificationDoesNotKnowChannel() throws IOException {
        List<Path> sources;
        try (Stream<Path> files = Files.walk(Path.of("src/main/java/estate/notification"))) {
            sources = files.filter(file -> file.toString().endsWith(".java")).toList();
        }
        assertThat(sources).as("알림 모듈의 자바 파일").isNotEmpty();

        assertThat(sources).allSatisfy(source -> assertThat(Files.readString(source)).doesNotContain("estate.channel"));
    }
}
