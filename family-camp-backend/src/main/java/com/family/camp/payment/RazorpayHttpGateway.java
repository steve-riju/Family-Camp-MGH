package com.family.camp.payment;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.family.camp.config.AppProperties;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Razorpay REST client using HTTP Basic auth (key id : key secret). Logs status codes only, never bodies. */
@Component
public class RazorpayHttpGateway implements RazorpayGateway {

    private static final Logger log = LoggerFactory.getLogger(RazorpayHttpGateway.class);

    private final AppProperties.Razorpay config;
    private final ObjectMapper json;
    private final HttpClient http;

    public RazorpayHttpGateway(AppProperties props, ObjectMapper json) {
        this.config = props.razorpay();
        this.json = json;
        this.http = HttpClient.newBuilder().connectTimeout(config.timeout()).build();
    }

    @Override
    public String createOrder(long amountPaise, String currency, String receipt, Map<String, String> notes) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("amount", amountPaise);
        body.put("currency", currency);
        body.put("receipt", receipt);
        body.put("notes", notes);
        JsonNode order = call("POST", "/orders", json.writeValueAsString(body));
        return requireText(order, "id");
    }

    @Override
    public ProviderPayment fetchPayment(String paymentId) {
        return toPayment(call("GET", "/payments/" + encode(paymentId), null));
    }

    @Override
    public List<ProviderPayment> fetchOrderPayments(String orderId) {
        List<ProviderPayment> result = new ArrayList<>();
        for (JsonNode item : call("GET", "/orders/" + encode(orderId) + "/payments", null).path("items")) {
            result.add(toPayment(item));
        }
        return result;
    }

    static ProviderPayment toPayment(JsonNode p) {
        return new ProviderPayment(text(p, "id"), text(p, "order_id"), text(p, "status"), p.path("amount").asLong(),
                text(p, "currency"), text(p, "method"), text(p, "error_code"), text(p, "error_description"));
    }

    private JsonNode call(String method, String path, String body) {
        if (!config.configured()) {
            throw new PaymentProviderException("Razorpay keys are not configured", null);
        }
        String auth = Base64.getEncoder().encodeToString(
                (config.keyId() + ":" + config.keySecret()).getBytes(StandardCharsets.UTF_8));
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(config.baseUrl() + path))
                .timeout(config.timeout())
                .header("Authorization", "Basic " + auth)
                .header("Accept", "application/json");
        if (body == null) {
            request.GET();
        } else {
            request.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        }
        try {
            HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                log.warn("Razorpay {} {} returned HTTP {}", method, path.replaceAll("/[^/]+_[A-Za-z0-9]+", "/{id}"),
                        response.statusCode());
                throw new PaymentProviderException("Razorpay HTTP " + response.statusCode(), null);
            }
            return json.readTree(response.body());
        } catch (PaymentProviderException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PaymentProviderException("Razorpay call interrupted", e);
        } catch (Exception e) {
            log.warn("Razorpay {} call failed: {}", method, e.getClass().getSimpleName());
            throw new PaymentProviderException("Razorpay call failed", e);
        }
    }

    private static String requireText(JsonNode node, String field) {
        String value = text(node, field);
        if (value == null || value.isBlank()) {
            throw new PaymentProviderException("Razorpay response has no " + field, null);
        }
        return value;
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.path(field);
        return v.isNull() || v.isMissingNode() ? null : v.asString();
    }

    private static String encode(String id) {
        return URLEncoder.encode(id, StandardCharsets.UTF_8);
    }
}
