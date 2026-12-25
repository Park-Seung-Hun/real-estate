package estate.complex;

import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** 다른 모듈이 쓰는 단지 조회(research R1). {@code complex} 테이블을 읽기만 한다. */
@Component
public class ComplexQueries {

    /** address는 법정동과 지번을 공백으로 이은 값이고, 지번이 없으면 법정동만이다. */
    public record ComplexInfo(long id, String name, String address) {
    }

    public record ComplexName(long id, String name) {
    }

    private final JdbcClient jdbc;

    public ComplexQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<ComplexInfo> find(long id) {
        // concat_ws는 null인 지번을 구분자와 함께 건너뛴다
        return jdbc.sql("select id, name, concat_ws(' ', umd_nm, jibun) as address from complex where id = :id")
                .param("id", id)
                .query((rs, n) -> new ComplexInfo(rs.getLong("id"), rs.getString("name"), rs.getString("address")))
                .optional();
    }

    public List<ComplexName> list() {
        return jdbc.sql("select id, name from complex order by name collate \"ucs_basic\", id")
                .query((rs, n) -> new ComplexName(rs.getLong("id"), rs.getString("name")))
                .list();
    }
}
