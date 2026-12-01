package ru.yandex.practicum.order.feign;

import feign.FeignException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.openfeign.FallbackFactory;
import org.springframework.stereotype.Component;
import ru.yandex.practicum.order.exception.OrderProcessingException;
import ru.yandex.practicum.order.exception.ProductServiceUnavailableException;

@Slf4j
@Component
public class ProductClientFallbackFactory implements FallbackFactory<ProductClient> {

    @Override
    public ProductClient create(Throwable cause) {
        return productId -> {
            if (cause instanceof FeignException feignException && feignException.status() == 404) {
                throw new OrderProcessingException(
                        "Товар с id " + productId + " не найден", cause);
            }
            if (cause instanceof OrderProcessingException businessException) {
                throw businessException;
            }
            log.warn("product-service недоступен при получении товара с id {}", productId, cause);
            throw new ProductServiceUnavailableException(productId, cause);
        };
    }
}
