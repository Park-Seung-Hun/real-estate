package estate.listing.application;

import org.springframework.stereotype.Service;

import estate.listing.geocoder.GeocodeResult;
import estate.listing.geocoder.GeocoderClient;
import estate.listing.geocoder.GeocoderProperties;

/**
 * 매물 위치(research R3, R5). 좌표와 찾은 주소는 저장하지 않는다.
 * 지오코더를 호출하는 동안 데이터베이스 연결을 쓰지 않도록 트랜잭션을 열지 않는다.
 */
@Service
public class ListingLocationService {

    /** FOUND가 아니면 result를 뺀 값은 모두 null이다. */
    public record MapLocation(GeocodeResult.Status result, Double lat, Double lng, String matchedAddress,
            String mapKey, String mapDomain) {

        /** 로그에 좌표, 주소, 키, 서비스 주소가 실리지 않게 한다. */
        @Override
        public String toString() {
            return "MapLocation[result=" + result + "]";
        }
    }

    private final ListingService listings;
    private final ListingBodies bodies;
    private final GeocoderProperties properties;
    private final LocationLimiter limiter;
    private final GeocoderClient geocoder;

    public ListingLocationService(ListingService listings, ListingBodies bodies, GeocoderProperties properties,
            LocationLimiter limiter, GeocoderClient geocoder) {
        this.listings = listings;
        this.bodies = bodies;
        this.properties = properties;
        this.limiter = limiter;
        this.geocoder = geocoder;
    }

    public MapLocation ofListing(long userId, long householdId, long listingId) {
        return locate(userId, listings.find(householdId, listingId).address());
    }

    public MapLocation ofAddress(long userId, String body) {
        return locate(userId, bodies.location(body));
    }

    private MapLocation locate(long userId, String address) {
        if (!properties.hasKeys()) {
            return without(GeocodeResult.Status.UNAVAILABLE);
        }
        if (!limiter.tryAcquire(userId)) {
            return without(GeocodeResult.Status.LIMIT_EXCEEDED);
        }
        GeocodeResult found = geocoder.geocode(address);
        if (found.status() != GeocodeResult.Status.FOUND) {
            return without(found.status());
        }
        return new MapLocation(found.status(), found.lat(), found.lng(), found.matchedAddress(), properties.mapKey(),
                properties.domain());
    }

    private static MapLocation without(GeocodeResult.Status result) {
        return new MapLocation(result, null, null, null, null, null);
    }
}
