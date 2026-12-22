package com.frilanceos.backend.finance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.frilanceos.backend.auth.WorkMode;
import com.frilanceos.backend.auth.dto.AuthResponse;
import com.frilanceos.backend.auth.dto.RegisterRequest;
import com.frilanceos.backend.common.mail.OutgoingMail;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Payment reminders end to end: payment details in settings, the client's
 * invoices in their cabinet, the «Нагадати клієнту» mail with its once-a-day
 * limit, and the owner's morning mail.
 */
@Testcontainers
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class PaymentReminderIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("app.public-url", () -> "https://app.example.test/");
    }

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private PaymentReminderJob paymentReminderJob;

    @MockBean
    private OutgoingMail outgoingMail;

    @BeforeEach
    void useJdkHttpClient() {
        restTemplate.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
    }

    @Test
    @SuppressWarnings("unchecked")
    void invoicesShowInTheCabinetAndRemindersGoOutOnceADay() {
        String ownerEmail = "pay-" + UUID.randomUUID() + "@example.com";
        AuthResponse auth = restTemplate.postForObject(url("/api/v1/auth/register"),
                new RegisterRequest(ownerEmail, "password123", "Фрілансерка", WorkMode.FREELANCER),
                AuthResponse.class);
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(auth.accessToken());
        LocalDate today = LocalDate.now();

        // Payment details in settings.
        Map<String, Object> settings = exchange(headers, HttpMethod.PUT, "/api/v1/settings/payments",
                Map.of("paymentDetails", "  IBAN UA00 0000 0000\nФОП Тестова  ", "reminderEmails", true)).getBody();
        assertThat(settings).containsEntry("paymentDetails", "IBAN UA00 0000 0000\nФОП Тестова")
                .containsEntry("reminderEmails", true);
        // The invoice PDF says who it is from: with no agency name set, the owner's own name.
        assertThat((String) settings.get("issuerName")).isNotBlank();

        String clientId = (String) post(headers, "/api/v1/clients", Map.of(
                "name", "Кав'ярня", "status", "ACTIVE", "contactName", "Олена",
                "contactPhone", "+380000000000", "contactEmail", "cafe@example.com")).get("id");
        String otherClientId = (String) post(headers, "/api/v1/clients", Map.of(
                "name", "Інший", "status", "ACTIVE", "contactName", "Іван",
                "contactPhone", "+380000000001", "contactEmail", "other@example.com")).get("id");

        String overdueId = entry(headers, "INCOME", clientId, "Ведення Instagram, грудень", today.minusDays(10),
                today.minusDays(1), "PENDING", "INV-7");
        String paidId = entry(headers, "INCOME", clientId, "Зйомка", today, null, "PAID", null);
        entry(headers, "EXPENSE", clientId, "Реклама Meta", today, null, "PAID", null);
        String otherId = entry(headers, "INCOME", otherClientId, "Таргет", today.minusDays(3), today.minusDays(1),
                "PENDING", null);

        // The cabinet shows only this client's invoices, overdue first, with the payment details.
        String token = (String) post(headers, "/api/v1/clients/" + clientId + "/portal-people", Map.of("role", "OWNER", "canApprove", true, "seeAds", true, "seePayments", true, "canRequest", true)).get("token");
        Map<String, Object> cabinet = restTemplate.getForObject(url("/api/v1/portal/" + token), Map.class);
        assertThat(cabinet).containsEntry("financeEnabled", true)
                .containsEntry("paymentDetails", "IBAN UA00 0000 0000\nФОП Тестова");
        List<Map<String, Object>> invoices = (List<Map<String, Object>>) cabinet.get("invoices");
        assertThat(invoices).extracting(invoice -> invoice.get("id")).containsExactly(overdueId, paidId);
        assertThat(invoices.get(0)).containsEntry("status", "OVERDUE").containsEntry("invoiceNumber", "INV-7")
                .doesNotContainKey("description");
        assertThat(invoices.get(1)).containsEntry("status", "PAID");

        // «Нагадати клієнту» e-mails the client's contact, with the details and the cabinet link.
        ResponseEntity<Map> reminded = exchange(headers, HttpMethod.POST,
                "/api/v1/finance/entries/" + overdueId + "/remind-client", null);
        assertThat(reminded.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(reminded.getBody()).containsEntry("sentTo", "cafe@example.com");
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(outgoingMail).send(eq("cafe@example.com"), eq("Нагадування про оплату: Ведення Instagram, грудень"),
                body.capture());
        assertThat(body.getValue()).contains("Добрий день, Олена!", "термін оплати рахунку вже минув", "№ INV-7",
                "IBAN UA00 0000 0000", "https://app.example.test/portal/" + token);

        // A second press the same day is refused, and the register shows when it went.
        ResponseEntity<Map> again = exchange(headers, HttpMethod.POST,
                "/api/v1/finance/entries/" + overdueId + "/remind-client", null);
        assertThat(again.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(again.getBody()).containsEntry("code", "REMINDED_RECENTLY");

        // Another client's invoice goes to that client; a paid invoice is refused with a reason.
        assertThat(exchange(headers, HttpMethod.POST, "/api/v1/finance/entries/" + otherId + "/remind-client", null)
                .getBody()).containsEntry("sentTo", "other@example.com");
        assertThat(exchange(headers, HttpMethod.POST, "/api/v1/finance/entries/" + paidId + "/remind-client", null)
                .getBody()).containsEntry("code", "NOT_REMINDABLE");

        // The owner's morning mail lists both overdue invoices.
        clearInvocations(outgoingMail);
        paymentReminderJob.sendFor(today);
        ArgumentCaptor<String> morning = ArgumentCaptor.forClass(String.class);
        verify(outgoingMail).send(eq(ownerEmail), eq("Прострочені оплати клієнтів: 2 рахунки"), morning.capture());
        assertThat(morning.getValue()).contains("Кав'ярня: Ведення Instagram, грудень", "Інший: Таргет",
                "https://app.example.test/finance");

        // Switched off in settings: no morning mail.
        exchange(headers, HttpMethod.PUT, "/api/v1/settings/payments",
                Map.of("paymentDetails", "IBAN", "reminderEmails", false));
        clearInvocations(outgoingMail);
        paymentReminderJob.sendFor(today);
        verify(outgoingMail, never()).send(eq(ownerEmail), anyString(), anyString());

        // Finance section off: the cabinet shows no invoices and no details.
        exchange(headers, HttpMethod.PUT, "/api/v1/settings/sections", Map.of("disabled", List.of("FINANCE")));
        Map<String, Object> hidden = restTemplate.getForObject(url("/api/v1/portal/" + token), Map.class);
        assertThat(hidden).containsEntry("financeEnabled", false).containsEntry("paymentDetails", null);
        assertThat((List<?>) hidden.get("invoices")).isEmpty();
    }

    @Test
    void reminderDaysAreTodayYesterdayAndEveryWeekAfter() {
        LocalDate today = LocalDate.of(2026, 12, 18);
        assertThat(PaymentReminderJob.reminderDueDates(today))
                .startsWith(today, today.minusDays(1), today.minusDays(7), today.minusDays(14))
                .hasSize(2 + PaymentReminderJob.WEEKS_TO_REPEAT)
                .doesNotContain(today.minusDays(2), today.minusDays(8));
    }

    private String entry(HttpHeaders headers, String type, String clientId, String title, LocalDate date,
                         LocalDate due, String status, String number) {
        Map<String, Object> body = new HashMap<>();
        body.put("type", type);
        body.put("amount", 12500);
        body.put("entryDate", date.toString());
        body.put("title", title);
        body.put("clientId", clientId);
        body.put("paymentStatus", status);
        body.put("paymentMethod", "INVOICE");
        if (due != null) {
            body.put("dueDate", due.toString());
        }
        if (number != null) {
            body.put("invoiceNumber", number);
        }
        return (String) post(headers, "/api/v1/finance/entries", body).get("id");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> post(HttpHeaders headers, String path, Map<String, Object> body) {
        ResponseEntity<Map> response = exchange(headers, HttpMethod.POST, path, body);
        assertThat(response.getStatusCode().is2xxSuccessful()).as(path + " " + response.getBody()).isTrue();
        return response.getBody();
    }

    private ResponseEntity<Map> exchange(HttpHeaders headers, HttpMethod method, String path, Object body) {
        return restTemplate.exchange(url(path), method, new HttpEntity<>(body, headers), Map.class);
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }
}
