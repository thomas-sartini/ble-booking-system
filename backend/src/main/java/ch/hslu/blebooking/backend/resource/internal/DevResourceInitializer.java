package ch.hslu.blebooking.backend.resource.internal;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ch.hslu.blebooking.backend.resource.ResourceStatus;
import ch.hslu.blebooking.backend.resource.ResourceType;
import ch.hslu.blebooking.backend.resource.TerminalStatus;

/**
 * Creates demo resources with weekly windows (docs/api/booking-api.md, §5 "Dev seed data").
 * Only active in the "dev" profile. Idempotent: a resource is created only if none with the same name exists.
 * <p>
 * Optionally an ACTIVE BLE terminal for the "Nintendo Game Boy" with the test-vector terminal key
 * (docs/api/ble-protocol.md §17), so the check-in can be tried end to end with {@code bleref fake-terminal}. Its
 * private key is public, so this needs the separate flag {@code app.ble.seed-test-terminal}
 * ({@code APP_BLE_SEED_TEST_TERMINAL}, default {@code false}) in addition to the dev profile: Railway runs the dev
 * profile too and must never get this terminal. Created only if the resource has no ACTIVE or INACTIVE terminal.
 * A {@code @Service} because only services may use repositories (ArchitectureIT).
 */
@Service
@Profile("dev")
class DevResourceInitializer implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(DevResourceInitializer.class);

	private static final List<String> STUDENT_AND_STAFF = List.of("STUDENT", "STAFF");
	private static final List<String> STAFF_ONLY = List.of("STAFF");

	/** day_of_week values (D2): 0 = Monday ... 6 = Sunday. */
	private static final List<Integer> MON_TO_FRI = List.of(0, 1, 2, 3, 4);
	private static final List<Integer> SATURDAY = List.of(5);
	private static final List<Integer> EVERY_DAY = List.of(0, 1, 2, 3, 4, 5, 6);

	/** Resource that gets the dev terminal. */
	static final String TERMINAL_RESOURCE = "Nintendo Game Boy";

	/**
	 * Public key of the test-vector terminal ({@code keys.terminal.public_b64u} in tools/ble-ref/ble-test-vectors.json).
	 * Its private key is public test data, so this terminal is only ever seeded in the dev profile.
	 */
	static final String TEST_VECTOR_TERMINAL_PUBLIC_KEY =
			"BOd05HH_mqDOFj1SCeVrnpPJjxAoQEORRlixpcYDoZKKViNzGCoIgQwOcQLEUDAEJb_SkS94LGioqFH_OwVVlQs";

	private record Window(List<Integer> days, LocalTime start, LocalTime end, List<String> roles) {
	}

	private final ResourceRepository resourceRepository;
	private final AvailabilityRepository availabilityRepository;
	private final TerminalRepository terminalRepository;
	private final boolean seedTestTerminal;

	DevResourceInitializer(ResourceRepository resourceRepository, AvailabilityRepository availabilityRepository,
			TerminalRepository terminalRepository,
			@Value("${app.ble.seed-test-terminal:false}") boolean seedTestTerminal) {
		this.resourceRepository = resourceRepository;
		this.availabilityRepository = availabilityRepository;
		this.terminalRepository = terminalRepository;
		this.seedTestTerminal = seedTestTerminal;
	}

	@Override
	@Transactional
	public void run(ApplicationArguments args) {
		create("Cargo Bike 1", "Electric cargo bike for transporting material", "5.00", ResourceStatus.ACTIVE,
				ResourceType.MOBILE, "Building A, bike shelter",
				List.of(new Window(MON_TO_FRI, LocalTime.of(8, 0), LocalTime.of(18, 0), STUDENT_AND_STAFF)));
		create("Project Room D2.14", "Project room for up to 8 people", "0.00", ResourceStatus.ACTIVE,
				ResourceType.FIXED, "Building D, Room 2.14",
				List.of(new Window(MON_TO_FRI, LocalTime.of(7, 0), LocalTime.of(21, 0), STUDENT_AND_STAFF),
						new Window(SATURDAY, LocalTime.of(9, 0), LocalTime.of(14, 0), STUDENT_AND_STAFF)));
		create("3D Printer Lab", "Lab with 3D printers", "12.50", ResourceStatus.ACTIVE, ResourceType.FIXED,
				"Building C, Room 1.05",
				List.of(new Window(MON_TO_FRI, LocalTime.of(9, 0), LocalTime.of(17, 0), STAFF_ONLY)));
		create("Old Beamer", "Retired projector", "2.00", ResourceStatus.INACTIVE, ResourceType.MOBILE,
				"Building A, storage", List.of());
		create("Nintendo Game Boy", "Classic handheld game console for breaks and demos", "1.00",
				ResourceStatus.ACTIVE, ResourceType.MOBILE, "Building A, media lending desk",
				List.of(new Window(EVERY_DAY, LocalTime.of(7, 0), LocalTime.of(19, 0), STUDENT_AND_STAFF)));
		if (seedTestTerminal) {
			createTerminal(TERMINAL_RESOURCE, TEST_VECTOR_TERMINAL_PUBLIC_KEY);
		}
	}

	private void createTerminal(String resourceName, String publicKey) {
		Resource resource = resourceRepository.findByName(resourceName).orElse(null);
		if (resource == null) {
			return;
		}
		if (terminalRepository.existsByResourceIdAndStatusNot(resource.getId(), TerminalStatus.REMOVED)) {
			log.info("Dev terminal already exists for: {}", resourceName);
			return;
		}
		Terminal terminal = terminalRepository.save(new Terminal(resource.getId(), publicKey, TerminalStatus.ACTIVE,
				Instant.now().truncatedTo(ChronoUnit.MICROS)));
		log.warn("Created test terminal {} for: {} with the PUBLIC test-vector key (app.ble.seed-test-terminal=true). "
				+ "Never enable this outside local development.", terminal.getId(), resourceName);
	}

	private void create(String name, String description, String price, ResourceStatus status, ResourceType type,
			String position, List<Window> windows) {
		if (resourceRepository.existsByName(name)) {
			log.info("Dev resource already exists: {}", name);
			return;
		}
		Resource resource = resourceRepository.save(
				new Resource(name, description, new BigDecimal(price), status, type, position));
		for (Window window : windows) {
			for (int day : window.days()) {
				for (String role : window.roles()) {
					availabilityRepository.save(new Availability(resource.getId(), (short) day, window.start(),
							window.end(), role));
				}
			}
		}
		log.info("Created dev resource: {} ({}, {})", name, type, status);
	}

}
