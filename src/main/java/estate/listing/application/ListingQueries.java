package estate.listing.application;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import estate.listing.domain.ListingColumns;

/** 다른 모듈이 합쳐 쓰는 관심 단지와 매물 조회(research R2). 모든 조회는 가구 번호로 거른다. */
@Component
public class ListingQueries {

    private record Count(long complexId, int listings) {
    }

    public record ListingSummary(long listingId, String dong, String ho, BigDecimal exclusiveArea, String status) {
    }

    private final JdbcClient jdbc;
    private final ListingColumns columns;

    public ListingQueries(JdbcClient jdbc, ListingColumns columns) {
        this.jdbc = jdbc;
        this.columns = columns;
    }

    /** 가구가 그 단지에 등록한 매물, 나중에 등록한 것부터. 관심 단지인지는 호출하는 쪽이 확인한다. */
    public List<ListingSummary> summaries(long householdId, long complexId) {
        return jdbc.sql("""
                select id, dong, ho, exclusive_area, status
                from listing
                where household_id = :householdId and complex_id = :complexId
                order by id desc""")
                .param("householdId", householdId)
                .param("complexId", complexId)
                .query((rs, n) -> {
                    long id = rs.getLong("id");
                    return new ListingSummary(id, columns.decryptDong(id, rs.getBytes("dong")),
                            columns.decryptHo(id, rs.getBytes("ho")), rs.getBigDecimal("exclusive_area"),
                            rs.getString("status"));
                })
                .list();
    }

    /** 키는 가구의 관심 단지 번호 전부이고, 값은 상태와 관계없는 매물 수(없으면 0)다. */
    public Map<Long, Integer> interestListingCounts(long householdId) {
        return counts(householdId, """
                select i.complex_id, count(l.id) as listings
                from interest_complex i
                left join listing l on l.household_id = i.household_id and l.complex_id = i.complex_id
                where i.household_id = :householdId
                group by i.complex_id""");
    }

    /** 관심 단지가 아니면서 가구의 매물이 남은 단지만 담는다. */
    public Map<Long, Integer> remainingListingCounts(long householdId) {
        return counts(householdId, """
                select l.complex_id, count(*) as listings
                from listing l
                where l.household_id = :householdId
                  and not exists (select 1 from interest_complex i
                                  where i.household_id = l.household_id and i.complex_id = l.complex_id)
                group by l.complex_id""");
    }

    /** 가구가 그 단지의 매물에 남긴 임장 기록 수. 작성자가 비워진 기록도 센다. */
    public int visitLogCount(long householdId, long complexId) {
        return jdbc.sql("""
                select count(*)
                from visit_log v
                join listing l on l.id = v.listing_id
                where l.household_id = :householdId and l.complex_id = :complexId""")
                .param("householdId", householdId)
                .param("complexId", complexId)
                .query(Integer.class)
                .single();
    }

    private Map<Long, Integer> counts(long householdId, String sql) {
        return jdbc.sql(sql)
                .param("householdId", householdId)
                .query((rs, n) -> new Count(rs.getLong("complex_id"), rs.getInt("listings")))
                .list()
                .stream()
                .collect(Collectors.toMap(Count::complexId, Count::listings));
    }
}
