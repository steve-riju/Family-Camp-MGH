package com.family.camp.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import com.family.camp.common.ratelimit.RateLimiter;

import jakarta.persistence.EntityManager;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@EnabledIf("com.family.camp.FamilyCampBackendApplicationTests#databaseConfigured")
class PublicQuoteApiTest {

    @Autowired MockMvc mvc;
    @Autowired EntityManager em;
    @Autowired RateLimiter rateLimiter;

    @BeforeEach
    void resetLimiter() {
        rateLimiter.clear();
    }

    /** Opens registration for the test transaction: window started in the past, prices published. */
    private void openRegistration() {
        em.createNativeQuery("UPDATE camp_settings SET registration_opens_at = '2026-01-01 00:00:00'").executeUpdate();
        em.createNativeQuery("UPDATE pricing_version SET status = 'LOCKED', locked_at = UTC_TIMESTAMP(3)").executeUpdate();
        em.clear();
    }

    private void setPoolTotals(int total) {
        em.createNativeQuery("UPDATE inventory_pool SET total_quantity = " + total).executeUpdate();
        em.clear();
    }

    private ResultActions quote(String json) throws Exception {
        // public endpoint: no session, no CSRF token
        return mvc.perform(post("/api/v1/public/booking-quotes").contentType(MediaType.APPLICATION_JSON).content(json));
    }

    static String participant(String name, int age, String gender, String type, String dorm, String nights, String dates) {
        return "{\"fullName\":\"" + name + "\",\"age\":" + age + ",\"gender\":\"" + gender + "\",\"churchName\":\"MGH\","
                + "\"place\":\"Madurai\",\"attendanceDates\":" + dates
                + (type == null ? "" : ",\"accommodationType\":\"" + type + "\"")
                + (dorm == null ? "" : ",\"matDormitory\":\"" + dorm + "\"")
                + (nights == null ? "" : ",\"accommodationNights\":" + nights) + "}";
    }

    static String booking(String primary, String confirm, String... participants) {
        return "{\"primaryMobile\":\"" + primary + "\",\"confirmMobile\":\"" + confirm + "\",\"preferredLanguage\":\"ta\","
                + "\"participants\":[" + String.join(",", participants) + "]}";
    }

    static final String ALL_DATES = "[\"2027-01-15\",\"2027-01-16\",\"2027-01-17\"]";
    static final String BOTH_NIGHTS = "[\"2027-01-15\",\"2027-01-16\"]";

    @Test
    void publicCampAndPricingNeedNoLoginAndHideAmountsUntilPublished() throws Exception {
        mvc.perform(get("/api/v1/public/camp"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.registrationClosesAt").value("2027-01-15T23:59:00+05:30"))
            .andExpect(jsonPath("$.data.registrationOpen").value(false))
            .andExpect(jsonPath("$.data.registrationStatus").value("NOT_YET_OPEN"))
            .andExpect(jsonPath("$.data.holdMinutes").value(5))
            .andExpect(jsonPath("$.data.languages[1]").value("ta"));
        mvc.perform(get("/api/v1/public/pricing"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.published").value(false))
            .andExpect(jsonPath("$.data.adultRegistrationFee").doesNotExist());

        openRegistration();
        mvc.perform(get("/api/v1/public/camp")).andExpect(jsonPath("$.data.registrationStatus").value("OPEN"));
        mvc.perform(get("/api/v1/public/pricing"))
            .andExpect(jsonPath("$.data.published").value(true))
            .andExpect(jsonPath("$.data.bed.participantPerNight").value(15000))
            .andExpect(jsonPath("$.data.mat.participantPerNight").value(0));
    }

    @Test
    void availabilityIsYesNoPerNightTypeAndPoolWithoutCounts() throws Exception {
        setPoolTotals(0);
        mvc.perform(get("/api/v1/public/availability"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.length()").value(6))
            .andExpect(jsonPath("$.data[0].nightDate").value("2027-01-15"))
            .andExpect(jsonPath("$.data[0].available").value(false))
            .andExpect(jsonPath("$.data[0].total").doesNotExist());
        setPoolTotals(3);
        mvc.perform(get("/api/v1/public/availability")).andExpect(jsonPath("$.data[0].available").value(true));
    }

    @Test
    void quoteIsRejectedWhileRegistrationIsNotOpen() throws Exception {
        quote(booking("9876543210", "9876543210", participant("A", 30, "MALE", null, null, null, ALL_DATES)))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("REGISTRATION_CLOSED"));
    }

    @Test
    void quoteCalculatesServerSideTotals() throws Exception {
        openRegistration();
        setPoolTotals(10);
        quote(booking("+91 98765 43210", "09876543210",
                participant("Adult Bed", 30, "MALE", "BED", null, BOTH_NIGHTS, ALL_DATES),
                participant("Child Mat", 8, "MALE", "MAT", "FEMALE", "[\"2027-01-15\"]", "[\"2027-01-15\"]"),
                participant("Day Visitor", 13, "FEMALE", null, null, null, "[\"2027-01-17\"]")))
            .andExpect(status().isOk())
            // adult 200 + bed 2 x (300 - 150); child 100 + mat 1 x (100 - 100); teen 200
            .andExpect(jsonPath("$.data.registrationTotal").value(50000))
            .andExpect(jsonPath("$.data.accommodationGross").value(70000))
            .andExpect(jsonPath("$.data.accommodationSubsidy").value(40000))
            .andExpect(jsonPath("$.data.payableTotal").value(80000))
            .andExpect(jsonPath("$.data.grossTotal").value(120000))
            .andExpect(jsonPath("$.data.participants[0].participantPayable").value(50000))
            .andExpect(jsonPath("$.data.participants[0].lines.length()").value(3))
            .andExpect(jsonPath("$.data.participants[1].ageCategory").value("CHILD"))
            .andExpect(jsonPath("$.data.participants[1].participantPayable").value(10000))
            .andExpect(jsonPath("$.data.participants[2].ageCategory").value("ADULT"))
            .andExpect(jsonPath("$.data.availability.length()").value(3))
            .andExpect(jsonPath("$.data.allAvailable").value(true))
            .andExpect(jsonPath("$.data.inventoryAvailability").value("INDICATIVE_ONLY"));
    }

    @Test
    void quoteFlagsUnavailablePlacesWithoutDisclosingCounts() throws Exception {
        openRegistration();
        setPoolTotals(0);
        String body = quote(booking("9876543210", "9876543210",
                participant("Adult Bed", 30, "MALE", "BED", null, BOTH_NIGHTS, ALL_DATES)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.allAvailable").value(false))
            .andExpect(jsonPath("$.data.availability[0].available").value(false))
            .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("total").doesNotContain("held");
    }

    @Test
    void mobileMismatchHasItsOwnCode() throws Exception {
        openRegistration();
        quote(booking("9876543210", "9876543211", participant("A", 30, "MALE", null, null, null, ALL_DATES)))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("MOBILE_MISMATCH"))
            .andExpect(jsonPath("$.error.fieldErrors.confirmMobile").exists());
    }

    @Test
    void crossFieldRulesAreEnforcedByTheServer() throws Exception {
        openRegistration();
        quote(booking("+14155550123", "+14155550123",
                participant("Adult wrong dorm", 30, "MALE", "MAT", "FEMALE", BOTH_NIGHTS, ALL_DATES),
                participant("Nights without type", 30, "FEMALE", null, null, BOTH_NIGHTS, ALL_DATES),
                participant("Mat without dorm", 9, "FEMALE", "MAT", null, BOTH_NIGHTS, ALL_DATES),
                participant("Bad dates", 40, "MALE", "BED", null, "[\"2027-01-17\"]", "[\"2027-01-18\"]"),
                participant("Type without nights", 40, "MALE", "BED", null, "[]", ALL_DATES)))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
            .andExpect(jsonPath("$.error.fieldErrors.primaryMobile").exists())
            .andExpect(jsonPath("$.error.fieldErrors['participants[0].matDormitory']").exists())
            .andExpect(jsonPath("$.error.fieldErrors['participants[1].accommodationNights']").exists())
            .andExpect(jsonPath("$.error.fieldErrors['participants[2].matDormitory']").exists())
            .andExpect(jsonPath("$.error.fieldErrors['participants[3].attendanceDates']").exists())
            .andExpect(jsonPath("$.error.fieldErrors['participants[3].accommodationNights']").exists())
            .andExpect(jsonPath("$.error.fieldErrors['participants[4].accommodationNights']").exists());
    }

    @Test
    void boundsAndRequiredFieldsUseBeanValidation() throws Exception {
        openRegistration();
        quote("{\"primaryMobile\":\"9876543210\",\"confirmMobile\":\"9876543210\",\"participants\":[{\"fullName\":\"\",\"age\":121,"
                + "\"gender\":\"MALE\",\"churchName\":\"x\",\"place\":\"y\",\"attendanceDates\":[]}]}")
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors['participants[0].fullName']").exists())
            .andExpect(jsonPath("$.error.fieldErrors['participants[0].age']").exists())
            .andExpect(jsonPath("$.error.fieldErrors['participants[0].attendanceDates']").exists());
        quote("{\"primaryMobile\":\"9876543210\",\"confirmMobile\":\"9876543210\",\"participants\":[]}")
            .andExpect(jsonPath("$.error.fieldErrors.participants").exists());
    }

    /** QA D-05: a decimal age must be rejected, never silently truncated (12.5 would otherwise be priced as a child). */
    @Test
    void decimalAgeIsRejectedNotTruncated() throws Exception {
        openRegistration();
        String adult = participant("Asha", 30, "FEMALE", null, null, null, ALL_DATES);
        quote(booking("9876543210", "9876543210", adult.replace("\"age\":30", "\"age\":12.5")))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
            .andExpect(jsonPath("$.error.fieldErrors['participants[0].age']").value("Enter a valid value."));
        quote(booking("9876543210", "9876543210", adult)).andExpect(status().isOk());
    }

    @Test
    void childOnAMatMayChooseEitherDormitory() throws Exception {
        openRegistration();
        setPoolTotals(5);
        quote(booking("9876543210", "9876543210",
                participant("Boy in women's dorm", 12, "MALE", "MAT", "FEMALE", BOTH_NIGHTS, ALL_DATES)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.availability[0].pool").value("FEMALE"));
    }

    @Test
    void quotesAreRateLimitedPerClient() throws Exception {
        String body = booking("9876543210", "9876543210", participant("A", 30, "MALE", null, null, null, ALL_DATES));
        for (int i = 0; i < 30; i++) {
            quote(body); // registration closed -> 409, but still counted
        }
        quote(body)
            .andExpect(status().isTooManyRequests())
            .andExpect(jsonPath("$.error.code").value("RATE_LIMITED"));
    }
}
