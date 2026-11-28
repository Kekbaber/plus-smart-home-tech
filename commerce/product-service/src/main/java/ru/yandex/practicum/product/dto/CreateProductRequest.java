package ru.yandex.practicum.product.dto;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;

public record CreateProductRequest(

        @NotBlank(message = "Название товара обязательно")
        @Size(max = 255, message = "Название не может быть длиннее 255 символов")
        String name,

        @Size(max = 2000, message = "Описание не может быть длиннее 2000 символов")
        String description,

        @NotNull(message = "Цена обязательна")
        @DecimalMin(value = "0.01", message = "Цена должна быть больше нуля")
        @Digits(integer = 10, fraction = 2, message = "Цена должна содержать не более 10 цифр до и 2 после запятой")
        BigDecimal price,

        Long categoryId,

        @Size(max = 1000, message = "URL изображения не может быть длиннее 1000 символов")
        String imageUrl
) {
}