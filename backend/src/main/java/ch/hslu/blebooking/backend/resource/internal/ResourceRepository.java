package ch.hslu.blebooking.backend.resource.internal;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import ch.hslu.blebooking.backend.resource.ResourceStatus;

public interface ResourceRepository extends JpaRepository<Resource, Long> {

	List<Resource> findByStatus(ResourceStatus status);

	boolean existsByName(String name);

	Optional<Resource> findByName(String name);

	/**
	 * Locks the resource row until the end of the transaction, so two terminal registrations for the same resource
	 * run one after the other (one not-REMOVED terminal per resource, D-S8).
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT r FROM Resource r WHERE r.id = :id")
	Optional<Resource> lockById(@Param("id") long id);

}
