package ch.hslu.blebooking.backend.resource.internal;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import ch.hslu.blebooking.backend.resource.TerminalStatus;

public interface TerminalRepository extends JpaRepository<Terminal, Long> {

	/** All terminals, newest first (GET /admin/terminals). */
	List<Terminal> findAllByOrderByCreatedAtDescIdDesc();

	boolean existsByResourceIdAndStatusNot(long resourceId, TerminalStatus status);

	Optional<Terminal> findFirstByResourceIdAndStatus(long resourceId, TerminalStatus status);

}
