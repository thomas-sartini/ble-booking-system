package ch.hslu.blebooking.backend.auth.internal;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import ch.hslu.blebooking.backend.user.Role;

/**
 * Maps the table invitation. Open while it is neither used nor revoked nor expired.
 */
@Entity
@Table(name = "invitation")
public class Invitation {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;
	@Column(name = "email")
	private String email;
	@Column(name = "role")
	@Enumerated(EnumType.STRING)
	private Role role;
	@Column(name = "token_hash")
	private String tokenHash;
	@Column(name = "created_at", insertable = false, updatable = false)
	private Instant createdAt;
	@Column(name = "expires_at")
	private Instant expiresAt;
	@Column(name = "created_by_user_id")
	private Long createdByUserId;
	@Column(name = "used_at")
	private Instant usedAt;
	@Column(name = "revoked_at")
	private Instant revokedAt;

	protected Invitation() {
		// for JPA
	}

	Invitation(String email, Role role, String tokenHash, Instant expiresAt, Long createdByUserId) {
		this.email = email;
		this.role = role;
		this.tokenHash = tokenHash;
		this.expiresAt = expiresAt;
		this.createdByUserId = createdByUserId;
	}

	boolean isOpen(Instant now) {
		return usedAt == null && revokedAt == null && expiresAt.isAfter(now);
	}

	void markUsed(Instant at) {
		this.usedAt = at;
	}

	void revoke(Instant at) {
		this.revokedAt = at;
	}

	public Long getId() {
		return id;
	}

	public String getEmail() {
		return email;
	}

	public Role getRole() {
		return role;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public Instant getExpiresAt() {
		return expiresAt;
	}

}
