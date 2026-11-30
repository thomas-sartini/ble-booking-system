package ch.hslu.blebooking.backend.resource.internal;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import ch.hslu.blebooking.backend.resource.TerminalStatus;

/**
 * Maps the table terminal: a BLE terminal of one resource (docs/api/ble-protocol.md §12.4). Other modules refer to it
 * only by its id.
 */
@Entity
@Table(name = "terminal")
public class Terminal {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;
	/** Terminal identity public key, SEC1 uncompressed as b64u (87 chars). */
	@Column(name = "public_key")
	private String publicKey;
	@Column(name = "status")
	@Enumerated(EnumType.STRING)
	private TerminalStatus status;
	@Column(name = "resource_id")
	private Long resourceId;
	@Column(name = "created_at")
	private Instant createdAt;

	protected Terminal() {
		// for JPA
	}

	Terminal(long resourceId, String publicKey, TerminalStatus status, Instant createdAt) {
		this.resourceId = resourceId;
		this.publicKey = publicKey;
		this.status = status;
		this.createdAt = createdAt;
	}

	public Long getId() {
		return id;
	}

	public String getPublicKey() {
		return publicKey;
	}

	public TerminalStatus getStatus() {
		return status;
	}

	public Long getResourceId() {
		return resourceId;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	void setStatus(TerminalStatus status) {
		this.status = status;
	}

}
