package estate.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import javax.sql.DataSource;

import org.springframework.jdbc.core.simple.JdbcClient;

/** 이 데이터베이스의 권고 잠금을 세고, 다른 연결에서 붙잡고, 잠금의 연결을 끊는다. 운영 코드가 획득한 잠금도 대상이다. */
public final class AdvisoryLocks {

    /** 이 데이터베이스의 권고 잠금. */
    private static final String FROM_ADVISORY_LOCKS = " from pg_locks l join pg_database d on d.oid = l.database"
            + " where l.locktype = 'advisory' and d.datname = current_database()";

    private final DataSource dataSource;
    private final JdbcClient jdbc;

    public AdvisoryLocks(DataSource dataSource) {
        this.dataSource = dataSource;
        this.jdbc = JdbcClient.create(dataSource);
    }

    /** 이 데이터베이스에서 지금 잡혀 있는 권고 잠금의 수. */
    public long count() {
        return jdbc.sql("select count(*)" + FROM_ADVISORY_LOCKS).query(Long.class).single();
    }

    /**
     * 다른 연결에서 이 번호를 획득한다. 다른 연결이 이미 갖고 있으면 IllegalStateException.
     * 같은 연결은 다시 획득할 수 있으므로, 해제됐는지는 이 메서드가 아니라 {@link #count()}로 본다.
     */
    public Held acquire(long key) {
        try {
            Connection connection = dataSource.getConnection();
            try (Statement statement = connection.createStatement();
                    ResultSet result = statement.executeQuery("select pg_try_advisory_lock(" + key + ")")) {
                result.next();
                if (!result.getBoolean(1)) {
                    throw new IllegalStateException("이미 잡혀 있는 권고 잠금: 번호 " + key);
                }
                return new Held(connection, key);
            } catch (SQLException | RuntimeException e) {
                connection.close();
                throw e;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("권고 잠금을 획득하지 못함: 번호 " + key, e);
        }
    }

    /** 이 데이터베이스의 권고 잠금을 가진 연결을 데이터베이스에서 끊고, 끊은 것이 정확히 하나임을 확인한다. */
    public void terminate() {
        // 연결이 끝날 때까지 5초까지 기다리고, 끝났으면 참이다
        assertThat(jdbc.sql("select pg_terminate_backend(l.pid, 5000)" + FROM_ADVISORY_LOCKS).query(Boolean.class).list())
                .as("끊은 잠금의 연결").containsExactly(true);
    }

    /** 붙잡은 권고 잠금. close가 해제한다. */
    public static final class Held implements AutoCloseable {

        private final Connection connection;
        private final long key;

        private Held(Connection connection, long key) {
            this.connection = connection;
            this.key = key;
        }

        /** 풀에 돌려주기만 하면 세션 잠금이 남으므로 직접 해제한 뒤 연결을 닫는다. */
        @Override
        public void close() {
            try (connection; Statement statement = connection.createStatement()) {
                statement.execute("select pg_advisory_unlock(" + key + ")");
            } catch (SQLException e) {
                // 연결이 이미 끊겼으면 잠금도 이미 없다
            }
        }
    }
}
