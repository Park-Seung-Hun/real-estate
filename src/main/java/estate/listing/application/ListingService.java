package estate.listing.application;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

import jakarta.persistence.EntityManager;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import estate.common.web.ProblemCode;
import estate.common.web.ProblemException;
import estate.complex.ComplexQueries;
import estate.household.application.Memberships;
import estate.household.domain.HouseholdLocks;
import estate.listing.domain.AskingPrice;
import estate.listing.domain.AskingPriceRepository;
import estate.listing.domain.InterestComplex;
import estate.listing.domain.InterestComplexRepository;
import estate.listing.domain.Listing;
import estate.listing.domain.ListingColumns;
import estate.listing.domain.ListingRepository;
import estate.notification.application.NotificationSettings;

/** 매물 등록, 조회, 수정, 상태 변경, 호가 추가, 삭제(research R2, R3, R5, R6, R7). 매물의 동, 호, 주소는 로그에 쓰지 않는다. */
@Service
public class ListingService {

    private static final DateTimeFormatter VISIT_AT =
            DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm").withZone(ZoneId.of("Asia/Seoul"));

    public record Price(long amount, String source, LocalDate checkedOn) {
    }

    public record AskingPriceItem(long askingPriceId, long amount, String source, LocalDate checkedOn) {
    }

    /** 계약의 Listing 스키마. 단지 이름은 단지 모듈의 자료라 조회에서는 화면 API가 {@link #named}로 채운다. */
    public record ListingDetail(long listingId, long complexId, String complexName, String dong, String ho,
            BigDecimal exclusiveArea, String address, String visitAt, String status, int version, Price askingPrice,
            List<AskingPriceItem> askingPrices) {

        public ListingDetail named(String name) {
            return new ListingDetail(listingId, complexId, name, dong, ho, exclusiveArea, address, visitAt, status,
                    version, askingPrice, askingPrices);
        }
    }

    private final HouseholdLocks locks;
    private final Memberships memberships;
    private final ComplexQueries complexes;
    private final InterestComplexService interests;
    private final ListingBodies bodies;
    private final ListingColumns columns;
    private final ListingRepository listings;
    private final AskingPriceRepository prices;
    private final InterestComplexRepository interestRows;
    private final VisitPhotoFiles photoFiles;
    private final NotificationSettings notifications;
    private final EntityManager entities;
    private final JdbcClient jdbc;

    ListingService(HouseholdLocks locks, Memberships memberships, ComplexQueries complexes,
            InterestComplexService interests, ListingBodies bodies, ListingColumns columns, ListingRepository listings,
            AskingPriceRepository prices, InterestComplexRepository interestRows, VisitPhotoFiles photoFiles,
            NotificationSettings notifications, EntityManager entities, JdbcClient jdbc) {
        this.locks = locks;
        this.memberships = memberships;
        this.complexes = complexes;
        this.interests = interests;
        this.bodies = bodies;
        this.columns = columns;
        this.listings = listings;
        this.prices = prices;
        this.interestRows = interestRows;
        this.photoFiles = photoFiles;
        this.notifications = notifications;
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
        return detail(listing, List.of(price)).named(complex.name());
    }

    /** complexName은 null이다. 다른 가구의 매물과 없는 매물은 같은 404이고, 뺀 단지의 매물은 409다. */
    @Transactional(readOnly = true)
    public ListingDetail find(long householdId, long listingId) {
        Listing listing = listings.findByHouseholdIdAndId(householdId, listingId)
                .orElseThrow(() -> new ProblemException(ProblemCode.NOT_FOUND));
        requireInterest(householdId, listing.getComplexId());
        // 호가 없는 매물은 없다. 비었으면 매물을 읽은 뒤 삭제가 커밋된 것이다
        List<AskingPrice> history = prices.findByListingIdOrderByCheckedOnDescIdDesc(listingId);
        if (history.isEmpty()) {
            throw new ProblemException(ProblemCode.NOT_FOUND);
        }
        return detail(listing, history);
    }

    /** 매물 행 잠금, 본문 검증, 관심 단지, 버전 확인 순서다(research R3, R5). 호가는 바꾸지 않는다. */
    @Transactional
    public void update(long householdId, long listingId, String body) {
        long complexId = lock(householdId, listingId);
        ListingBodies.UpdateListing request = bodies.update(body);
        requireInterest(householdId, complexId);
        // 잠금 뒤에 처음 읽어야 앞선 트랜잭션이 커밋한 값이다
        Listing listing = listings.getReferenceById(listingId);
        // 본문 값은 long이다. int로 좁히면 범위 밖 값이 지금 버전과 같아질 수 있다
        if (request.version() != listing.getVersion()) {
            throw new ProblemException(ProblemCode.LISTING_MODIFIED);
        }
        listing.update(columns.encryptDong(listingId, request.dong()), columns.encryptHo(listingId, request.ho()),
                request.exclusiveArea(), columns.encryptAddress(listingId, request.address()), request.visitAt());
    }

    /** 버전을 비교하지 않는다. 버전은 올려 그사이 열린 수정 화면의 저장이 409가 되게 한다(research R5). */
    @Transactional
    public void changeStatus(long householdId, long listingId, String body) {
        long complexId = lock(householdId, listingId);
        ListingBodies.UpdateStatus request = bodies.status(body);
        requireInterest(householdId, complexId);
        listings.getReferenceById(listingId).changeStatus(request.status());
    }

    /** 매물 행 잠금, 본문 검증, 관심 단지 순서다(006 research R2). 매물의 버전은 바꾸지 않는다. */
    @Transactional
    public AskingPriceItem addAskingPrice(long householdId, long listingId, String body) {
        long complexId = lock(householdId, listingId);
        ListingBodies.AddAskingPrice request = bodies.askingPrice(body);
        requireInterest(householdId, complexId);
        return item(prices.save(new AskingPrice(listingId, request.askingPrice(), request.priceSource(),
                request.checkedOn())));
    }

    /**
     * 가구 행 잠금, 구성원 확인, 매물 행 잠금, 관심 단지, 남의 기록 순서다(007 research R9). 방문 알림 발송 기록, 사진, 체크 결과, 기록, 호가,
     * 매물을 삭제하고 관심 단지는 남긴다.
     */
    @Transactional
    public void delete(long householdId, long userId, long listingId) {
        shareHousehold(householdId, userId);
        requireInterest(householdId, lock(householdId, listingId));
        // 작성자가 비워진 기록도 남의 기록이다. `<>`는 null인 행을 고르지 못한다
        boolean others = jdbc.sql("select exists (select 1 from visit_log"
                        + " where listing_id = :id and author_id is distinct from :userId)")
                .param("id", listingId).param("userId", userId).query(Boolean.class).single();
        if (others) {
            throw new ProblemException(ProblemCode.LISTING_HAS_OTHERS_VISIT_LOG);
        }
        notifications.deleteVisitDeliveries(List.of(listingId));
        photoFiles.deleteOf(jdbc.sql("select id from visit_log where listing_id = :id")
                .param("id", listingId).query(Long.class).list());
        jdbc.sql("delete from visit_log_check where visit_log_id in (select id from visit_log where listing_id = :id)")
                .param("id", listingId).update();
        jdbc.sql("delete from visit_log where listing_id = :id").param("id", listingId).update();
        jdbc.sql("delete from asking_price where listing_id = :id").param("id", listingId).update();
        jdbc.sql("delete from listing where id = :id").param("id", listingId).update();
    }

    // 권한 확인기가 읽은 뒤 가구가 삭제되었거나 구성원이 아니게 되었으면 403 NO_HOUSEHOLD
    void shareHousehold(long householdId, long userId) {
        if (!locks.share(householdId) || !memberships.isMember(householdId, userId)) {
            throw new ProblemException(ProblemCode.NO_HOUSEHOLD);
        }
    }

    /** 매물 행을 잠그고 단지 번호를 돌려준다. 다른 가구의 매물과 없는 매물은 같은 404다. 가구 행은 잠그지 않는다. */
    long lock(long householdId, long listingId) {
        return jdbc.sql("select complex_id from listing where id = :id and household_id = :householdId for update")
                .param("id", listingId)
                .param("householdId", householdId)
                .query(Long.class)
                .optional()
                .orElseThrow(() -> new ProblemException(ProblemCode.NOT_FOUND));
    }

    void requireInterest(long householdId, long complexId) {
        if (!interestRows.existsById(new InterestComplex.Key(householdId, complexId))) {
            throw new ProblemException(ProblemCode.COMPLEX_NOT_INTEREST);
        }
    }

    private ListingDetail detail(Listing listing, List<AskingPrice> history) {
        AskingPrice current = history.getFirst();
        long id = listing.getId();
        return new ListingDetail(id, listing.getComplexId(), null, columns.decryptDong(id, listing.getDong()),
                columns.decryptHo(id, listing.getHo()), listing.getExclusiveArea(),
                columns.decryptAddress(id, listing.getAddress()),
                listing.getVisitAt() == null ? null : VISIT_AT.format(listing.getVisitAt()),
                listing.getStatus().dbValue(), listing.getVersion(),
                new Price(current.getAmount(), current.getSource().dbValue(), current.getCheckedOn()),
                history.stream().map(ListingService::item).toList());
    }

    private static AskingPriceItem item(AskingPrice price) {
        return new AskingPriceItem(price.getId(), price.getAmount(), price.getSource().dbValue(), price.getCheckedOn());
    }
}
