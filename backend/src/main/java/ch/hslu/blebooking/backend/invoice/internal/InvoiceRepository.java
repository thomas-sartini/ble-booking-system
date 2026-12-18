package ch.hslu.blebooking.backend.invoice.internal;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import java.util.List;
import java.util.Optional;

public interface InvoiceRepository extends JpaRepository<Invoice, Long> {
	List<Invoice> findByUserIdOrderByCreatedAtDesc(long userId);
	Optional<Invoice> findByIdAndUserId(long id, long userId);
	Page<Invoice> findByStatusAndUserId(String status, long userId, Pageable pageable);
	Page<Invoice> findByStatus(String status, Pageable pageable);
	Page<Invoice> findByUserId(long userId, Pageable pageable);
	Optional<Invoice> findByBookingId(long bookingId);
	@org.springframework.data.jpa.repository.Query(value = "select nextval('invoice_number_seq')", nativeQuery = true)
	long nextInvoiceNumber();
}
