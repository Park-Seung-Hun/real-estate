package estate.listing.geocoder;

public record GeocodeResult(Status status, Double lat, Double lng, String matchedAddress) {

    public enum Status { FOUND, NOT_FOUND, LIMIT_EXCEEDED, UNAVAILABLE }
}
