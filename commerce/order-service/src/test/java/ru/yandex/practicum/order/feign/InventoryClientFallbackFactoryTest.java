package ru.yandex.practicum.order.feign;

import feign.FeignException;
import feign.Request;
import feign.Response;
import org.junit.jupiter.api.Test;
import ru.yandex.practicum.order.dto.ReserveRequest;
import ru.yandex.practicum.order.exception.InventoryServiceUnavailableException;
import ru.yandex.practicum.order.exception.OrderProcessingException;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InventoryClientFallbackFactoryTest {

    private final InventoryClientFallbackFactory factory = new InventoryClientFallbackFactory();
    private final ReserveRequest request = new ReserveRequest(7L, 2);

    @Test
    void shouldTranslateNotFoundToBusinessException() {
        InventoryClient client = factory.create(feignException(404));

        assertThatThrownBy(() -> client.reserveStock(request))
                .as("404 от склада — это бизнес-отказ, а не техническая деградация")
                .isInstanceOf(OrderProcessingException.class)
                .hasMessageContaining("7");
    }

    @Test
    void shouldTranslateConflictToBusinessException() {
        InventoryClient client = factory.create(feignException(409));

        assertThatThrownBy(() -> client.reserveStock(request))
                .as("409 Conflict от склада — это бизнес-отказ, а не техническая деградация")
                .isInstanceOf(OrderProcessingException.class)
                .hasMessageContaining("7");
    }

    @Test
    void shouldTranslateTechnicalFailureOnReserveToUnavailableException() {
        RuntimeException cause = new RuntimeException("Read timed out");
        InventoryClient client = factory.create(cause);

        assertThatThrownBy(() -> client.reserveStock(request))
                .as("Техническая ошибка склада при резервировании должна быть типизирована")
                .isInstanceOf(InventoryServiceUnavailableException.class)
                .hasMessageContaining("inventory-service")
                .hasCause(cause);
    }

    @Test
    void shouldTranslateTechnicalFailureOnReleaseToUnavailableException() {
        RuntimeException cause = new RuntimeException("Connection refused");
        InventoryClient client = factory.create(cause);

        assertThatThrownBy(() -> client.releaseStock(request))
                .as("Техническая ошибка склада при компенсации должна быть типизирована")
                .isInstanceOf(InventoryServiceUnavailableException.class)
                .hasMessageContaining("inventory-service")
                .hasCause(cause);
    }

    private static FeignException feignException(int status) {
        Request request = Request.create(
                Request.HttpMethod.POST,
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
