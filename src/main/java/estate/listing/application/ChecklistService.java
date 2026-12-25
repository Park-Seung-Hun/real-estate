package estate.listing.application;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import estate.common.web.ProblemCode;
import estate.common.web.ProblemException;
import estate.household.application.Memberships;
import estate.household.domain.HouseholdLocks;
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

    private final HouseholdLocks locks;
    private final Memberships memberships;
    private final ListingBodies bodies;

    ChecklistService(JdbcClient jdbc, ObjectMapper json, HouseholdLocks locks, Memberships memberships,
            ListingBodies bodies) {
        this.jdbc = jdbc;
        this.json = json;
        this.locks = locks;
        this.memberships = memberships;
        this.bodies = bodies;
    }

    public Checklist find(long householdId) {
        List<Item> items = rows(householdId).stream().map(row -> new Item(row.id(), row.label())).toList();
        return new Checklist(version(items), items);
    }

    /** 가구 행 잠금, 구성원 확인, 본문 검증, 버전 비교, 항목 번호 확인 순서다(007 research R7). 목록 전체를 바꾼다. */
    @Transactional
    public Checklist save(long householdId, long userId, String body) {
        // 권한 확인기가 읽은 뒤 가구가 삭제되었거나 구성원이 아니게 되었으면 403 NO_HOUSEHOLD
        if (!locks.lock(householdId) || !memberships.isMember(householdId, userId)) {
            throw new ProblemException(ProblemCode.NO_HOUSEHOLD);
        }
        ListingBodies.SaveChecklist request = bodies.checklist(body);
        Checklist current = find(householdId);
        if (!current.version().equals(request.version())) {
            throw new ProblemException(ProblemCode.CHECKLIST_MODIFIED);
        }
        Set<Long> ids = current.items().stream().map(Item::checklistItemId).collect(Collectors.toSet());
        List<ListingBodies.ChecklistEntry> entries = request.items();
        for (int i = 0; i < entries.size(); i++) {
            Long id = entries.get(i).checklistItemId();
            if (id != null && !ids.contains(id)) {
                throw ListingBodies.unknownItem(i);
            }
        }
        jdbc.sql("delete from checklist_item where household_id = :householdId").param("householdId", householdId)
                .update();
        for (int i = 0; i < entries.size(); i++) {
            // 있던 항목은 번호를 그대로 넣는다. coalesce는 번호가 없을 때만 nextval을 부른다
            jdbc.sql("insert into checklist_item (id, household_id, label, sort_order)"
                    + " values (coalesce(cast(:id as bigint), nextval('checklist_item_id_seq')),"
                    + " :householdId, :label, :sortOrder)")
                    .param("id", entries.get(i).checklistItemId()).param("householdId", householdId)
                    .param("label", entries.get(i).label()).param("sortOrder", i + 1)
                    .update();
        }
        return find(householdId);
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
