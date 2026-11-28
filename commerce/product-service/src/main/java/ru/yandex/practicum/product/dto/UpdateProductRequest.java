package ru.yandex.practicum.product.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

public record UpdateProductRequest(

        @Size(min = 1, max = 255, message = "Название должно содержать от 1 до 255 символов")
        @Pattern(regexp = ".*\\S.*", message = "Название товара не может быть пустым")
        String name,

        @Size(max = 2000, message = "Описание не может быть длиннее 2000 символов")
        String description,

        @DecimalMin(value = "0.01", message = "Цена должна быть больше нуля")
        @Digits(integer = 10, fraction = 2, message = "Цена должна содержать не более 10 цифр до и 2 после запятой")
        BigDecimal price,

        Long categoryId,

        @Size(max = 1000, message = "URL изображения не может быть длиннее 1000 символов")
        String imageUrl,

        Boolean active
) {
}