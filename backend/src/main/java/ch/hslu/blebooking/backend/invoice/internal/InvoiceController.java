package ch.hslu.blebooking.backend.invoice.internal;

import java.util.List;

import jakarta.validation.Valid;
import org.springframework.data.domain.Sort;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ch.hslu.blebooking.backend.common.paging.PageResult;
import ch.hslu.blebooking.backend.common.paging.Paging;
import ch.hslu.blebooking.backend.invoice.ChangeInvoiceStatusRequest;
import ch.hslu.blebooking.backend.invoice.InvoiceDto;
import ch.hslu.blebooking.backend.invoice.InvoiceStatus;

@RestController
class InvoiceController {
	private final InvoiceApplicationService service;

	InvoiceController(InvoiceApplicationService service) {
		this.service = service;
	}

	@GetMapping("/invoices")
	List<InvoiceDto> own(@AuthenticationPrincipal Jwt jwt) {
		return service.own(userId(jwt));
	}

	@GetMapping("/invoices/{id}")
	InvoiceDto get(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
		return service.findOwn(id, userId(jwt), isAdmin(jwt));
	}

	@GetMapping(value = "/invoices/{id}/pdf", produces = MediaType.APPLICATION_PDF_VALUE)
	ResponseEntity<byte[]> pdf(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
		return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
				.body(service.pdfData(id, userId(jwt), isAdmin(jwt)));
	}

	@PreAuthorize("hasRole('ADMIN')")
	@GetMapping("/admin/invoices")
	PageResult<InvoiceDto> adminList(@RequestParam(required = false) InvoiceStatus status,
			@RequestParam(required = false) Long userId, @RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "" + Paging.DEFAULT_SIZE) int size) {
		var result = service.adminList(status, userId,
				Paging.request(page, size, Sort.by(Sort.Direction.DESC, "createdAt")));
		return PageResult.of(result, entries -> entries);
	}

	@PreAuthorize("hasRole('ADMIN')")
	@PatchMapping("/admin/invoices/{id}")
	InvoiceDto changeStatus(@AuthenticationPrincipal Jwt jwt, @PathVariable long id,
			@Valid @RequestBody ChangeInvoiceStatusRequest request) {
		return service.changeStatus(id, request.status(), userId(jwt));
	}

	private static long userId(Jwt jwt) {
		return Long.parseLong(jwt.getSubject());
	}

	private static boolean isAdmin(Jwt jwt) {
		return "ADMIN".equals(jwt.getClaimAsString("role"));
	}
}
