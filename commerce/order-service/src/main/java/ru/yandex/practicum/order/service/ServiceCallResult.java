package ru.yandex.practicum.order.service;

public sealed interface ServiceCallResult<T> {

    static <T> ServiceCallResult<T> success(T value) {
        return new Success<>(value);
    }

    static <T> ServiceCallResult<T> businessFailure(String message, Throwable cause) {
        return new BusinessFailure<>(message, cause);
    }

    static <T> ServiceCallResult<T> degraded(String message, Throwable cause) {
        return new Degraded<>(message, cause);
    }

    record Success<T>(T value) implements ServiceCallResult<T> {
    }

    record BusinessFailure<T>(String message, Throwable cause) implements ServiceCallResult<T> {
    }

    record Degraded<T>(String message, Throwable cause) implements ServiceCallResult<T> {
    }
}
