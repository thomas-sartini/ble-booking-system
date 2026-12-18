package ch.hslu.blebooking.backend.invoice.internal;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Maps the table invoice. Other modules refer to it only by its id.
 */
@Entity
@Table(name = "invoice")
public class Invoice {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;
	@Column(name = "invoice_number")
	private String invoiceNumber;
	@Column(name = "booking_id")
	private Long bookingId;
	@Column(name = "user_id")
	private Long userId;
	@Column(name = "final_price", precision = 10, scale = 2)
	private BigDecimal finalPrice;
	@Column(name = "pdf_file_path")
	private String pdfFilePath;
	@Column(name = "status")
	private String status;
	@Column(name = "created_at", insertable = false, updatable = false)
	private Instant createdAt;
	@Column(name = "type")
	private String type;
	@Column(name = "qr_reference")
	private String qrReference;
	@Column(name = "due_date")
	private LocalDate dueDate;
	@Column(name = "paid_at")
	private Instant paidAt;
	@Column(name = "currency")
	private String currency;
	@JdbcTypeCode(SqlTypes.JSON)
	@Column(name = "calculation_json", columnDefinition = "jsonb")
	private String calculationJson;
	@Column(name = "pdf_data")
	private byte[] pdfData;
	@Column(name = "status_changed_at")
	private Instant statusChangedAt;
	@Column(name = "status_changed_by")
	private Long statusChangedBy;

	protected Invoice() {
		// for JPA
	}

	Invoice(String invoiceNumber, long bookingId, long userId, BigDecimal finalPrice, String calculationJson,
			String qrReference, LocalDate dueDate) {
		this.invoiceNumber = invoiceNumber;
		this.bookingId = bookingId;
		this.userId = userId;
		this.finalPrice = finalPrice;
		this.calculationJson = calculationJson;
		this.qrReference = qrReference;
		this.dueDate = dueDate;
		this.status = "DUE";
		this.type = "BOOKING";
		this.currency = "CHF";
	}

	void setPdfData(byte[] pdfData) {
		this.pdfData = pdfData.clone();
	}

	/** Replaces amount and calculation of a DUE invoice; number, reference and due date stay (late check-in). */
	void correct(BigDecimal finalPrice, String calculationJson) {
		if (!"DUE".equals(status)) {
			throw new IllegalStateException("Only a DUE invoice can be corrected, not " + status);
		}
		this.finalPrice = finalPrice;
		this.calculationJson = calculationJson;
	}

	void changeStatus(String status, Long actorId, Instant changedAt) {
		this.status = status;
		this.statusChangedBy = actorId;
		this.statusChangedAt = changedAt;
		this.paidAt = "PAID".equals(status) ? changedAt : null;
	}

	public Long getId() {
		return id;
	}

	public String getInvoiceNumber() {
		return invoiceNumber;
	}

	public Long getBookingId() {
		return bookingId;
	}

	public Long getUserId() {
		return userId;
	}

	public BigDecimal getFinalPrice() {
		return finalPrice;
	}

	public String getPdfFilePath() {
		return pdfFilePath;
	}

	public String getStatus() {
		return status;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public String getType() {
		return type;
	}

	public String getQrReference() {
		return qrReference;
	}

	public LocalDate getDueDate() {
		return dueDate;
	}

	public Instant getPaidAt() {
		return paidAt;
	}

	public String getCurrency() {
		return currency;
	}

	public String getCalculationJson() {
		return calculationJson;
	}

	public byte[] getPdfData() {
		return pdfData == null ? null : pdfData.clone();
	}

	public Instant getStatusChangedAt() {
		return statusChangedAt;
	}

	public Long getStatusChangedBy() {
		return statusChangedBy;
	}

}
