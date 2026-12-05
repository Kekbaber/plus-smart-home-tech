package ru.yandex.practicum.order.feign;

import feign.FeignException;
import feign.Request;
import feign.Response;
import org.junit.jupiter.api.Test;
import ru.yandex.practicum.order.exception.OrderProcessingException;
import ru.yandex.practicum.order.exception.ProductServiceUnavailableException;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProductClientFallbackFactoryTest {

    private final ProductClientFallbackFactory factory = new ProductClientFallbackFactory();

    @Test
    void shouldTranslateNotFoundToBusinessException() {
        ProductClient client = factory.create(feignException(404));

        assertThatThrownBy(() -> client.getProductById(42L))
                .as("404 от каталога — это бизнес-отказ, а не техническая деградация")
                .isInstanceOf(OrderProcessingException.class)
                .hasMessageContaining("42");
    }

    @Test
    void shouldTranslateTechnicalFailureToUnavailableException() {
        RuntimeException cause = new RuntimeException("Connection refused");
        ProductClient client = factory.create(cause);

        assertThatThrownBy(() -> client.getProductById(42L))
                .as("Сетевая ошибка каталога должна превращаться в типизированную техническую недоступность")
                .isInstanceOf(ProductServiceUnavailableException.class)
                .hasMessageContaining("product-service")
                .hasCause(cause);
    }

    private static FeignException feignException(int status) {
        Request request = Request.create(
                Request.HttpMethod.GET,
                "http://localhost/test",
                Map.of(),
                null,
                StandardCharsets.UTF_8
        );
        Response response = Response.builder()
                .status(status)
                .reason("Test error")
                .headers(Map.of())
                .request(request)
                .body(new byte[0])
                .build();
        return FeignException.errorStatus("test", response);
    }
}
