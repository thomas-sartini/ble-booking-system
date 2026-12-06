package ch.hslu.blebooking.backend.resource;

import java.net.URI;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ch.hslu.blebooking.backend.common.paging.PageResult;
import ch.hslu.blebooking.backend.common.paging.Paging;

/**
 * Resource administration endpoints (FR-03.01, FR-03.02). ADMIN only; other roles get {@code 403}. There is no DELETE
 * on purpose (see {@link ResourceAdministration}). The methods are public so that the method security proxy always
 * applies.
 */
@RestController
@RequestMapping("/admin/resources")
@PreAuthorize("hasRole('ADMIN')")
class AdminResourceController {

	private final ResourceAdministration resources;

	AdminResourceController(ResourceAdministration resources) {
		this.resources = resources;
	}

	@GetMapping
	public PageResult<AdminResourceSummary> list(@RequestParam(required = false) ResourceStatus status,
			@RequestParam(required = false) String q,
			@RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "" + Paging.DEFAULT_SIZE) int size) {
		return resources.search(status, q, page, size);
	}

	@GetMapping("/{id}")
	public AdminResourceDetails get(@PathVariable long id) {
		return resources.get(id);
	}

	@PostMapping
	public ResponseEntity<AdminResourceDetails> create(@AuthenticationPrincipal Jwt jwt,
			@RequestBody ResourceRequest request) {
		AdminResourceDetails created = resources.create(Long.parseLong(jwt.getSubject()), request);
		return ResponseEntity.created(URI.create("/admin/resources/" + created.id())).body(created);
	}

	@PutMapping("/{id}")
	public AdminResourceDetails update(@AuthenticationPrincipal Jwt jwt, @PathVariable long id,
			@RequestBody ResourceRequest request) {
		return resources.update(Long.parseLong(jwt.getSubject()), id, request);
	}

	@PatchMapping("/{id}/status")
	public ResourceStatusResult updateStatus(@AuthenticationPrincipal Jwt jwt, @PathVariable long id,
			@RequestBody UpdateResourceStatusRequest request) {
		return resources.updateStatus(Long.parseLong(jwt.getSubject()), id, request);
	}

}
