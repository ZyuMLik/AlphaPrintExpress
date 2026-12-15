package com.zyumlik.springboot.alphaprintexpress;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zyumlik.springboot.alphaprintexpress.config.MyUserDetails;
import com.zyumlik.springboot.alphaprintexpress.dto.AgencyLaminationTariffUpdate.Prices;
import com.zyumlik.springboot.alphaprintexpress.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.net.CookieManager;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static com.zyumlik.springboot.alphaprintexpress.controller.REST.AgencyLaminationTariffController.PATH;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1",
        "spring.config.location=optional:classpath:/agency-tariff-no-config/",
        "spring.datasource.url=jdbc:h2:mem:ape_agency_tariff;MODE=MySQL;DB_CLOSE_ON_EXIT=FALSE",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        // The historical schema can contain prices below the current JPA validation minimum.
        "spring.jpa.properties.hibernate.validator.apply_to_ddl=false",
        "spring.sql.init.mode=never",
        "APE_REMEMBER_ME_KEY=synthetic-agency-test-key"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import(AgencyLaminationTariffTest.IsolatedMySql.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AgencyLaminationTariffTest {
    private static final Prices OLD = new Prices(40, 35, 29, 22, 18, 13, 9);
    private static final Prices UPDATED = new Prices(61, 43, 34, 30, 25, 16, 11);
    private static final Prices OTHER = new Prices(71, 72, 73, 74, 75, 76, 77);
    private static final Prices STANDARD = new Prices(14, 15, 16, 17, 18, 19, 20);
    private static final String HTTP_FIXTURE_PASSWORD = "agency-loopback-test-only";
    private static final String COLUMNS = """
            circulation_up_to1, circulation_up_to10, circulation_up_to25, circulation_up_to50,
            circulation_up_to100, circulation_up_to250, circulation_up_to500
            """;

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource dataSource;
    @Autowired ObjectMapper json;
    @Autowired PlatformTransactionManager transactions;
    @Autowired EntityManager entityManager;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder passwords;
    @Autowired(required = false) PaperWriteMySqlFixture mysqlFixture;
    @LocalServerPort int port;
    private String adminPasswordHash;

    @TestConfiguration(proxyBeanMethods = false)
    @ConditionalOnProperty(name = "ape.test.agency.mysql", havingValue = "true")
    static class IsolatedMySql {
        @Bean
        PaperWriteMySqlFixture agencyMySqlFixture() throws Exception {
            return new PaperWriteMySqlFixture();
        }

        @Bean
        DataSource agencyMySqlDataSource(PaperWriteMySqlFixture fixture) {
            return fixture.dataSource();
        }
    }

    @BeforeAll
    void verifyActualJdbcConnection() throws Exception {
        try (var connection = dataSource.getConnection()) {
            var database = connection.getMetaData();
            if (mysqlFixture == null) {
                assertThat(database.getDatabaseProductName()).isEqualTo("H2");
                assertThat(database.getURL()).isEqualTo("jdbc:h2:mem:ape_agency_tariff");
            } else {
                assertThat(database.getDatabaseProductName()).isEqualTo("MySQL");
                assertThat(connection.getCatalog()).isEqualTo(PaperWriteMySqlFixture.SCHEMA);
                assertThat(database.getURL()).startsWith("jdbc:mysql://127.0.0.1:");
            }
            System.out.printf("Agency tariff tests verified isolated JDBC database: %s %s%n",
                    database.getDatabaseProductName(), database.getDatabaseProductVersion());
        }
        adminPasswordHash = passwords.encode(HTTP_FIXTURE_PASSWORD);
    }

    @BeforeEach
    void fixtures() {
        for (String table : List.of("price_of_lamination_agency", "price_of_lamination", "paper_prices",
                "price_of_printing", "users")) {
            jdbc.update("delete from " + table);
        }
        jdbc.update("""
                insert into users (id,name,password,roles) values
                    (1,'admin-a',?,'ROLE_ADMIN'), (2,'admin-b','synthetic-hash','ROLE_ADMIN'),
                    (3,'user','synthetic-hash','ROLE_USER'), (4,'super','synthetic-hash','ROLE_SUPER_ADMIN')
                """, adminPasswordHash);
        seedFilm("price_of_lamination_agency", 11, "Матовая рулонная", 125, OLD);
        seedFilm("price_of_lamination_agency", 12, "Глянцевая рулонная", 32, OTHER);
        seedFilm("price_of_lamination", 11, "Матовая рулонная", 125, STANDARD);
        jdbc.update("insert into paper_prices (id,name,density,format,price,price_agency) values (8,'Мелованная',300,'SRA3',20,18)");
        jdbc.update("""
                insert into price_of_printing (id,chroma,circulation_up_to1,circulation_up_to5,
                    circulation_up_to10,circulation_up_to20,circulation_up_to30,circulation_up_to50,
                    circulation_up_to100,circulation_up_to200,circulation_up_to300,circulation_up_to500,circulation_up_to1000)
                values (1,'4+0',1,1,1,1,1,1,1,1,1,1,1),(2,'1+0',1,1,1,1,1,1,1,1,1,1,1)
                """);
    }

    @Test
    void updatesAllRangesAndKeepsMetadataOtherRowsAndStandardTable() throws Exception {
        var result = submit(1, request(OLD, UPDATED)).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(11)).andExpect(jsonPath("$.name").value("Матовая рулонная"))
                .andExpect(jsonPath("$.microns").value(125)).andReturn();
        assertThat(json.treeToValue(json.readTree(result.getResponse().getContentAsByteArray()).get("prices"), Prices.class))
                .isEqualTo(UPDATED);
        assertTables(UPDATED);
        assertThat(jdbc.queryForObject("select name from price_of_lamination_agency where id=11", String.class))
                .isEqualTo("Матовая рулонная");
        assertThat(jdbc.queryForObject("select microns from price_of_lamination_agency where id=11", Integer.class))
                .isEqualTo(125);
        submit(1, request(UPDATED, UPDATED)).andExpect(status().isOk());
        assertTables(UPDATED);
    }

    @Test
    void invalidIdIsRejectedAndMissingRowIsNeverInserted() throws Exception {
        for (String id : List.of("0", "-1", "abc", "2147483648")) {
            mvc.perform(edit(id, request(OLD, UPDATED)).with(account(1)).with(csrf().asHeader()))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_AGENCY_LAMINATION_REQUEST"));
            assertTables(OLD);
        }
        mvc.perform(edit("99", request(OLD, UPDATED)).with(account(1)).with(csrf().asHeader()))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("AGENCY_LAMINATION_NOT_FOUND"));
        assertTables(OLD);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"application/json", "*/*", "application/*", "application/json, application/problem+json",
            "text/plain;q=1, application/json;q=0.25",
            "application/problem+json;q=1, application/json;q=0.25",
            "application/*;q=0, application/json;q=0.5",
            "*/*;q=0, application/json;q=0.5"})
    void realHttpSuccessAlwaysReturnsJson(String accept) throws Exception {
        var session = adminHttpSession();
        assertHttpSaved(session, accept);
    }

    @ParameterizedTest
    @ValueSource(strings = {"text/plain", "text/html", "application/xml", "application/problem+json",
            "text/html;q=0.9, application/problem+json;q=0.8",
            "application/json;q=0", "application/json;q=0, */*;q=1",
            "application/json;q=0, application/*;q=0.9", "application/*;q=0, */*;q=1", "*/*;q=0"})
    void realHttpIncompatibleAcceptCannotWriteOrInvalidateOriginal(String accept) throws Exception {
        var session = adminHttpSession();
        var failure = realEdit(session, PATH + "/11", accept, request(OLD, UPDATED));
        assertThat(failure.statusCode()).isEqualTo(406);
        assertTables(OLD);
        assertHttpSaved(session, "application/json");
    }

    @Test
    void realHttpAcceptsOnlyCanonicalDecodedIdentifiers() throws Exception {
        var session = adminHttpSession();
        String body = request(OLD, UPDATED);
        for (String id : List.of("2147483648", "0", "-11", "+11", "011", "0xB", "1%201",
                "%2011", "11%20", "11.00", "1e1", "abc", "9".repeat(80), "%D9%A1%D9%A1")) {
            var failure = realEdit(session, PATH + "/" + id, "application/json, application/problem+json", body);
            assertThat(failure.statusCode()).as("ID %s", id).isEqualTo(400);
            assertProblem(failure, "INVALID_AGENCY_LAMINATION_REQUEST");
            assertTables(OLD);
        }
        for (String id : List.of("1", "99", "2147483647")) {
            var failure = realEdit(session, PATH + "/" + id, "application/json, application/problem+json", body);
            assertThat(failure.statusCode()).as("ID %s", id).isEqualTo(404);
            assertProblem(failure, "AGENCY_LAMINATION_NOT_FOUND");
            assertTables(OLD);
        }
        assertHttpSaved(session, "application/json");
    }

    @Test
    void realHttpNegotiatesProblemDetailAndReturnsCurrentPricesOnConflict() throws Exception {
        var session = adminHttpSession();
        String stale = request(OTHER, UPDATED);
        var conflict = realEdit(session, PATH + "/11", "application/json, application/problem+json", stale);
        assertThat(conflict.statusCode()).isEqualTo(409);
        assertProblem(conflict, "AGENCY_LAMINATION_CONFLICT");
        assertThat(json.treeToValue(json.readTree(conflict.body()).at("/current/prices"), Prices.class)).isEqualTo(OLD);
        assertTables(OLD);

        var jsonOnly = realEdit(session, PATH + "/11", "application/json", stale);
        assertThat(jsonOnly.statusCode()).isEqualTo(409);
        assertThat(contentType(jsonOnly)).isEqualTo(MediaType.APPLICATION_JSON_VALUE);
        assertThat(json.readTree(jsonOnly.body()).path("code").asText()).isEqualTo("AGENCY_LAMINATION_CONFLICT");
        assertTables(OLD);
    }

    @Test
    void realHttpFailuresOutsideControllerKeepTheirExistingContract() throws Exception {
        var session = adminHttpSession();
        String body = request(OLD, UPDATED);
        for (String path : List.of(PATH, PATH + "/11/")) {
            var refusal = realEdit(session, path, "application/json", body);
            assertThat(refusal.statusCode()).as("Path %s", path).isEqualTo(403);
            assertTables(OLD);
        }
        var unsupported = send(session.client(), http(PATH + "/11")
                .header("Accept", "application/json").header("Content-Type", "text/plain")
                .header(session.header(), session.token()).PUT(HttpRequest.BodyPublishers.ofString(body)).build());
        assertThat(unsupported.statusCode()).isEqualTo(415);
        assertTables(OLD);
        var accountChanged = send(session.client(), http(PATH + "/11")
                .header("Accept", "application/json").header("Content-Type", "application/json")
                .header(session.header(), session.token()).header("X-APE-Expected-Account", "2")
                .PUT(HttpRequest.BodyPublishers.ofString(body)).build());
        assertThat(accountChanged.statusCode()).isEqualTo(403);
        assertThat(accountChanged.headers().firstValue("X-APE-Request-Error")).contains("account-changed");
        assertThat(accountChanged.body()).isEmpty();
        assertTables(OLD);
    }

    @Test
    void realHttpCommitFailureReturnsProblemDetailAndRollsBackPrices() throws Exception {
        // Simulate historical metadata that fails JPA validation when Hibernate flushes at commit.
        jdbc.update("update price_of_lamination_agency set name='' where id=11");
        var session = adminHttpSession();
        var failure = realEdit(session, PATH + "/11", "application/json, application/problem+json", request(OLD, UPDATED));
        assertThat(failure.statusCode()).isEqualTo(500);
        assertProblem(failure, "AGENCY_LAMINATION_WRITE_FAILED");
        assertTables(OLD);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "3.0", "3.5", "\"3\"", "null", "2147483648", "-2147483649",
            "true", "{}", "[]"})
    void malformedNewPriceRejectsEntireUpdate(String invalid) throws Exception {
        rejected(request(OLD, UPDATED).replace("\"from25\":34", "\"from25\":" + invalid));
    }

    @Test
    void rejectsMissingFieldsDuplicateKeysExtraPropertiesAndTrailingJson() throws Exception {
        String valid = request(OLD, UPDATED);
        for (String invalid : List.of(
                valid.replace(",\"from25\":34", ""), valid.replace(",\"from10\":35", ""),
                "{\"updated\":" + json.writeValueAsString(UPDATED) + "}",
                valid.replace("\"original\":{", "\"original\":null,\"extra\":{"),
                valid.replace("\"original\":{", "\"original\":{\"id\":12,"),
                valid.replace("\"updated\":{", "\"updated\":{\"microns\":32,"),
                valid.replace("\"updated\":{", "\"updated\":{\"name\":\"other\","),
                valid.replace("\"updated\":{", "\"id\":12,\"updated\":{"),
                valid.replace("\"from25\":34", "\"from25\":34,\"from25\":35"),
                valid.replace("\"from10\":35", "\"from10\":\"35\""), valid + " {}", "null", "[]")) {
            rejected(invalid);
        }
    }

    @Test
    void acceptsBoundariesAndCanReplaceHistoricalNonpositiveOriginalValues() throws Exception {
        jdbc.update("update price_of_lamination_agency set circulation_up_to1=0, circulation_up_to10=? where id=11",
                Integer.MIN_VALUE);
        var historical = new Prices(0, Integer.MIN_VALUE, 29, 22, 18, 13, 9);
        var bounds = new Prices(1, Integer.MAX_VALUE, 1, 2, 1, 2, 1);
        submit(1, request(historical, bounds)).andExpect(status().isOk());
        assertTables(bounds);
    }

    @ParameterizedTest
    @ValueSource(strings = {"from1", "from10", "from25", "from50", "from100", "from250", "from500"})
    void anyStaleOriginalTierCausesConflict(String field) throws Exception {
        var body = json.readTree(request(OLD, UPDATED));
        ((ObjectNode) body.get("original")).put(field, -1);
        var result = submit(2, json.writeValueAsString(body)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AGENCY_LAMINATION_CONFLICT")).andReturn();
        var current = json.readTree(result.getResponse().getContentAsByteArray()).at("/current/prices");
        assertThat(json.treeToValue(current, Prices.class)).isEqualTo(OLD);
        assertTables(OLD);
    }

    @Test
    void requestsMustHaveAdminRoleAndValidCsrfBeforeAnyUpdate() throws Exception {
        String body = request(OLD, UPDATED);
        mvc.perform(edit("11", body).with(csrf().asHeader())).andExpect(status().isFound())
                .andExpect(redirectedUrl("http://localhost/login"));
        assertTables(OLD);
        for (int id : List.of(3, 4)) {
            mvc.perform(edit("11", body).with(account(id)).with(csrf().asHeader()))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
            assertTables(OLD);
        }
        mvc.perform(edit("11", body)).andExpect(status().isForbidden());
        assertTables(OLD);
        mvc.perform(edit("11", body).with(account(1))).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("INVALID_CSRF"))
                .andExpect(header().string("X-APE-Request-Error", "csrf"));
        assertTables(OLD);
        mvc.perform(edit("11", body).with(account(1)).with(csrf().asHeader().useInvalidToken()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("INVALID_CSRF"))
                .andExpect(header().string("X-APE-Request-Error", "csrf"));
        assertTables(OLD);
        mvc.perform(put("/api/prices/lamination/standard/11").contentType(MediaType.APPLICATION_JSON)
                        .content(body).with(account(1)).with(csrf().asHeader()))
                .andExpect(status().isForbidden());
        assertTables(OLD);
        submit(1, body).andExpect(status().isOk());
        assertTables(UPDATED);
    }

    @Test
    void conflictingWriterWaitsForCommitAndReturnsCommittedValues() throws Exception {
        var tx = new TransactionTemplate(transactions);
        var firstWritten = new CountDownLatch(1);
        var releaseFirst = new CountDownLatch(1);
        var secondStarted = new CountDownLatch(1);
        var holder = new AtomicLong();
        var waiter = new AtomicLong();
        String firstBody = request(OLD, UPDATED);
        String secondBody = request(OLD, OTHER);

        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> tx.executeWithoutResult(status -> {
                holder.set(connectionId());
                performInTransaction(1, firstBody, 200);
                entityManager.flush();
                firstWritten.countDown();
                awaitLatch(releaseFirst);
            }));
            awaitLatch(firstWritten);
            assertTables(OLD);
            var second = executor.submit(() -> tx.execute(status -> {
                waiter.set(connectionId());
                secondStarted.countDown();
                return performInTransaction(2, secondBody, 409);
            }));
            awaitLatch(secondStarted);
            assertThat(waiter.get()).isNotEqualTo(holder.get());
            await().atMost(2, TimeUnit.SECONDS).pollInterval(20, TimeUnit.MILLISECONDS)
                    .until(() -> isLockWait(holder.get(), waiter.get()));
            System.out.println("Agency tariff test observed a database lock wait between two transactions.");
            releaseFirst.countDown();
            first.get(10, TimeUnit.SECONDS);
            var conflict = json.readTree(second.get(10, TimeUnit.SECONDS));
            assertThat(conflict.get("code").asText()).isEqualTo("AGENCY_LAMINATION_CONFLICT");
            assertThat(json.treeToValue(conflict.at("/current/prices"), Prices.class)).isEqualTo(UPDATED);
            assertTables(UPDATED);
        } finally {
            releaseFirst.countDown();
            executor.shutdown();
            assertThat(executor.awaitTermination(15, TimeUnit.SECONDS)).isTrue();
        }

        submit(2, request(UPDATED, OTHER)).andExpect(status().isOk());
        assertTables(OTHER);
    }

    @Test
    void rollbackAfterFlushKeepsAllSevenPrices() throws Exception {
        String body = request(OLD, UPDATED);
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            performInTransaction(1, body, 200);
            entityManager.flush();
            assertTables(UPDATED);
            status.setRollbackOnly();
        });
        assertTables(OLD);
    }

    @Test
    void publicPricesAndNextCalculatorRequestsReadTheCommittedRatesAcrossAllTiers() throws Exception {
        assertRenderedFilmPrices(OLD);
        assertQuotes("AGENCY", OLD);
        assertQuotes("STANDARD", STANDARD);

        submit(1, request(OLD, UPDATED)).andExpect(status().isOk());
        assertRenderedFilmPrices(UPDATED);
        assertQuotes("AGENCY", UPDATED);
        assertQuotes("STANDARD", STANDARD);
        assertTables(UPDATED);
    }

    private void assertRenderedFilmPrices(Prices expected) throws Exception {
        String html = mvc.perform(get("/prices")).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString(StandardCharsets.UTF_8);
        var cells = values(expected).stream().map(price -> "<td>" + price + "</td>").toList();
        assertThat(html).containsPattern("<td>Матовая рулонная</td>\\s*<td><b>125</b></td>\\s*"
                + String.join("\\s*", cells));
    }

    private void assertQuotes(String type, Prices expected) throws Exception {
        var tiers = List.of(1, 10, 25, 50, 100, 250, 500);
        for (int index = 0; index < tiers.size(); index++) {
            int quantity = tiers.get(index);
            var body = """
                    {
                      "productMm":{"width":"250","height":"400"},
                      "quantity":%d,
                      "paper":{"positionKey":"paper_prices:8","expectedDensityGsm":300},
                      "chroma":"0+0",
                      "lamination":{"kind":"ORDINARY","surface":"MATTE","thicknessMicrons":125},
                      "operations":{},"priceList":"%s","mode":"STANDARD","priceBasis":"PRODUCTION"
                    }
                    """.formatted(quantity, type);
            var result = mvc.perform(post("/api/calculator/v2/calculate").contentType(MediaType.APPLICATION_JSON)
                            .content(body).with(csrf().asHeader()))
                    .andExpect(status().isOk()).andReturn();
            var production = json.readTree(result.getResponse().getContentAsByteArray()).get("production");
            var price = production.get("price");
            assertThat(price.path("status").asText()).as("%s, quantity %s: %s", type, quantity, production)
                    .isEqualTo("AVAILABLE");
            assertThat(production.at("/layout/requiredSheets").asInt()).isEqualTo(quantity);
            var details = price.get("details");
            assertThat(details.get("laminationMinimumSheets").asInt()).isEqualTo(quantity);
            assertThat(new BigDecimal(details.get("laminationRubles").asText()))
                    .isEqualByComparingTo(BigDecimal.valueOf((long) values(expected).get(index) * quantity));
        }
    }

    private long connectionId() {
        return jdbc.queryForObject(mysqlFixture == null ? "select session_id()" : "select connection_id()", Long.class);
    }

    private boolean isLockWait(long holder, long waiter) {
        String query = mysqlFixture == null ? """
                select count(*) from information_schema.sessions where blocker_id=? and session_id=?
                """ : """
                select count(*) from performance_schema.data_lock_waits w
                join performance_schema.threads h on h.thread_id = w.blocking_thread_id
                join performance_schema.threads s on s.thread_id = w.requesting_thread_id
                where h.processlist_id=? and s.processlist_id=?
                """;
        return jdbc.queryForObject(query, Integer.class, holder, waiter) > 0;
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new AssertionError(error);
        }
    }

    private byte[] performInTransaction(int admin, String body, int expectedStatus) {
        try {
            return submit(admin, body).andExpect(status().is(expectedStatus))
                    .andReturn().getResponse().getContentAsByteArray();
        } catch (Exception error) {
            throw new AssertionError(error);
        }
    }

    private void rejected(String body) throws Exception {
        submit(1, body).andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("INVALID_AGENCY_LAMINATION_REQUEST"));
        assertTables(OLD);
    }

    private void assertHttpSaved(HttpSession session, String accept) throws Exception {
        var response = realEdit(session, PATH + "/11", accept, request(OLD, UPDATED));
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(contentType(response)).isEqualTo(MediaType.APPLICATION_JSON_VALUE);
        var row = json.readTree(response.body());
        assertThat(row.path("id").asInt()).isEqualTo(11);
        assertThat(json.treeToValue(row.path("prices"), Prices.class)).isEqualTo(UPDATED);
        assertTables(UPDATED);
    }

    private void assertProblem(HttpResponse<String> response, String code) throws Exception {
        assertThat(contentType(response)).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        JsonNode problem = json.readTree(response.body());
        assertThat(problem.path("status").asInt()).isEqualTo(response.statusCode());
        assertThat(problem.path("code").asText()).isEqualTo(code);
        assertThat(problem.has("trace")).isFalse();
    }

    private HttpSession adminHttpSession() throws Exception {
        var client = HttpClient.newBuilder().cookieHandler(new CookieManager())
                .version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).build();
        var anonymous = sessionContext(client);
        var form = "username=admin-a&password=" + URLEncoder.encode(HTTP_FIXTURE_PASSWORD, StandardCharsets.UTF_8)
                + "&_csrf=" + URLEncoder.encode(anonymous.path("csrfToken").asText(), StandardCharsets.UTF_8);
        var login = send(client, http("/login").header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)).build());
        assertThat(login.statusCode()).isEqualTo(302);
        var authenticated = sessionContext(client);
        assertThat(authenticated.path("accountId").asText()).isEqualTo("1");
        return new HttpSession(client, authenticated.path("csrfHeader").asText(), authenticated.path("csrfToken").asText());
    }

    private JsonNode sessionContext(HttpClient client) throws Exception {
        var response = send(client, http("/api/session-context").header("Accept", "application/json").GET().build());
        assertThat(response.statusCode()).isEqualTo(200);
        return json.readTree(response.body());
    }

    private HttpResponse<String> realEdit(HttpSession session, String path, String accept, String body) throws Exception {
        var builder = http(path).header("Content-Type", "application/json").header(session.header(), session.token());
        if (accept != null) {
            builder.header("Accept", accept);
        }
        return send(session.client(), builder.PUT(HttpRequest.BodyPublishers.ofString(body)).build());
    }

    private HttpRequest.Builder http(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(10));
    }

    private static HttpResponse<String> send(HttpClient client, HttpRequest request) throws Exception {
        return client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private static String contentType(HttpResponse<String> response) {
        return response.headers().firstValue("Content-Type").orElseThrow();
    }

    private record HttpSession(HttpClient client, String header, String token) {
    }

    private ResultActions submit(int admin, String body) throws Exception {
        return mvc.perform(edit("11", body).with(account(admin)).with(csrf().asHeader()));
    }

    private RequestPostProcessor account(int id) {
        return user(new MyUserDetails(users.findById((long) id).orElseThrow()));
    }

    private static MockHttpServletRequestBuilder edit(String id, String body) {
        return put(PATH + "/" + id).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private String request(Prices original, Prices updated) throws Exception {
        return json.writeValueAsString(Map.of("original", original, "updated", updated));
    }

    private void seedFilm(String table, int id, String name, int microns, Prices prices) {
        jdbc.update("insert into " + table + " (id,name,microns," + COLUMNS + ") values (?,?,?,?,?,?,?,?,?,?)",
                id, name, microns, prices.from1(), prices.from10(), prices.from25(), prices.from50(), prices.from100(),
                prices.from250(), prices.from500());
    }

    private void assertTables(Prices agency) {
        assertThat(prices("price_of_lamination_agency", 11)).isEqualTo(agency);
        assertThat(prices("price_of_lamination_agency", 12)).isEqualTo(OTHER);
        assertThat(prices("price_of_lamination", 11)).isEqualTo(STANDARD);
        assertThat(jdbc.queryForObject("select count(*) from price_of_lamination_agency", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from price_of_lamination", Integer.class)).isEqualTo(1);
    }

    private Prices prices(String table, int id) {
        return jdbc.queryForObject("select " + COLUMNS + " from " + table + " where id=?",
                (result, number) -> new Prices(result.getInt(1), result.getInt(2), result.getInt(3), result.getInt(4),
                        result.getInt(5), result.getInt(6), result.getInt(7)), id);
    }

    private static List<Integer> values(Prices prices) {
        return List.of(prices.from1(), prices.from10(), prices.from25(), prices.from50(), prices.from100(),
                prices.from250(), prices.from500());
    }
}
