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
import ru.yandex.practicum.order.exception.NotFoundException;
import ru.yandex.practicum.order.exception.OrderProcessingException;
import ru.yandex.practicum.order.feign.InventoryClient;
import ru.yandex.practicum.order.feign.ProductClient;
import ru.yandex.practicum.order.feign.ProductDto;
import ru.yandex.practicum.order.mapper.OrderMapper;
import ru.yandex.practicum.order.repository.OrderRepository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
            Map<Long, ProductDto> products = loadProducts(request);
            Map<Long, Integer> quantities = aggregateQuantities(request);

            for (Map.Entry<Long, Integer> entry : quantities.entrySet()) {
                reserve(entry.getKey(), entry.getValue());
                reservedItems.add(new ReservedItem(entry.getKey(), entry.getValue()));
            }

            Order order = OrderMapper.toEntity(request, products);
            order.setStatus(OrderStatus.CONFIRMED);
            order.setStatusDetails("Заказ подтверждён");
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

    private Map<Long, ProductDto> loadProducts(CreateOrderRequest request) {
        Map<Long, ProductDto> products = new LinkedHashMap<>();
        for (OrderItemRequest item : request.items()) {
            products.computeIfAbsent(item.productId(), this::fetchProduct);
        }
        return products;
    }

    private ProductDto fetchProduct(Long productId) {
        try {
            ProductDto product = productClient.getProductById(productId);
            if (product == null) {
                throw new OrderProcessingException("Товар с id " + productId + " не найден");
            }
            if (!Boolean.TRUE.equals(product.active())) {
                throw new OrderProcessingException("Товар с id " + productId + " снят с продажи");
            }
            return product;
        } catch (FeignException e) {
            if (e.status() == 404) {
                throw new OrderProcessingException("Товар с id " + productId + " не найден", e);
            }
            throw new OrderProcessingException(
                    "Не удалось получить данные товара с id " + productId, e);
        }
    }

    private Map<Long, Integer> aggregateQuantities(CreateOrderRequest request) {
        Map<Long, Integer> quantities = new LinkedHashMap<>();
        for (OrderItemRequest item : request.items()) {
            quantities.merge(item.productId(), item.quantity(), Integer::sum);
        }
        return quantities;
    }

    private void reserve(Long productId, Integer quantity) {
        try {
            ReserveResponse response = inventoryClient.reserveStock(new ReserveRequest(productId, quantity));
            if (response == null || !response.success()) {
                throw new OrderProcessingException("Не удалось зарезервировать товар с id " + productId);
            }
        } catch (FeignException e) {
            if (e.status() == 404) {
                throw new OrderProcessingException(
                        "Складская запись для товара с id " + productId + " не найдена", e);
            }
            if (e.status() == 409) {
                throw new OrderProcessingException(
                        "Недостаточно товара с id " + productId + " на складе", e);
            }
            throw new OrderProcessingException(
                    "Не удалось зарезервировать товар с id " + productId, e);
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

    private Order findOrder(Long id) {
        return orderRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Заказ с id " + id + " не найден"));
    }

    private BigDecimal calculateTotalPrice(List<OrderItem> items) {
        return items.stream()
                .map(item -> item.getPrice().multiply(BigDecimal.valueOf(item.getQuantity())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private record ReservedItem(Long productId, Integer quantity) {
    }
}
