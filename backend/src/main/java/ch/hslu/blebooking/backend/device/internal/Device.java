package ch.hslu.blebooking.backend.device.internal;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Maps the table device: a registered device key of one user (docs/api/ble-protocol.md §12.1). Other modules refer
 * to it only by its id. Rows are inserted by {@link DeviceRepository#insertIfAbsent}.
 */
@Entity
@Table(name = "device")
public class Device {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;
	@Column(name = "user_id")
	private Long userId;
	@Column(name = "name")
	private String name;
	/** SEC1 uncompressed public key as b64u (87 chars). */
	@Column(name = "public_key")
	private String publicKey;
	/** dkid, b64u(SHA-256(publicKey65)[0..16]). */
	@Column(name = "key_id")
	private String keyId;
	@Column(name = "created_at", insertable = false, updatable = false)
	private Instant createdAt;
	@Column(name = "revoked_at")
	private Instant revokedAt;

	protected Device() {
		// for JPA
	}

	public Long getId() {
		return id;
	}

	public Long getUserId() {
		return userId;
	}

	public String getName() {
		return name;
	}

	public String getPublicKey() {
		return publicKey;
	}

	public String getKeyId() {
		return keyId;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public Instant getRevokedAt() {
		return revokedAt;
	}

	public boolean isActive() {
		return revokedAt == null;
	}

	/** Revokes the device. A revoked device stays revoked; a second call keeps the first time. */
	public void revoke(Instant now) {
		if (revokedAt == null) {
			revokedAt = now;
		}
	}

}
