package estate.listing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

import estate.support.Complexes;
import estate.support.Households;
import estate.support.Households.Person;
import estate.support.Households.World;
import estate.support.ListingWrite;
import estate.support.LoginIntegrationTest;
import estate.support.MutableClock;
import estate.support.SessionRows;
import estate.support.VisitLogs;
import estate.support.VisitLogs.Item;

/**
 * 007 US3 체크리스트 저장(FR-013, FR-014, FR-015, SC-004)의 서버 시나리오. 새 가구의 기본 항목 10개로 시작한다.
 * 본문의 경계값은 VisitLogBodyTest가, 거절되는 순서와 다른 가구는 VisitLogSecurityTest가, 줄 선 저장은 LockOrderSecurityTest가 본다. 항목 이름은 모두 가짜 값이다.
 */
@LoginIntegrationTest
@AutoConfigureMockMvc
class ChecklistTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    SessionRows sessions;
    @Autowired
    MutableClock clock;

    private long household;
    private Person owner;
    private Person member;
    /** 두 구성원이 처음 본 목록과 버전. */
    private JsonNode seen;
    private List<Item> items;

    @BeforeEach
    void setUp() throws Exception {
        World world = new Households(mvc, jdbc, sessions).world();
        household = world.householdA();
        owner = world.ownerA();
        member = world.memberA();
        seen = VisitLogs.checklist(mvc, owner.cookie());
        items = VisitLogs.items(seen);
        assertThat(items).hasSize(10);
    }

    @Test
    @DisplayName("007/FR-013 007/US3-2: 이름 바꾸기, 순서 바꾸기, 삭제, 추가를 한 요청으로 저장하면 응답이 본문의 순서이고 있던 항목은 번호가 그대로이며 새 항목만 새 번호를 받고, 다른 구성원의 조회가 응답과 같은 목록과 version이다")
    void savesAllChangesAtOnce() throws Exception {
        // 삭제: 통풍. 맨 뒤의 항목을 맨 앞으로 옮기고 새 항목을 가운데에 둔다
        List<Item> changed = new ArrayList<>(List.of(items.get(9), items.get(0), new Item(null, "놀이터"), new Item(items.get(2).id(), "층간 소음")));
        changed.addAll(items.subList(3, 9));

        JsonNode saved = save(owner, seen, changed);

        assertThat(saved.propertyNames()).containsExactlyInAnyOrder("version", "items");
        long added = VisitLogs.items(saved).get(2).id();
        assertThat(items).as("새 번호").extracting(Item::id).doesNotContain(added);
        changed.set(2, new Item(added, "놀이터"));
        assertThat(VisitLogs.items(saved)).isEqualTo(changed);
        List<String> stored = new ArrayList<>();
        for (int i = 0; i < changed.size(); i++) {
            stored.add(changed.get(i).id() + "|" + household + "|" + changed.get(i).label() + "|" + (i + 1));
        }
        assertThat(new VisitLogs(jdbc).itemRows(household)).as("저장된 순서 값은 1부터 본문 순서대로다").isEqualTo(stored);
        assertThat(saved.path("version")).isNotEqualTo(seen.path("version"));
        assertThat(VisitLogs.checklist(mvc, member.cookie())).as("다른 구성원의 조회").isEqualTo(saved);
    }

    @Test
    @DisplayName("007/FR-013: 두 항목의 이름을 서로 맞바꾼 저장은 200이고 두 항목의 번호가 그대로다")
    void swapsLabels() throws Exception {
        List<Item> swapped = new ArrayList<>(items);
        swapped.set(0, new Item(items.get(0).id(), items.get(1).label()));
        swapped.set(1, new Item(items.get(1).id(), items.get(0).label()));

        save(owner, seen, swapped);

        assertThat(current()).isEqualTo(swapped);
    }

    @Test
    @DisplayName("007/FR-014 007/US3-5: 다른 항목과 이름이 겹치는 저장은 뒤의 항목을 가리키는 400이고 함께 보낸 다른 변경도 저장되지 않는다")
    void sameLabelIsRejected() throws Exception {
        List<Item> changed = List.of(new Item(items.get(0).id(), "바꾼 이름"), items.get(1), new Item(null, " 통풍 "));

        put(owner, seen, changed).andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].pointer").value("#/items/2/label"))
                .andExpect(jsonPath("$.errors[0].detail").value("같은 이름의 항목이 있습니다."));

        assertThat(VisitLogs.checklist(mvc, owner.cookie())).isEqualTo(seen);
    }

    @Test
    @DisplayName("007/FR-015 007/US3-8: 다른 구성원이 항목을 추가한 뒤 앞 버전으로 보낸 저장은 409 CHECKLIST_MODIFIED이고 추가된 항목이 남으며, 다시 조회한 목록과 버전으로 보내면 200이다")
    void oldVersionConflicts() throws Exception {
        List<Item> withAdded = new ArrayList<>(items);
        withAdded.add(new Item(null, "놀이터"));
        JsonNode added = save(member, seen, withAdded);

        put(owner, seen, items.subList(0, 5)).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CHECKLIST_MODIFIED"));
        JsonNode reread = VisitLogs.checklist(mvc, owner.cookie());
        assertThat(reread).as("먼저 저장한 목록 그대로").isEqualTo(added);

        List<Item> next = VisitLogs.items(reread).subList(5, 11);
        save(owner, reread, next);
        assertThat(current()).isEqualTo(next);
    }

    @Test
    @DisplayName("007/FR-015: 다른 구성원이 본 목록을 그대로 저장한 뒤에는 앞서 받은 버전으로도 저장된다")
    void savingTheSameListKeepsTheVersion() throws Exception {
        save(member, seen, items);

        save(owner, seen, items.subList(0, 5));

        assertThat(current()).isEqualTo(items.subList(0, 5));
    }

    @Test
    @DisplayName("007/FR-015: 다른 구성원이 항목의 이름을 바꿨다가 같은 목록으로 되돌리면, 바뀐 동안에는 409이던 처음 버전의 저장이 200이다")
    void versionIsValidAgainAfterRevert() throws Exception {
        List<Item> renamed = new ArrayList<>(items);
        renamed.set(0, new Item(items.get(0).id(), "바꾼 이름"));
        JsonNode changed = save(member, seen, renamed);
        put(owner, seen, items.subList(0, 5)).andExpect(status().isConflict());
        save(member, changed, items);

        save(owner, seen, items.subList(0, 5));

        assertThat(current()).isEqualTo(items.subList(0, 5));
    }

    @Test
    @DisplayName("007/FR-015: 다른 구성원이 마지막 항목을 삭제했다가 같은 이름으로 같은 자리에 다시 추가하면, 이름과 순서가 처음과 같아도 처음 버전의 저장은 409 CHECKLIST_MODIFIED다")
    void readdedItemIsADifferentList() throws Exception {
        List<Item> readded = new ArrayList<>(items.subList(0, 9));
        JsonNode deleted = save(member, seen, readded);
        readded.add(new Item(null, items.get(9).label()));
        JsonNode again = save(member, deleted, readded);
        assertThat(VisitLogs.items(again)).as("전제: 이름과 순서가 처음과 같다").extracting(Item::label)
                .isEqualTo(items.stream().map(Item::label).toList());

        put(owner, seen, items.subList(0, 5)).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CHECKLIST_MODIFIED"));

        assertThat(VisitLogs.checklist(mvc, owner.cookie())).isEqualTo(again);
    }

    @Test
    @DisplayName("007/FR-013 007/US3-9: 항목을 모두 삭제한 저장은 200이고 응답과 조회의 항목이 빈 배열이며, 그 뒤 저장한 기록의 체크 결과도 빈 배열이다")
    void deletesAllItems() throws Exception {
        long listing = listing();

        JsonNode saved = save(owner, seen, List.of());

        assertThat(saved.path("items").isArray()).isTrue();
        assertThat(saved.path("items")).isEmpty();
        assertThat(VisitLogs.checklist(mvc, member.cookie())).isEqualTo(saved);
        createLog(listing, List.of());
        JsonNode checks = VisitLogs.list(mvc, owner.cookie(), listing).get(0).path("checks");
        assertThat(checks.isArray()).isTrue();
        assertThat(checks).isEmpty();
    }

    @Test
    @DisplayName("007/SC-004 007/FR-005: 기록을 저장한 뒤 체크리스트의 이름과 순서를 바꾸고 항목을 추가해도, 이어서 모두 삭제해도 그 기록의 항목 이름, 순서, 체크 결과가 그대로다")
    void savedLogKeepsItsChecks() throws Exception {
        long listing = listing();
        createLog(listing, List.of(items.get(2).id(), items.get(5).id()));
        JsonNode before = VisitLogs.list(mvc, owner.cookie(), listing).get(0).path("checks");
        assertThat(before).hasSize(10);
        assertThat(before.get(2).path("checked").booleanValue()).as("전제: 체크한 항목이 있다").isTrue();

        List<Item> changed = new ArrayList<>(items.reversed());
        changed.set(7, new Item(items.get(2).id(), "층간 소음"));
        changed.add(new Item(null, "놀이터"));
        JsonNode saved = save(member, seen, changed);
        assertThat(VisitLogs.list(mvc, owner.cookie(), listing).get(0).path("checks")).as("바꾼 뒤").isEqualTo(before);

        save(member, saved, List.of());
        assertThat(VisitLogs.list(mvc, owner.cookie(), listing).get(0).path("checks")).as("삭제한 뒤").isEqualTo(before);
    }

    /** from의 버전과 이 항목으로 보낸 저장. */
    private ResultActions put(Person person, JsonNode from, List<Item> next) throws Exception {
        return mvc.perform(VisitLogs.saveChecklistRequest(VisitLogs.checklistBody(from, next)).cookie(person.cookie()));
    }

    /** {@link #put}이 200임을 확인하고 응답 본문을 준다. */
    private JsonNode save(Person person, JsonNode from, List<Item> next) throws Exception {
        return VisitLogs.saveChecklist(mvc, person.cookie(), VisitLogs.checklistBody(from, next));
    }

    private List<Item> current() throws Exception {
        return VisitLogs.items(VisitLogs.checklist(mvc, owner.cookie()));
    }

    private long listing() throws Exception {
        return ListingWrite.register(mvc, owner.cookie(), new Complexes(jdbc).complex("예시마을 1단지"), "예시동 123-4");
    }

    private void createLog(long listing, List<Long> checkedItemIds) throws Exception {
        LocalDate today = clock.freezeToday();
        VisitLogs.create(mvc, owner.cookie(), listing, VisitLogs.body(today, checkedItemIds, null, null));
    }
}
