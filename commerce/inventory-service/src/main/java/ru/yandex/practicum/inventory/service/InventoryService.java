package ru.yandex.practicum.inventory.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.practicum.inventory.dto.InventoryDto;
import ru.yandex.practicum.inventory.dto.ReserveRequest;
import ru.yandex.practicum.inventory.dto.ReserveResponse;
import ru.yandex.practicum.inventory.dto.UpdateInventoryRequest;
import ru.yandex.practicum.inventory.entity.Inventory;
import ru.yandex.practicum.inventory.exception.InsufficientStockException;
import ru.yandex.practicum.inventory.exception.NotFoundException;
import ru.yandex.practicum.inventory.mapper.InventoryMapper;
import ru.yandex.practicum.inventory.repository.InventoryRepository;

import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class InventoryService {

    private final InventoryRepository inventoryRepository;

    public List<InventoryDto> getAll() {
        return inventoryRepository.findAll().stream()
                .map(InventoryMapper::toDto)
                .toList();
    }

    public InventoryDto getByProductId(Long productId) {
        return InventoryMapper.toDto(findByProductId(productId));
    }

    @Transactional
    public InventoryDto create(UpdateInventoryRequest request) {
        if (inventoryRepository.existsByProductId(request.productId())) {
            throw new IllegalStateException(
                    "Складская запись для товара с id " + request.productId() + " уже существует");
        }
        Inventory inventory = InventoryMapper.toEntity(request);
        inventory.setReservedQuantity(0);
        return InventoryMapper.toDto(inventoryRepository.save(inventory));
    }

    @Transactional
    public InventoryDto update(UpdateInventoryRequest request) {
        Inventory inventory = findByProductId(request.productId());
        if (request.quantity() < inventory.getReservedQuantity()) {
            throw new IllegalStateException(
                    "Количество товара не может быть меньше зарезервированного: зарезервировано "
                            + inventory.getReservedQuantity() + ", передано " + request.quantity());
        }
        inventory.setQuantity(request.quantity());
        return InventoryMapper.toDto(inventoryRepository.save(inventory));
    }

    @Transactional
    public ReserveResponse reserve(ReserveRequest request) {
        Inventory inventory = findByProductId(request.productId());
        int availableQuantity = inventory.getQuantity() - inventory.getReservedQuantity();
        if (availableQuantity < request.quantity()) {
            throw new InsufficientStockException(
                    "Недостаточно товара с id " + request.productId() + ": доступно "
                            + availableQuantity + ", запрошено " + request.quantity());
        }
        inventory.setReservedQuantity(inventory.getReservedQuantity() + request.quantity());
        inventoryRepository.save(inventory);
        return new ReserveResponse(
                true,
                inventory.getQuantity() - inventory.getReservedQuantity(),
                "Товар успешно зарезервирован");
    }

    @Transactional
    public ReserveResponse release(ReserveRequest request) {
        Inventory inventory = findByProductId(request.productId());
        if (inventory.getReservedQuantity() < request.quantity()) {
            throw new IllegalArgumentException(
                    "Недостаточно зарезервированного количества товара с id " + request.productId()
                            + ": зарезервировано " + inventory.getReservedQuantity()
                            + ", запрошено " + request.quantity());
        }
        inventory.setReservedQuantity(inventory.getReservedQuantity() - request.quantity());
        inventoryRepository.save(inventory);
        return new ReserveResponse(
                true,
                inventory.getQuantity() - inventory.getReservedQuantity(),
                "Резерв успешно снят");
    }

    private Inventory findByProductId(Long productId) {
        return inventoryRepository.findByProductId(productId)
                .orElseThrow(() -> new NotFoundException(
                        "Складская запись для товара с id " + productId + " не найдена"));
    }
}
