package ru.yandex.practicum.order.mapper;

import ru.yandex.practicum.order.dto.CreateOrderRequest;
import ru.yandex.practicum.order.dto.OrderDto;
import ru.yandex.practicum.order.dto.OrderItemDto;
import ru.yandex.practicum.order.dto.OrderItemRequest;
import ru.yandex.practicum.order.entity.Order;
import ru.yandex.practicum.order.entity.OrderItem;
import ru.yandex.practicum.order.feign.ProductDto;

import java.math.BigDecimal;
import java.util.Map;

public final class OrderMapper {

    private OrderMapper() {
    }

    public static OrderDto toDto(Order order) {
        return new OrderDto(
                order.getId(),
                order.getCustomerName(),
                order.getCustomerEmail(),
                order.getStatus().name(),
                order.getTotalPrice(),
                order.getStatusDetails(),
                order.getCreatedAt(),
                order.getItems().stream()
                        .map(OrderMapper::toDto)
                        .toList()
        );
    }

    public static OrderItemDto toDto(OrderItem item) {
        return new OrderItemDto(
                item.getId(),
                item.getProductId(),
                item.getProductName(),
                item.getQuantity(),
                item.getPrice()
        );
    }

    public static Order toEntity(CreateOrderRequest request, Map<Long, ProductDto> products) {
        Order order = new Order();
        order.setCustomerName(request.customerName());
        order.setCustomerEmail(request.customerEmail());
        for (OrderItemRequest itemRequest : request.items()) {
            OrderItem item = toEntity(itemRequest, products.get(itemRequest.productId()));
            item.setOrder(order);
            order.getItems().add(item);
        }
        return order;
    }

    public static OrderItem toEntity(OrderItemRequest request, ProductDto product) {
        OrderItem item = new OrderItem();
        item.setProductId(request.productId());
        item.setQuantity(request.quantity());
        if (product == null) {
            item.setProductName("Товар #" + request.productId() + " (ожидает проверки)");
            item.setPrice(BigDecimal.ZERO);
        } else {
            item.setProductName(product.name());
            item.setPrice(product.price());
        }
        return item;
    }
}
