package dev.bothub.payment.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import dev.bothub.auth.application.Account;
import dev.bothub.auth.application.AccountAuthentication;
import dev.bothub.auth.persistence.User;
import dev.bothub.auth.persistence.UserRepository;
import dev.bothub.bot.persistence.BotRepository;
import dev.bothub.chat.application.ChatTransactions;
import dev.bothub.model.persistence.ModelRepository;
import dev.bothub.observability.ApiRequestLoggingFilter;
import dev.bothub.payment.application.CardFields;
import dev.bothub.payment.persistence.PaymentCard;
import dev.bothub.payment.persistence.PaymentCardRepository;
import dev.bothub.payment.persistence.PaymentCardRepository.CardRow;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(
        properties = {
            "spring.autoconfigure.exclude=org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
            "spring.flyway.enabled=false",
            "spring.data.redis.password="
        })
@MockitoBean(types = {BotRepository.class, ModelRepository.class, ChatTransactions.class})
class PaymentHttpTest {
    private static final String CARDS = PaymentRoutes.CARDS;
    private static final String CARD = CARDS + "/42";
    private static final String PACKAGES = PaymentRoutes.PACKAGES;
    private static final String PURCHASES = PaymentRoutes.PURCHASES;
    private static final String JSON = "application/json";
    private static final String MERGE_PATCH = "application/merge-patch+json";
    private static final String NUMBER = "synthetic-number-1042";
    private static final String CVC = "synthetic-cvc-value";
    private static final String CREATE =
            """
            {"displayName":" Demo card ","cardNumber":"synthetic-number-1042",
             "expirationMonth":" test month ","expirationYear":"test year","cvc":"synthetic-cvc-value"}
            """;
    private static final String BUY =
            """
            {"packageId":"botties-500","paymentCardId":"42"}
            """;

    @Autowired private WebApplicationContext context;
    @Autowired private FilterChainProxy security;
    @Autowired private ApiRequestLoggingFilter logging;
    @Autowired private ObjectMapper mapper;
    @MockitoBean private UserRepository users;
    @MockitoBean private AccountAuthentication accounts;
    @MockitoBean private PaymentCardRepository cards;
    private MockMvc http;
    private MockHttpSession owner;

    @BeforeEach
    void fixtures() {
        http = MockMvcBuilders.webAppContextSetup(context).addFilters(logging, security).build();
        when(accounts.currentAccount(1L)).thenReturn(new Account(1L, "First", false, 150));
        when(accounts.currentAccount(2L)).thenReturn(new Account(2L, "Second", false, 150));
        when(accounts.currentAccount(3L)).thenReturn(new Account(3L, "Admin", true, 150));
        when(accounts.currentAccount(4L)).thenThrow(new AccessDeniedException("blocked"));
        owner = session(1);
    }

    @Test
    void checksCsrfBeforeAccountAuthorization(CapturedOutput logs) throws Exception {
        for (var request : List.of(get(CARDS), get(CARD), get(PACKAGES))) {
            var anonymous = http.perform(request).andReturn();
            problem(anonymous, 401, "authentication_required");
            assertThat(anonymous.getResponse().getHeader("WWW-Authenticate"))
                    .isEqualTo("Session realm=\"BotHub\"");
            problem(http.perform(request.session(session(4))).andReturn(), 403, "access_denied");
        }
        for (var request : List.of(post(CARDS), patch(CARD), delete(CARD), post(PURCHASES))) {
            problem(http.perform(request.session(owner)).andReturn(), 403, "csrf_failed");
        }
        var denied = write(session(4), delete(CARD));
        problem(denied, 403, "access_denied");
        var invalid = http.perform(get(CARDS + "?bad=synthetic").session(owner)).andReturn();
        problem(invalid, 400, "invalid_query_parameter");
        assertThat(logs.getAll().lines())
                .anySatisfy(
                        line ->
                                assertThat(line)
                                        .contains(
                                                invalid.getResponse().getHeader("X-Request-ID"),
                                                "http_request",
                                                "problem=\"invalid_query_parameter\""));
        assertThat(logs.getAll().lines())
                .anySatisfy(
                        line ->
                                assertThat(line)
                                        .contains(
                                                denied.getResponse().getHeader("X-Request-ID"),
                                                "http_request",
                                                "path=\"[unmatched]\"",
                                                "403")
                                        .doesNotContain(CARD));
        verifyNoInteractions(cards, users);
    }

    @Test
    void validatesPagingAndUsesTheSessionOwnerAndLongOffset() throws Exception {
        var newest = row(42, NUMBER);
        var oldest = row(7, "1234");
        when(cards.findOwnedPage(1, true, 2, 0)).thenReturn(List.of(newest, oldest));
        when(cards.findOwnedPage(1, true, 2, 1)).thenReturn(List.of(oldest));

        var first =
                json(
                        http.perform(
                                        get(CARDS)
                                                .session(owner)
                                                .param("pageSize", "1")
                                                .param("sort", "-id"))
                                .andReturn(),
                        200);
        assertThat(first.get("hasNext").asBoolean()).isTrue();
        JsonNode summary = first.get("items").get(0);
        assertThat(summary.propertyNames())
                .containsExactlyInAnyOrder("id", "displayName", "maskedCardNumber");
        assertThat(summary.get("maskedCardNumber").asString()).isEqualTo("****1042");

        var next =
                json(
                        http.perform(
                                        get(CARDS)
                                                .session(owner)
                                                .param("page", "1")
                                                .param("pageSize", "1")
                                                .param("sort", "-id"))
                                .andReturn(),
                        200);
        assertThat(next.get("items").get(0).get("maskedCardNumber").asString()).isEqualTo("****");
        assertThat(next.get("hasNext").asBoolean()).isFalse();

        for (long id : List.of(1L, 2L, 3L)) {
            var empty =
                    json(
                            http.perform(
                                            get(CARDS)
                                                    .session(session(id))
                                                    .param("page", "2147483647")
                                                    .param("pageSize", "100"))
                                    .andReturn(),
                            200);
            assertThat(empty.get("items").size()).isZero();
            assertThat(empty.get("page").asInt()).isEqualTo(Integer.MAX_VALUE);
            assertThat(empty.get("pageSize").asInt()).isEqualTo(100);
            assertThat(empty.get("hasNext").asBoolean()).isFalse();
            verify(cards).findOwnedPage(id, false, 101, 214748364700L);
        }
        for (var query :
                List.of(
                        get(CARDS).param("ownerId", "1"),
                        get(CARDS).param("page", "0", "1"),
                        get(CARDS).param("page", "2147483648"),
                        get(CARDS).param("pageSize", "101"),
                        get(CARDS).param("sort", "id,-id"),
                        get(CARDS).param("sort", "displayName"),
                        get(PACKAGES).param("page", "0"))) {
            problem(http.perform(query.session(owner)).andReturn(), 400, "invalid_query_parameter");
        }
        for (String invalid : List.of("0", "042", "-1", "abc", "9223372036854775808")) {
            problem(
                    http.perform(get(CARDS + "/" + invalid).session(owner)).andReturn(),
                    400,
                    "invalid_payment_card_id");
        }
    }

    @Test
    void createsAndEditsOwnedCardsAndKeepsSensitiveFieldsOutOfResponsesAndLogs(CapturedOutput logs)
            throws Exception {
        when(cards.save(any(PaymentCard.class)))
                .thenAnswer(
                        call -> {
                            PaymentCard saved = call.getArgument(0);
                            ReflectionTestUtils.setField(saved, "id", 42L);
                            assertThat(ReflectionTestUtils.getField(saved, "userId")).isEqualTo(1L);
                            when(cards.findByUserIdAndId(1, 42)).thenReturn(Optional.of(saved));
                            when(cards.lockOwned(1, 42)).thenReturn(Optional.of(saved));
                            return saved;
                        });
        var created = write(owner, post(CARDS).contentType(JSON).content(CREATE));
        assertThat(created.getResponse().getHeader("Location")).isEqualTo(CARD);
        var card = json(created, 201);
        assertThat(card.propertyNames())
                .containsExactlyInAnyOrder(
                        "id",
                        "displayName",
                        "maskedCardNumber",
                        "expirationMonth",
                        "expirationYear");
        assertThat(card.get("displayName").asString()).isEqualTo(" Demo card ");
        assertThat(card.get("expirationMonth").asString()).isEqualTo(" test month ");
        assertThat(card.get("maskedCardNumber").asString()).isEqualTo("****1042");
        assertThat(json(http.perform(get(CARD).session(owner)).andReturn(), 200)).isEqualTo(card);
        var edited =
                json(
                        write(
                                owner,
                                patch(CARD)
                                        .contentType(MERGE_PATCH)
                                        .content(
                                                """
                        {"expirationYear":"updated year"}
                        """)),
                        200);
        assertThat(edited.get("expirationYear").asString()).isEqualTo("updated year");
        assertThat(edited.get("maskedCardNumber")).isEqualTo(card.get("maskedCardNumber"));
        assertThat(json(write(owner, patch(CARD).contentType(MERGE_PATCH).content("{}")), 200))
                .isEqualTo(edited);

        var removal = write(owner, delete(CARD));
        check(removal, 204);
        assertThat(removal.getResponse().getContentAsString()).isEmpty();
        verify(cards).delete(any(PaymentCard.class));

        doThrow(new DataIntegrityViolationException(NUMBER + " " + CVC))
                .when(cards)
                .save(any(PaymentCard.class));
        problem(write(owner, post(CARDS).contentType(JSON).content(CREATE)), 500, "internal_error");
        problem(
                write(owner, post(CARDS).contentType(JSON).content(CREATE + CVC)),
                400,
                "invalid_request_body");
        assertThat(logs.getAll()).doesNotContain(NUMBER, CVC);
    }

    @ParameterizedTest
    @CsvSource(
            value = {"1234|****", "test-٤٢٤٢|****", "test-0021|****0021", "text-01x2|****"},
            delimiter = '|')
    void masksOnlyASuffixOfFourAsciiDigits(String value, String expected) throws Exception {
        when(cards.findByUserIdAndId(1, 42)).thenReturn(Optional.of(stored(value)));
        var detail = json(http.perform(get(CARD).session(owner)).andReturn(), 200);
        assertThat(detail.get("maskedCardNumber").asString()).isEqualTo(expected);
    }

    @Test
    void givesTheSameNotFoundResponseForMissingAndForeignCards() throws Exception {
        PaymentCard stored = stored(NUMBER);
        when(cards.findByUserIdAndId(1, 42)).thenReturn(Optional.of(stored));
        var missing = json(http.perform(get(CARDS + "/99").session(owner)).andReturn(), 404);
        assertThat(missing.get("code").asString()).isEqualTo("payment_card_not_found");
        for (long id : List.of(2L, 3L)) {
            when(users.lockById(id))
                    .thenReturn(
                            Optional.of(
                                    new User("user@example.test", "User", "hash", Instant.EPOCH)));
            var caller = session(id);
            assertThat(json(http.perform(get(CARD).session(caller)).andReturn(), 404))
                    .isEqualTo(missing);
            assertThat(json(write(caller, patch(CARD).contentType(MERGE_PATCH).content("{}")), 404))
                    .isEqualTo(missing);
            assertThat(json(write(caller, delete(CARD)), 404)).isEqualTo(missing);
            assertThat(json(write(caller, post(PURCHASES).contentType(JSON).content(BUY)), 404))
                    .isEqualTo(missing);
        }
        verify(cards).findByUserIdAndId(2, 42);
        verify(cards).findByUserIdAndId(3, 42);
    }

    @Test
    void rejectsMalformedJsonWrongMediaTypesAndInvalidFields() throws Exception {
        problem(write(owner, post(CARDS).contentType(JSON)), 400, "invalid_request_body");
        problem(
                write(owner, post(CARDS).contentType("text/plain").content(CREATE)),
                415,
                "unsupported_media_type");
        problem(
                write(owner, patch(CARD).contentType(JSON).content("{}")),
                415,
                "unsupported_media_type");
        problem(
                write(owner, post(PURCHASES).contentType(MERGE_PATCH).content(BUY)),
                415,
                "unsupported_media_type");
        problem(
                write(owner, patch(CARD).contentType(MERGE_PATCH).content("{")),
                400,
                "invalid_request_body");
        issue(
                json(write(owner, post(CARDS).contentType(JSON).content("null")), 422),
                "",
                "invalid_type");
        var badCard =
                json(
                        write(
                                owner,
                                post(CARDS)
                                        .contentType(JSON)
                                        .content(
                                                """
                {"displayName":" ","cardNumber":45,"expirationMonth":null,"cvc":"bad\\u0000text",
                 "userId":1,"maskedCardNumber":"ignored","unknown~/field":"ignored"}
                """)),
                        422);
        issue(badCard, "/displayName", "blank");
        issue(badCard, "/cardNumber", "invalid_type");
        issue(badCard, "/expirationMonth", "required");
        issue(badCard, "/expirationYear", "required");
        issue(badCard, "/cvc", "invalid_value");
        issue(badCard, "/userId", "unknown_field");
        issue(badCard, "/maskedCardNumber", "unknown_field");
        issue(badCard, "/unknown~0~1field", "unknown_field");
        var nullPatch =
                json(
                        write(
                                owner,
                                patch(CARD)
                                        .contentType(MERGE_PATCH)
                                        .content(
                                                """
                {"displayName":null,"cardNumber":null,"expirationMonth":null,"expirationYear":null,"cvc":null}
                """)),
                        422);
        for (String field :
                List.of("displayName", "cardNumber", "expirationMonth", "expirationYear", "cvc")) {
            issue(nullPatch, "/" + field, "required");
        }
        var badPurchase =
                json(
                        write(
                                owner,
                                post(PURCHASES)
                                        .contentType(JSON)
                                        .content(
                                                """
                {"packageId":"unknown","paymentCardId":"9223372036854775808","creditedBotties":1000}
                """)),
                        422);
        issue(badPurchase, "/packageId", "invalid_value");
        issue(badPurchase, "/paymentCardId", "invalid_value");
        issue(badPurchase, "/creditedBotties", "unknown_field");
        verifyNoInteractions(cards, users);
    }

    @Test
    void returnsFixedPricesAndCreditsTheLockedBalanceOrRejectsOverflow() throws Exception {
        var catalog = json(http.perform(get(PACKAGES).session(owner)).andReturn(), 200);
        assertThat(catalog)
                .isEqualTo(
                        mapper.readTree(
                                """
                {"items":[{"id":"botties-200","bottiesAmount":200,"price":{"amountMinor":500,"currency":"USD"}},
                {"id":"botties-500","bottiesAmount":500,"price":{"amountMinor":1000,"currency":"USD"}},
                {"id":"botties-1000","bottiesAmount":1000,"price":{"amountMinor":2000,"currency":"USD"}}]}
                """));
        var user = new User("user@example.test", "User", "hash", Instant.EPOCH);
        when(users.lockById(1)).thenReturn(Optional.of(user));
        when(cards.lockOwned(1, 42)).thenReturn(Optional.of(stored(NUMBER)));
        assertThat(json(write(owner, post(PURCHASES).contentType(JSON).content(BUY)), 200))
                .isEqualTo(
                        mapper.readTree(
                                """
                        {"creditedBotties":500,"bottiesBalance":650}
                        """));
        assertThat(user.tryCreditBotties(Integer.MAX_VALUE - 650)).isTrue();
        problem(
                write(owner, post(PURCHASES).contentType(JSON).content(BUY)),
                409,
                "botties_balance_overflow");
        assertThat(user.getBottiesBalance()).isEqualTo(Integer.MAX_VALUE);
    }

    private static PaymentCard stored(String number) {
        var card =
                new PaymentCard(
                        1, new CardFields("Demo card", number, "test month", "test year", CVC));
        ReflectionTestUtils.setField(card, "id", 42L);
        return card;
    }

    private static CardRow row(long id, String number) {
        var row = mock(CardRow.class);
        when(row.getId()).thenReturn(id);
        when(row.getDisplayName()).thenReturn("Demo card " + id);
        when(row.getCardNumber()).thenReturn(number);
        return row;
    }

    private static MockHttpSession session(long id) {
        var session = new MockHttpSession();
        session.setAttribute(
                HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                new SecurityContextImpl(
                        UsernamePasswordAuthenticationToken.authenticated(id, null, List.of())));
        return session;
    }

    private MvcResult write(MockHttpSession session, MockHttpServletRequestBuilder request)
            throws Exception {
        var token =
                json(http.perform(get("/api/v1/auth/csrf-token").session(session)).andReturn(), 200)
                        .get("token")
                        .asString();
        return http.perform(request.session(session).header("X-CSRF-TOKEN", token)).andReturn();
    }

    private void problem(MvcResult result, int status, String code) throws Exception {
        assertThat(json(result, status).get("code").asString()).isEqualTo(code);
        assertThat(result.getResponse().getContentType()).startsWith("application/problem+json");
    }

    private static void issue(JsonNode body, String pointer, String code) {
        assertThat(body.get("code").asString()).isEqualTo("validation_failed");
        assertThat(body.get("errors"))
                .anySatisfy(
                        issue -> {
                            assertThat(issue.get("pointer").asString()).isEqualTo(pointer);
                            assertThat(issue.get("code").asString()).isEqualTo(code);
                        });
    }

    private JsonNode json(MvcResult result, int status) throws Exception {
        check(result, status);
        return mapper.readTree(result.getResponse().getContentAsByteArray());
    }

    private static void check(MvcResult result, int status) throws Exception {
        var response = result.getResponse();
        String content = response.getContentAsString();
        assertThat(response.getStatus()).as(content).isEqualTo(status);
        assertThat(content).doesNotContain(NUMBER, CVC);
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(response.getHeader("X-Request-ID")).isNotBlank();
    }
}
