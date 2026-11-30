package ru.yandex.practicum.order.feign;

import feign.RequestTemplate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Collection;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class RequestIdInterceptorTest {

    private final RequestIdInterceptor interceptor = new RequestIdInterceptor();

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void shouldPropagateIncomingRequestId() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(RequestIdInterceptor.REQUEST_ID_HEADER, "incoming-request-id");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        RequestTemplate template = new RequestTemplate();
        interceptor.apply(template);

        assertThat(template.headers().get(RequestIdInterceptor.REQUEST_ID_HEADER))
                .containsExactly("incoming-request-id");
    }

    @Test
    void shouldGenerateRequestIdWhenIncomingHeaderIsAbsent() {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));

        RequestTemplate template = new RequestTemplate();
        interceptor.apply(template);

        Collection<String> values = template.headers().get(RequestIdInterceptor.REQUEST_ID_HEADER);
        assertThat(values).hasSize(1);
        assertThat(UUID.fromString(values.iterator().next())).isNotNull();
    }
}
