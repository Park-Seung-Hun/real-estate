package estate.complex;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import estate.support.IntegrationTest;

@IntegrationTest
class ComplexQueriesTest {

    @Autowired
    ComplexQueries queries;
    @Autowired
    JdbcClient jdbc;

    private final List<Long> inserted = new ArrayList<>();

    // 다른 테스트의 행은 건드리지 않고 여기서 넣은 단지만 지운다
    @AfterEach
    void clean() {
        inserted.forEach(id -> jdbc.sql("delete from complex where id = :id").param("id", id).update());
    }

    private long nextId() {
        return jdbc.sql("select nextval('complex_id_seq')").query(Long.class).single();
    }

    private void insert(long id, String name, String umdNm, String jibun) {
        jdbc.sql("insert into complex (id, apt_seq, name, sgg_cd, umd_nm, jibun)"
                        + " values (:id, :apt, :name, '99999', :umd, :jibun)")
                .param("id", id).param("apt", "99999-query-" + id).param("name", name)
                .param("umd", umdNm).param("jibun", jibun).update();
        inserted.add(id);
    }

    private long insert(String name, String umdNm, String jibun) {
        long id = nextId();
        insert(id, name, umdNm, jibun);
        return id;
    }

    @Test
    void findReturnsIdNameAndAddressOfTheRequestedComplex() {
        long first = insert("예시마을 1단지", "예시동", "123-4");
        long second = insert("예시마을 2단지", "가상동", "56");

        assertThat(queries.find(first))
                .contains(new ComplexQueries.ComplexInfo(first, "예시마을 1단지", "예시동 123-4"));
        assertThat(queries.find(second))
                .contains(new ComplexQueries.ComplexInfo(second, "예시마을 2단지", "가상동 56"));
    }

    @Test
    void addressIsUmdNmOnlyWhenJibunIsNull() {
        long id = insert("예시마을 1단지", "예시동", null);

        // 뒤에 공백이나 "null"이 붙으면 안 된다
        assertThat(queries.find(id))
                .contains(new ComplexQueries.ComplexInfo(id, "예시마을 1단지", "예시동"));
    }

    @Test
    void findIsEmptyForUnknownId() {
        long existing = insert("예시마을 1단지", "예시동", "123-4");
        // 번호만 받고 행은 넣지 않는다
        long unknown = nextId();

        assertThat(queries.find(existing)).isPresent();
        assertThat(queries.find(unknown)).isEmpty();
    }

    @Test
    void listIsOrderedByNameThenId() {
        long lastByName = nextId();
        long smallerTwin = nextId();
        long firstByName = nextId();
        long largerTwin = nextId();
        // 이름이 같은 둘은 번호가 큰 쪽을 먼저 넣어, id 정렬이 없으면 넣은 순서가 드러나게 한다
        insert(largerTwin, "예시마을 나단지", "예시동", "2");
        insert(lastByName, "예시마을 다단지", "예시동", "3");
        insert(firstByName, "예시마을 가단지", "예시동", null);
        insert(smallerTwin, "예시마을 나단지", "예시동", "1");

        // 다른 테스트가 남긴 행은 빼고 넣은 단지의 상대 순서만 본다
        assertThat(queries.list()).filteredOn(complex -> inserted.contains(complex.id()))
                .containsExactly(
                        new ComplexQueries.ComplexName(firstByName, "예시마을 가단지"),
                        new ComplexQueries.ComplexName(smallerTwin, "예시마을 나단지"),
                        new ComplexQueries.ComplexName(largerTwin, "예시마을 나단지"),
                        new ComplexQueries.ComplexName(lastByName, "예시마을 다단지"));
    }
}
