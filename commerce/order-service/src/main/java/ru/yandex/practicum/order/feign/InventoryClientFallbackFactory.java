package ru.yandex.practicum.order.feign;

import feign.FeignException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.openfeign.FallbackFactory;
import org.springframework.stereotype.Component;
import ru.yandex.practicum.order.dto.ReserveRequest;
import ru.yandex.practicum.order.dto.ReserveResponse;
import ru.yandex.practicum.order.exception.InventoryServiceUnavailableException;
import ru.yandex.practicum.order.exception.OrderProcessingException;

@Slf4j
@Component
public class InventoryClientFallbackFactory implements FallbackFactory<InventoryClient> {

    @Override
    public InventoryClient create(Throwable cause) {
        return new InventoryClient() {

            @Override
            public ReserveResponse reserveStock(ReserveRequest request) {
                Long productId = productId(request);
                int status = feignStatus(cause);
                if (status == 404) {
                    throw new OrderProcessingException(
                            "Складская запись для товара с id " + productId + " не найдена", cause);
                }
                if (status == 409) {
                    throw new OrderProcessingException(
                            "Недостаточно товара с id " + productId + " на складе", cause);
                }
                if (cause instanceof OrderProcessingException businessException) {
                    throw businessException;
                }
                log.warn("inventory-service недоступен при резервировании товара с id {}", productId, cause);
                throw new InventoryServiceUnavailableException(productId, cause);
            }

            @Override
            public ReserveResponse releaseStock(ReserveRequest request) {
                Long productId = productId(request);
                int status = feignStatus(cause);
                if (status == 404 || status == 409) {
                    throw new OrderProcessingException(
                            "Не удалось снять резерв для товара с id " + productId
                                    + ": склад ответил бизнес-ошибкой", cause);
                }
                if (cause instanceof OrderProcessingException businessException) {
                    throw businessException;
                }
                log.warn("inventory-service недоступен при снятии резерва товара с id {}", productId, cause);
                throw new InventoryServiceUnavailableException(productId, cause);
            }
        };
    }

    private static Long productId(ReserveRequest request) {
        return request == null ? null : request.productId();
    }

    private static int feignStatus(Throwable cause) {
        return cause instanceof FeignException feignException ? feignException.status() : -1;
    }
}
