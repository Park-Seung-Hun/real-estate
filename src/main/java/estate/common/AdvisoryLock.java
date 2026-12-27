package estate.common;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import javax.sql.DataSource;

/** 서버가 여러 대여도 같은 번호의 일은 한 번에 하나만 실행하는 PostgreSQL 권고 잠금. */
public final class AdvisoryLock {

    private AdvisoryLock() {
    }

    /** 번호 key의 권고 잠금을 획득하면 work를 실행하고 해제한 뒤 true. 다른 연결이 갖고 있으면 실행하지 않고 false. */
    public static boolean runIfFree(DataSource dataSource, long key, Runnable work) {
        // 잠금은 획득한 연결에만 속한다. work는 풀의 다른 연결을 사용한다
        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            if (!tryLock(statement, key)) {
                return false;
            }
            // 해제를 자원으로 둔다. finally에서 풀면 해제 실패가 원래 오류를 덮고, 자원이면 suppressed로 붙는다
            try (Unlock _ = () -> statement.execute("select pg_advisory_unlock(" + key + ")")) {
                work.run();
            }
            return true;
        } catch (SQLException e) {
            throw new IllegalStateException("권고 잠금을 처리하지 못했습니다: 번호 " + key, e);
        }
    }

    private interface Unlock extends AutoCloseable {
        @Override
        void close() throws SQLException;
    }

    private static boolean tryLock(Statement statement, long key) throws SQLException {
        try (ResultSet result = statement.executeQuery("select pg_try_advisory_lock(" + key + ")")) {
            result.next();
            return result.getBoolean(1);
        }
    }
}
