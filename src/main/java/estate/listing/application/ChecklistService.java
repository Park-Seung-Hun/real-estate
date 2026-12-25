package estate.listing.application;

import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 가구의 임장 체크리스트 항목(007 research R8). */
@Service
public class ChecklistService {

    // 기본 항목 이름의 기준. V7__visit_logs.sql의 이름은 이 목록의 복사본이다
    private static final List<String> DEFAULT_LABELS = List.of("채광", "통풍", "소음", "누수와 결로", "수압과 배수", "주차",
            "엘리베이터", "조망과 향", "동 위치", "주변 환경");

    private final JdbcClient jdbc;

    ChecklistService(JdbcClient jdbc) {
        this.jdbc = jdbc;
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
