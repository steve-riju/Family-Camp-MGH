package com.family.camp.payment;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.generator.EventType;
import org.hibernate.type.SqlTypes;

/**
 * Received webhook. Only signature-valid events take part in event-id de-duplication
 * (generated dedupe_event_id, not mapped). payload_sha256 is diagnostic only.
 */
@Entity
@Table(name = "payment_webhook_event")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PaymentWebhookEvent {

	public enum ProcessingStatus { RECEIVED, PROCESSED, IGNORED, FAILED, REJECTED }

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "provider_event_id", updatable = false)
	private String providerEventId;

	@Column(name = "signature_valid", nullable = false, updatable = false)
	private boolean signatureValid;

	@Column(name = "payload_sha256", nullable = false, updatable = false, columnDefinition = "char(64)")
	private String payloadSha256;

	@Column(name = "event_type")
	private String eventType;

	@Column(name = "provider_order_id")
	private String providerOrderId;

	@Column(name = "provider_payment_id")
	private String providerPaymentId;

	@JdbcTypeCode(SqlTypes.JSON)
	@Column(name = "payload")
	private String payload;

	@Enumerated(EnumType.STRING)
	@Column(name = "processing_status", nullable = false)
	private ProcessingStatus processingStatus;

	@Column(name = "attempts", nullable = false)
	private short attempts;

	@Column(name = "last_error")
	private String lastError;

	@Generated(event = EventType.INSERT)
	@Column(name = "received_at", insertable = false, updatable = false)
	private Instant receivedAt;

	@Column(name = "processed_at")
	private Instant processedAt;

	/** A signature-valid event: payload kept for diagnostics/retry. */
	public static PaymentWebhookEvent received(String providerEventId, String payloadSha256, String eventType,
			String providerOrderId, String providerPaymentId, String payload) {
		PaymentWebhookEvent e = new PaymentWebhookEvent();
		e.providerEventId = providerEventId;
		e.signatureValid = true;
		e.payloadSha256 = payloadSha256;
		e.eventType = eventType;
		e.providerOrderId = providerOrderId;
		e.providerPaymentId = providerPaymentId;
		e.payload = payload;
		e.processingStatus = ProcessingStatus.RECEIVED;
		return e;
	}

	/** Invalid signature: nothing from the body is trusted or stored (ck_webhook_rejected). */
	public static PaymentWebhookEvent rejected(String providerEventId, String payloadSha256) {
		PaymentWebhookEvent e = new PaymentWebhookEvent();
		e.providerEventId = providerEventId == null || providerEventId.length() > 64 ? null : providerEventId;
		e.signatureValid = false;
		e.payloadSha256 = payloadSha256;
		e.processingStatus = ProcessingStatus.REJECTED;
		return e;
	}

	public boolean isDone() {
		return processingStatus == ProcessingStatus.PROCESSED || processingStatus == ProcessingStatus.IGNORED;
	}

	public void finish(ProcessingStatus result, String error, Instant now) {
		this.attempts++;
		this.processingStatus = result;
		this.lastError = error == null || error.length() <= 500 ? error : error.substring(0, 500);
		this.processedAt = result == ProcessingStatus.FAILED ? null : now;
	}
}
