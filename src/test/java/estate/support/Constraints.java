package estate.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;

import org.postgresql.util.PSQLException;
import org.springframework.dao.DataIntegrityViolationException;

/** 스키마 테스트의 제약 위반 확인. */
public final class Constraints {

    private Constraints() {
    }

    /** 무결성 위반이고 그 제약 이름이 name이다. */
    public static void assertConstraint(Throwable e, String name) {
        assertThat(e).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(constraintName(e)).contains(name);
    }

    /** Hibernate가 아니라 드라이버가 서버에서 받은 제약 이름 필드를 읽는다(메시지 언어와 무관). */
    private static Optional<String> constraintName(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof PSQLException psql && psql.getServerErrorMessage() != null) {
                return Optional.ofNullable(psql.getServerErrorMessage().getConstraint());
            }
        }
        return Optional.empty();
    }
}
