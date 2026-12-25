package estate.listing.application;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.ObjectMapper;

/** 가구의 임장 체크리스트 항목(007 research R8). */
@Service
public class ChecklistService {

    public record Item(long checklistItemId, String label) {
    }

    public record Checklist(String version, List<Item> items) {
    }

    record Row(long id, String label, int sortOrder) {
    }

    // 기본 항목 이름의 기준. V7__visit_logs.sql의 이름은 이 목록의 복사본이다
    private static final List<String> DEFAULT_LABELS = List.of("채광", "통풍", "소음", "누수와 결로", "수압과 배수", "주차",
            "엘리베이터", "조망과 향", "동 위치", "주변 환경");

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    ChecklistService(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public Checklist find(long householdId) {
        List<Item> items = rows(householdId).stream().map(row -> new Item(row.id(), row.label())).toList();
        return new Checklist(version(items), items);
    }

    /** 현재 항목을 순서대로 준다. */
    List<Row> rows(long householdId) {
        return jdbc.sql("select id, label, sort_order from checklist_item where household_id = :householdId"
                + " order by sort_order, id")
                .param("householdId", householdId)
                .query(Row.class)
                .list();
    }

    /** 항목의 번호와 이름을 순서대로 담은 JSON의 SHA-256 16진수(research R7). */
    private String version(List<Item> items) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(items)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256을 사용할 수 없습니다.", e);
        }
    }

    /** 새 가구에 기본 항목을 순서대로 넣는다. 가구를 만드는 트랜잭션 안에서 부른다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void createDefaults(long householdId) {
        for (int i = 0; i < DEFAULT_LABELS.size(); i++) {
            jdbc.sql("insert into checklist_item (id, household_id, label, sort_order)"
                    + " values (nextval('checklist_item_id_seq'), :householdId, :label, :sortOrder)")
                    .param("householdId", householdId).param("label", DEFAULT_LABELS.get(i)).param("sortOrder", i + 1)
                    .update();
        }
    }
}
