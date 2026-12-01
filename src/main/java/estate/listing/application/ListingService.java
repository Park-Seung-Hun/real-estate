package estate.listing.application;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

import jakarta.persistence.EntityManager;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import estate.common.web.ProblemCode;
import estate.common.web.ProblemException;
import estate.complex.ComplexQueries;
import estate.household.domain.HouseholdLocks;
import estate.listing.domain.AskingPrice;
import estate.listing.domain.AskingPriceRepository;
import estate.listing.domain.InterestComplex;
import estate.listing.domain.InterestComplexRepository;
import estate.listing.domain.Listing;
import estate.listing.domain.ListingColumns;
import estate.listing.domain.ListingRepository;

/** 매물 등록과 조회(research R2, R3, R6). 매물의 동, 호, 주소는 로그에 쓰지 않는다. */
@Service
public class ListingService {

    private static final DateTimeFormatter VISIT_AT =
            DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm").withZone(ZoneId.of("Asia/Seoul"));

    public record Price(long amount, String source, LocalDate checkedOn) {
    }

    /** 계약의 Listing 스키마. 단지 이름은 단지 모듈의 자료라 조회에서는 화면 API가 {@link #named}로 채운다. */
    public record ListingDetail(long listingId, long complexId, String complexName, String dong, String ho,
            BigDecimal exclusiveArea, String address, String visitAt, String status, int version, Price askingPrice) {

        public ListingDetail named(String name) {
            return new ListingDetail(listingId, complexId, name, dong, ho, exclusiveArea, address, visitAt, status,
                    version, askingPrice);
        }
    }

    private final HouseholdLocks locks;
    private final ComplexQueries complexes;
    private final InterestComplexService interests;
    private final ListingBodies bodies;
    private final ListingColumns columns;
    private final ListingRepository listings;
    private final AskingPriceRepository prices;
    private final InterestComplexRepository interestRows;
    private final EntityManager entities;
    private final JdbcClient jdbc;

    ListingService(HouseholdLocks locks, ComplexQueries complexes, InterestComplexService interests,
            ListingBodies bodies, ListingColumns columns, ListingRepository listings, AskingPriceRepository prices,
            InterestComplexRepository interestRows, EntityManager entities, JdbcClient jdbc) {
        this.locks = locks;
        this.complexes = complexes;
        this.interests = interests;
        this.bodies = bodies;
        this.columns = columns;
        this.listings = listings;
        this.prices = prices;
        this.interestRows = interestRows;
        this.entities = entities;
        this.jdbc = jdbc;
    }

    /** 가구 행 잠금, 본문 검증, 단지 확인 순서다. 관심 단지, 매물, 첫 호가는 모두 저장되거나 모두 남지 않는다. */
    @Transactional
    public ListingDetail register(long householdId, String body) {
        // 권한 확인기가 읽은 뒤 가구가 삭제되었으면 403 NO_HOUSEHOLD(research R6)
        if (!locks.share(householdId)) {
            throw new ProblemException(ProblemCode.NO_HOUSEHOLD);
        }
        ListingBodies.CreateListing request = bodies.create(body);
        ComplexQueries.ComplexInfo complex = complexes.find(request.complexId())
                .orElseThrow(() -> new ProblemException(ProblemCode.NOT_FOUND));
        // 암호화 AAD에 번호가 필요해 삽입 전에 받는다
        long id = jdbc.sql("select nextval('listing_id_seq')").query(Long.class).single();
        Listing listing = new Listing(id, householdId, complex.id(), columns.encryptDong(id, request.dong()),
                columns.encryptHo(id, request.ho()), request.exclusiveArea(),
                columns.encryptAddress(id, request.address()), request.visitAt());
        interests.insertIfAbsent(householdId, complex.id());
        // 번호를 직접 정한 엔티티라 repository save는 merge(select 뒤 insert)가 된다
        entities.persist(listing);
        AskingPrice price = prices.save(new AskingPrice(id, request.askingPrice(), request.priceSource(),
                request.checkedOn()));
        return detail(listing, price).named(complex.name());
    }

    /** complexName은 null이다. 다른 가구의 매물과 없는 매물은 같은 404이고, 뺀 단지의 매물은 409다. */
    @Transactional(readOnly = true)
    public ListingDetail find(long householdId, long listingId) {
        Listing listing = listings.findByHouseholdIdAndId(householdId, listingId)
                .orElseThrow(() -> new ProblemException(ProblemCode.NOT_FOUND));
        if (!interestRows.existsById(new InterestComplex.Key(householdId, listing.getComplexId()))) {
            throw new ProblemException(ProblemCode.COMPLEX_NOT_INTEREST);
        }
        // 호가 없는 매물은 없다. 비었으면 매물을 읽은 뒤 삭제가 커밋된 것이다
        AskingPrice price = prices.findFirstByListingIdOrderByCheckedOnDescIdDesc(listingId)
                .orElseThrow(() -> new ProblemException(ProblemCode.NOT_FOUND));
        return detail(listing, price);
    }

    private ListingDetail detail(Listing listing, AskingPrice price) {
        long id = listing.getId();
        return new ListingDetail(id, listing.getComplexId(), null, columns.decryptDong(id, listing.getDong()),
                columns.decryptHo(id, listing.getHo()), listing.getExclusiveArea(),
                columns.decryptAddress(id, listing.getAddress()),
                listing.getVisitAt() == null ? null : VISIT_AT.format(listing.getVisitAt()),
                listing.getStatus().dbValue(), listing.getVersion(),
                new Price(price.getAmount(), price.getSource().dbValue(), price.getCheckedOn()));
    }
}
