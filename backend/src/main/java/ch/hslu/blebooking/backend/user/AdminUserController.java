package ch.hslu.blebooking.backend.user;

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

/**
 * User administration (FR-01.03). ADMIN only; other roles get {@code 403}. There is no DELETE: accounts are
 * deactivated. The methods are public so that the method security proxy always applies.
 */
@RestController
@RequestMapping("/admin/users")
@PreAuthorize("hasRole('ADMIN')")
class AdminUserController {

	private final UserAdministration users;

	AdminUserController(UserAdministration users) {
		this.users = users;
	}

	@GetMapping
	public PageResult<AdminUserDto> list(@RequestParam(required = false) Role role,
			@RequestParam(required = false) AccountStatus status,
			@RequestParam(required = false) String q,
			@RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "" + Paging.DEFAULT_SIZE) int size) {
		String query = q == null || q.isBlank() ? null : q.strip();
		return users.search(new AdminUserFilter(role, status, query), page, size);
	}

	@PatchMapping("/{id}")
	public AdminUserDto update(@AuthenticationPrincipal Jwt jwt, @PathVariable long id,
			@RequestBody UpdateUserRequest request) {
		return users.update(Long.parseLong(jwt.getSubject()), id, request);
	}

}
