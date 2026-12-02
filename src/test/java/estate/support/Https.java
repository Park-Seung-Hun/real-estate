package estate.support;

import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

public final class Https {

    private Https() {
    }

    public static MockHttpServletRequestBuilder https(MockHttpServletRequestBuilder builder) {
        return builder.secure(true).with(request -> {
            request.setScheme("https");
            request.setServerPort(443);
            return request;
        });
    }
}
