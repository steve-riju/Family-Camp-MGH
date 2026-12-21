package com.family.camp.common;

import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.family.camp.config.AppProperties;
import com.family.camp.security.SecurityConfig;

/**
 * Verifies the API foundation through the real MVC + Spring Security filter chain:
 * response envelope, request IDs, validation, exception mapping, deny-by-default and CORS.
 */
@WebMvcTest(controllers = FoundationTestController.class)
@Import(SecurityConfig.class)
@EnableConfigurationProperties(AppProperties.class)
@TestPropertySource(properties = "app.cors.allowed-origins=http://localhost:4200")
class ApiFoundationTest {

    private static final String BASE = "/api/v1/public/foundation-test";

    @Autowired
    MockMvc mvc;

    @Test
    void validRequestReturnsSuccessEnvelopeWithRequestId() throws Exception {
        mvc.perform(post(BASE + "/echo").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Asha\",\"age\":12}"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Request-Id", startsWith("req_")))
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.name").value("Asha"))
                .andExpect(jsonPath("$.data.age").value(12))
                .andExpect(jsonPath("$.error").doesNotExist())
                .andExpect(jsonPath("$.meta.requestId", startsWith("req_")));
    }

    @Test
    void invalidBodyReturnsValidationErrorWithFieldErrors() throws Exception {
        mvc.perform(post(BASE + "/echo").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\" \",\"age\":-1}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.data").doesNotExist())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.fieldErrors.name").value("Name is required."))
                .andExpect(jsonPath("$.error.fieldErrors.age").value("Age must be zero or greater."))
                .andExpect(jsonPath("$.meta.requestId", startsWith("req_")));
    }

    @Test
    void malformedJsonReturnsValidationErrorWithoutParserDetails() throws Exception {
        mvc.perform(post(BASE + "/echo").contentType(MediaType.APPLICATION_JSON).content("{\"name\":"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.message").value("The request body is missing or malformed."));
    }

    @Test
    void businessExceptionMapsToItsStatusAndCode() throws Exception {
        mvc.perform(get(BASE + "/business-error"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("REGISTRATION_CLOSED"));
    }

    @Test
    void unexpectedExceptionReturnsGenericErrorAndLeaksNothing() throws Exception {
        mvc.perform(get(BASE + "/unexpected-error"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.error.message").value("An unexpected error occurred."))
                .andExpect(content().string(not(containsString("hunter2"))))
                .andExpect(content().string(not(containsString("IllegalStateException"))));
    }

    @Test
    void unsupportedMethodReturns405Envelope() throws Exception {
        mvc.perform(put(BASE + "/echo").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.error.code").value("METHOD_NOT_ALLOWED"));
    }

    @Test
    void adminApiIsDeniedByDefaultWithJson401() throws Exception {
        mvc.perform(get("/api/v1/admin/bookings"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("X-Request-Id", startsWith("req_")))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("ADMIN_UNAUTHENTICATED"));
    }

    @Test
    void adminPostWithoutAuthIsRejected() throws Exception {
        mvc.perform(post("/api/v1/admin/bookings").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().is4xxClientError())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void corsPreflightAllowsConfiguredOrigin() throws Exception {
        mvc.perform(options(BASE + "/echo")
                        .header("Origin", "http://localhost:4200")
                        .header("Access-Control-Request-Method", "POST"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:4200"));
    }

    @Test
    void corsPreflightRejectsUnknownOrigin() throws Exception {
        mvc.perform(options(BASE + "/echo")
                        .header("Origin", "https://evil.example")
                        .header("Access-Control-Request-Method", "POST"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }
}
