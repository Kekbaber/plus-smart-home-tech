package ru.yandex.practicum.order;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import feign.FeignException;
import feign.Request;
import feign.Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import ru.yandex.practicum.order.dto.CreateOrderRequest;
import ru.yandex.practicum.order.dto.OrderItemRequest;
import ru.yandex.practicum.order.dto.ReserveRequest;
import ru.yandex.practicum.order.dto.ReserveResponse;
import ru.yandex.practicum.order.feign.InventoryClient;
import ru.yandex.practicum.order.feign.ProductClient;
import ru.yandex.practicum.order.feign.ProductDto;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest
@AutoConfigureMockMvc
@SuppressWarnings("unchecked")
class OrderServiceAcceptanceTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper json;

    @MockBean
    private ProductClient productClient;

    @MockBean
    private InventoryClient inventoryClient;

    private final ProductDto lamp = new ProductDto(
            1L,
            "Acceptance Smart Lamp",
            "Умная лампа",
            new BigDecimal("3490.00"),
            true
    );

    private final ProductDto plug = new ProductDto(
            2L,
            "Acceptance Smart Plug",
            "Умная розетка",
            new BigDecimal("1290.00"),
            true
    );

    @BeforeEach
    void setUp() {
        given(productClient.getProductById(1L)).willReturn(lamp);
        given(productClient.getProductById(2L)).willReturn(plug);
        given(inventoryClient.reserveStock(any())).willReturn(new ReserveResponse(true, 100, "Резерв создан"));
        given(inventoryClient.releaseStock(any())).willReturn(new ReserveResponse(true, 100, "Резерв снят"));
    }

    @Test
    void shouldCreateOrderStoreProductSnapshotAndFindOrderByIdAndEmail() throws Exception {
        CreateOrderRequest request = new CreateOrderRequest(
                "Acceptance Buyer",
                "acceptance-buyer@example.com",
                List.of(
                        new OrderItemRequest(1L, 2),
                        new OrderItemRequest(2L, 1),
                        new OrderItemRequest(1L, 1)
                )
        );

        MvcResult createResponse = postJson("/api/orders", request);

        assertThat(status(createResponse))
                .as("POST /api/orders должен создавать заказ и возвращать HTTP 201 Created")
                .isEqualTo(201);
        Map<String, Object> created = readMap(createResponse);
        Long orderId = asLong(created.get("id"));
        assertThat(orderId)
                .as("Созданный заказ должен содержать поле id")
                .isNotNull();
        assertThat(created.get("status"))
                .as("Новый заказ должен сохраняться в статусе CONFIRMED")
                .isEqualTo("CONFIRMED");
        assertThat(asDecimal(created.get("totalPrice")))
                .as("order-service должен сам рассчитывать totalPrice по снимку товаров из product-service")
                .isEqualByComparingTo("11760.00");
        assertThat((List<?>) created.get("items"))
                .as("Заказ должен хранить все позиции заказа")
                .hasSize(3)
                .anySatisfy(item -> assertThat((Map<String, Object>) item)
                        .as("Позиция заказа должна хранить снимок названия товара из product-service")
                        .containsEntry("productName", "Acceptance Smart Lamp"))
                .anySatisfy(item -> assertThat((Map<String, Object>) item)
                        .as("Позиция заказа должна хранить снимок цены товара из product-service")
                        .containsEntry("price", 3490.00));

        verify(productClient).getProductById(1L);
        verify(productClient).getProductById(2L);
        verify(inventoryClient).reserveStock(new ReserveRequest(1L, 3));
        verify(inventoryClient).reserveStock(new ReserveRequest(2L, 1));
        verify(inventoryClient, never()).releaseStock(any());

        MvcResult byIdResponse = mvc.perform(get("/api/orders/{id}", orderId)).andReturn();

        assertThat(status(byIdResponse))
                .as("GET /api/orders/{id} должен возвращать созданный заказ")
                .isEqualTo(200);
        assertThat(readMap(byIdResponse).get("customerEmail"))
                .as("GET /api/orders/{id} должен вернуть заказ с ожидаемым email клиента")
                .isEqualTo("acceptance-buyer@example.com");

        MvcResult byEmailResponse = mvc.perform(get("/api/orders/by-email")
                .param("email", "acceptance-buyer@example.com"))
                .andReturn();

        assertThat(status(byEmailResponse))
                .as("GET /api/orders/by-email?email=... должен возвращать заказы клиента")
                .isEqualTo(200);
        assertThat(readList(byEmailResponse))
                .as("Поиск заказов по email должен вернуть созданный заказ")
                .anySatisfy(item -> assertThat(item)
                        .containsEntry("customerEmail", "acceptance-buyer@example.com"));
    }

    @Test
    void shouldReturnUnprocessableEntityWhenProductIsNotFound() throws Exception {
        given(productClient.getProductById(404L)).willThrow(feignException(404));

        CreateOrderRequest request = new CreateOrderRequest(
                "Acceptance Buyer",
                "product-not-found@example.com",
                List.of(new OrderItemRequest(404L, 1))
        );

        MvcResult response = postJson("/api/orders", request);

        assertThat(status(response))
                .as("Если product-service вернул 404, заказ не создаётся и возвращается 422")
                .isEqualTo(422);
        assertThat((String) readMap(response).get("message"))
                .as("Сообщение должно быть сформулировано на уровне сценария заказа")
                .contains("404");
        verify(inventoryClient, never()).reserveStock(any());
    }

    @Test
    void shouldReturnUnprocessableEntityWhenProductIsInactive() throws Exception {
        given(productClient.getProductById(3L)).willReturn(new ProductDto(
                3L,
                "Inactive Product",
                "Снят с продажи",
                new BigDecimal("100.00"),
                false
        ));

        CreateOrderRequest request = new CreateOrderRequest(
                "Acceptance Buyer",
                "inactive@example.com",
                List.of(new OrderItemRequest(3L, 1))
        );

        MvcResult response = postJson("/api/orders", request);

        assertThat(status(response))
                .as("Если товар неактивен, заказ не создаётся и возвращается 422")
                .isEqualTo(422);
        assertThat((String) readMap(response).get("message"))
                .as("Сообщение должно сообщать, что товар снят с продажи")
                .contains("id 3");
        verify(inventoryClient, never()).reserveStock(any());
    }

    @Test
    void shouldReleasePreviousReservationWhenLaterReservationFails() throws Exception {
        given(inventoryClient.reserveStock(argThat(r -> r != null && Long.valueOf(1L).equals(r.productId()))))
                .willReturn(new ReserveResponse(true, 10, "Резерв создан"));
        given(inventoryClient.reserveStock(argThat(r -> r != null && Long.valueOf(2L).equals(r.productId()))))
                .willThrow(feignException(409));

        CreateOrderRequest request = new CreateOrderRequest(
                "Acceptance Buyer",
                "compensation@example.com",
                List.of(
                        new OrderItemRequest(1L, 2),
                        new OrderItemRequest(2L, 1)
                )
        );

        MvcResult response = postJson("/api/orders", request);

        assertThat(status(response))
                .as("Если резервирование второго товара не удалось, возвращается 422")
                .isEqualTo(422);
        assertThat((String) readMap(response).get("message"))
                .as("Сообщение должно сообщать о нехватке товара")
                .contains("id 2");
        verify(inventoryClient).releaseStock(new ReserveRequest(1L, 2));
        verify(inventoryClient, never()).releaseStock(new ReserveRequest(2L, 1));
    }

    @Test
    void shouldReturnBadRequestForInvalidOrderPayload() throws Exception {
        CreateOrderRequest invalidRequest = new CreateOrderRequest(
                "",
                "not-an-email",
                List.of()
        );

        MvcResult response = postJson("/api/orders", invalidRequest);

        assertThat(status(response))
                .as("POST /api/orders с невалидным телом запроса должен возвращать HTTP 400 Bad Request")
                .isEqualTo(400);
        assertThat(readMap(response))
                .as("Ответ ошибки должен содержать сообщение и детали валидации")
                .containsKeys("message", "validationErrors");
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

    private MvcResult postJson(String url, Object body) throws Exception {
        return mvc.perform(post(url)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body)))
                .andReturn();
    }

    private static int status(MvcResult result) {
        return result.getResponse().getStatus();
    }

    private Map<String, Object> readMap(MvcResult result) throws Exception {
        return json.readValue(result.getResponse().getContentAsString(), new TypeReference<>() {
        });
    }

    private List<Map<String, Object>> readList(MvcResult result) throws Exception {
        return json.readValue(result.getResponse().getContentAsString(), new TypeReference<>() {
        });
    }

    private static Long asLong(Object value) {
        return value == null ? null : ((Number) value).longValue();
    }

    private static BigDecimal asDecimal(Object value) {
        return new BigDecimal(value.toString());
    }
}
