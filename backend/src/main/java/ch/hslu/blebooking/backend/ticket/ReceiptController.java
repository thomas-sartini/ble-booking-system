package ch.hslu.blebooking.backend.ticket;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * POST /terminal-receipts (docs/api/ble-protocol.md §12.3). Any authenticated user may upload any receipt (courier
 * principle); the terminal signature makes it trustworthy, not the uploader.
 */
@RestController
class ReceiptController {

	private final ReceiptUpload upload;

	ReceiptController(ReceiptUpload upload) {
		this.upload = upload;
	}

	@PostMapping("/terminal-receipts")
	ReceiptUploadResponse upload(@AuthenticationPrincipal Jwt jwt, @RequestBody ReceiptUploadRequest request) {
		return upload.upload(Long.parseLong(jwt.getSubject()), request);
	}

}
