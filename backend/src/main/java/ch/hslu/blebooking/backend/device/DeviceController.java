package ch.hslu.blebooking.backend.device;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Device endpoints (docs/api/ble-protocol.md §12.1). Requires authentication; users only see and revoke their own
 * devices.
 */
@RestController
@RequestMapping("/devices")
class DeviceController {

	private final DeviceService deviceService;

	DeviceController(DeviceService deviceService) {
		this.deviceService = deviceService;
	}

	@PostMapping
	ResponseEntity<DeviceDto> register(@AuthenticationPrincipal Jwt jwt, @RequestBody RegisterDeviceRequest request) {
		RegisteredDevice result = deviceService.register(userId(jwt), request);
		// no Location header: there is no GET /devices/{id} in the contract
		return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.device());
	}

	@GetMapping
	List<DeviceDto> list(@AuthenticationPrincipal Jwt jwt) {
		return deviceService.list(userId(jwt));
	}

	@DeleteMapping("/{id}")
	ResponseEntity<Void> revoke(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
		deviceService.revoke(id, userId(jwt));
		return ResponseEntity.noContent().build();
	}

	private static long userId(Jwt jwt) {
		return Long.parseLong(jwt.getSubject());
	}

}
