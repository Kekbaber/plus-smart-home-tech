package ru.yandex.practicum.order.service;

import feign.FeignException;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.practicum.order.dto.CreateOrderRequest;
import ru.yandex.practicum.order.dto.OrderDto;
import ru.yandex.practicum.order.dto.OrderItemRequest;
import ru.yandex.practicum.order.dto.ReserveRequest;
import ru.yandex.practicum.order.dto.ReserveResponse;
import ru.yandex.practicum.order.entity.Order;
import ru.yandex.practicum.order.entity.OrderItem;
import ru.yandex.practicum.order.entity.OrderStatus;
import ru.yandex.practicum.order.exception.InventoryServiceUnavailableException;
import ru.yandex.practicum.order.exception.NotFoundException;
import ru.yandex.practicum.order.exception.OrderProcessingException;
import ru.yandex.practicum.order.exception.ProductServiceUnavailableException;
import ru.yandex.practicum.order.feign.InventoryClient;
import ru.yandex.practicum.order.feign.ProductClient;
import ru.yandex.practicum.order.feign.ProductDto;
import ru.yandex.practicum.order.mapper.OrderMapper;
import ru.yandex.practicum.order.repository.OrderRepository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class OrderService {

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);

    private final OrderRepository orderRepository;
    private final OrderPersistenceService orderPersistenceService;
    private final ProductClient productClient;
    private final InventoryClient inventoryClient;

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public OrderDto create(CreateOrderRequest request) {
        List<ReservedItem> reservedItems = new ArrayList<>();
        try {
            ProductLoadResult productLoad = loadProducts(request);
            String degradationReason = productLoad.degradationReason();

            if (degradationReason == null) {
                for (Map.Entry<Long, Integer> entry : aggregateQuantities(request).entrySet()) {
                    ServiceCallResult<ReserveResponse> result = reserve(entry.getKey(), entry.getValue());
                    if (result instanceof ServiceCallResult.Success<ReserveResponse>) {
                        reservedItems.add(new ReservedItem(entry.getKey(), entry.getValue()));
                    } else if (result instanceof ServiceCallResult.BusinessFailure<ReserveResponse> failure) {
                        throw new OrderProcessingException(failure.message(), failure.cause());
                    } else if (result instanceof ServiceCallResult.Degraded<ReserveResponse> degraded) {
                        degradationReason = degraded.message();
                        releaseReservations(reservedItems);
                        reservedItems.clear();
                        break;
                    }
                }
            }

            Order order = OrderMapper.toEntity(request, productLoad.products());
            if (degradationReason == null) {
                order.setStatus(OrderStatus.CONFIRMED);
                order.setStatusDetails("Заказ подтверждён");
            } else {
                order.setStatus(OrderStatus.PENDING_CONFIRMATION);
                order.setStatusDetails("Заказ требует ручной проверки: " + degradationReason);
                log.warn("Заказ для {} сохранён в статусе PENDING_CONFIRMATION: {}",
                        request.customerEmail(), degradationReason);
            }
            order.setCreatedAt(LocalDateTime.now());
            order.setTotalPrice(calculateTotalPrice(order.getItems()));

            return orderPersistenceService.save(order);
        } catch (OrderProcessingException e) {
            releaseReservations(reservedItems);
            throw e;
        } catch (RuntimeException e) {
            releaseReservations(reservedItems);
            throw new OrderProcessingException("Не удалось обработать заказ", e);
        }
    }

    @Transactional(readOnly = true)
    public OrderDto getById(Long id) {
        return OrderMapper.toDto(findOrder(id));
    }

    @Transactional(readOnly = true)
    public List<OrderDto> getAll() {
        return orderRepository.findAll().stream()
                .map(OrderMapper::toDto)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<OrderDto> getByEmail(String email) {
        return orderRepository.findByCustomerEmailIgnoreCase(email).stream()
                .map(OrderMapper::toDto)
                .toList();
    }

    private ProductLoadResult loadProducts(CreateOrderRequest request) {
        Map<Long, ProductDto> products = new LinkedHashMap<>();
        Set<Long> processedProductIds = new HashSet<>();
        String degradationReason = null;

        for (OrderItemRequest item : request.items()) {
            Long productId = item.productId();
            if (!processedProductIds.add(productId)) {
                continue;
            }

            ServiceCallResult<ProductDto> result = fetchProduct(productId);
            if (result instanceof ServiceCallResult.Success<ProductDto> success) {
                products.put(productId, success.value());
            } else if (result instanceof ServiceCallResult.BusinessFailure<ProductDto> failure) {
                throw new OrderProcessingException(failure.message(), failure.cause());
            } else if (result instanceof ServiceCallResult.Degraded<ProductDto> degraded) {
                degradationReason = degraded.message();
            }
        }

        return new ProductLoadResult(products, degradationReason);
    }

    private ServiceCallResult<ProductDto> fetchProduct(Long productId) {
        try {
            ProductDto product = productClient.getProductById(productId);
            if (product == null) {
                return ServiceCallResult.degraded(productDegradedReason(productId), null);
            }
            if (!Boolean.TRUE.equals(product.active())) {
                return ServiceCallResult.businessFailure(
                        "Товар с id " + productId + " снят с продажи", null);
            }
            return ServiceCallResult.success(product);
        } catch (ProductServiceUnavailableException e) {
            return ServiceCallResult.degraded(productDegradedReason(productId), e);
        } catch (OrderProcessingException e) {
            return ServiceCallResult.businessFailure(e.getMessage(), e);
        } catch (FeignException e) {
            if (e.status() == 404) {
                return ServiceCallResult.businessFailure(
                        "Товар с id " + productId + " не найден", e);
            }
            return ServiceCallResult.degraded(productDegradedReason(productId), e);
        }
    }

    private Map<Long, Integer> aggregateQuantities(CreateOrderRequest request) {
        Map<Long, Integer> quantities = new LinkedHashMap<>();
        for (OrderItemRequest item : request.items()) {
            quantities.merge(item.productId(), item.quantity(), Integer::sum);
        }
        return quantities;
    }

    private ServiceCallResult<ReserveResponse> reserve(Long productId, Integer quantity) {
        try {
            ReserveResponse response = inventoryClient.reserveStock(new ReserveRequest(productId, quantity));
            if (response == null) {
                return ServiceCallResult.degraded(inventoryDegradedReason(productId), null);
            }
            if (!response.success()) {
                return ServiceCallResult.businessFailure(
                        "Не удалось зарезервировать товар с id " + productId, null);
            }
            return ServiceCallResult.success(response);
        } catch (InventoryServiceUnavailableException e) {
            return ServiceCallResult.degraded(inventoryDegradedReason(productId), e);
        } catch (OrderProcessingException e) {
            return ServiceCallResult.businessFailure(e.getMessage(), e);
        } catch (FeignException e) {
            if (e.status() == 404) {
                return ServiceCallResult.businessFailure(
                        "Складская запись для товара с id " + productId + " не найдена", e);
            }
            if (e.status() == 409) {
                return ServiceCallResult.businessFailure(
                        "Недостаточно товара с id " + productId + " на складе", e);
            }
            return ServiceCallResult.degraded(inventoryDegradedReason(productId), e);
        }
    }

    private void releaseReservations(List<ReservedItem> reservedItems) {
        for (int i = reservedItems.size() - 1; i >= 0; i--) {
            ReservedItem item = reservedItems.get(i);
            try {
                ReserveResponse response = inventoryClient.releaseStock(
                        new ReserveRequest(item.productId(), item.quantity()));
                if (response == null || !response.success()) {
                    log.warn("Не удалось снять резерв для товара с id {}: сервис склада вернул неуспешный результат",
                            item.productId());
                }
            } catch (RuntimeException e) {
                log.error("Не удалось снять резерв для товара с id {}", item.productId(), e);
            }
        }
    }

    private static String productDegradedReason(Long productId) {
        return "product-service недоступен, данные каталога для товара с id " + productId + " не получены";
    }

    private static String inventoryDegradedReason(Long productId) {
        return "inventory-service недоступен, резервирование товара с id " + productId + " не подтверждено";
    }

    private Order findOrder(Long id) {
        return orderRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Заказ с id " + id + " не найден"));
    }

    private BigDecimal calculateTotalPrice(List<OrderItem> items) {
        return items.stream()
                .map(item -> item.getPrice().multiply(BigDecimal.valueOf(item.getQuantity())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private record ProductLoadResult(Map<Long, ProductDto> products, String degradationReason) {
    }

    private record ReservedItem(Long productId, Integer quantity) {
    }
}
