package com.vela;

import com.vela.entity.AuditCategory;
import com.vela.entity.AuditLog;
import com.vela.entity.AuditOperationType;
import com.vela.entity.Salon;
import com.vela.repository.AuditLogRepository;
import com.vela.repository.SalonRepository;
import com.vela.repository.UserRepository;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

import java.time.LocalDateTime;
import java.util.TimeZone;

@SpringBootApplication
@org.springframework.scheduling.annotation.EnableScheduling
public class VelamuseApplication {

	/** All timestamps are stored and sent in UTC; the app shows them in the viewer's US time zone. */
	public static final String STORAGE_TIME_ZONE = "UTC";

	static {
		TimeZone.setDefault(TimeZone.getTimeZone(STORAGE_TIME_ZONE));
	}

	public static void main(String[] args) {
		SpringApplication.run(VelamuseApplication.class, args);
	}

	@Bean
	CommandLineRunner initDatabase(UserRepository userRepository, SalonRepository salonRepository, AuditLogRepository auditLogRepository) {
		return args -> {
			try {
				userRepository.backfillActiveStatus();
				userRepository.backfillVerifiedStatus();
				userRepository.backfillCountryCode();
			} catch (Exception e) {
				System.err.println("Init database backfill warning: " + e.getMessage());
			}

			try {
				if (salonRepository.count() == 0) {
					salonRepository.save(Salon.builder()
							.name("Vela Muse Flagship Studio and Academy")
							.salonType("HYBRID")
							.address("450 Rodeo Drive, Beverly Hills, CA 90210")
							.phone("+1 (310) 555-8352")
							.active(true)
							.build());

					salonRepository.save(Salon.builder()
							.name("Vela Muse Manhattan Atelier")
							.salonType("SALON")
							.address("767 5th Ave, New York, NY 10153")
							.phone("+1 (212) 555-7389")
							.active(true)
							.build());

					salonRepository.save(Salon.builder()
							.name("Vela Muse Paris Institute and Academy")
							.salonType("ACADEMY")
							.address("18 Place Vendome, 75001 Paris, France")
							.phone("+33 1 42 68 55 00")
							.active(true)
							.build());

					System.out.println("Seeded 3 default Vela Muse studio branches!");
				}
			} catch (Exception e) {
				System.err.println("Salon seed warning: " + e.getMessage());
			}

			try {
				if (auditLogRepository.count() == 0) {
					auditLogRepository.save(AuditLog.builder()
							.operationType(AuditOperationType.CREATE)
							.category(AuditCategory.SYSTEM_GOVERNANCE)
							.action("SYSTEM_INITIALIZED")
							.description("Platform system initialization & security governance subsystems initialized")
							.actorEmail("system@velamuse.com")
							.actorName("System Master Engine")
							.actorRole("ROLE_ADMIN")
							.targetEntity("System")
							.targetName("Vela Muse Core Gateway")
							.ipAddress("127.0.0.1")
							.details("Initialized Spring Boot 3.4.1 runtime and schema validation.")
							.success(true)
							.createdAt(LocalDateTime.now().minusHours(24))
							.build());

					auditLogRepository.save(AuditLog.builder()
							.operationType(AuditOperationType.CREATE)
							.category(AuditCategory.USER_MANAGEMENT)
							.action("ROOT_ADMIN_PROVISIONED")
							.description("Root Administrator profile provisioned (admin@velamuse.com)")
							.actorEmail("admin@velamuse.com")
							.actorName("Platform Administrator")
							.actorRole("ROLE_ADMIN")
							.targetEntity("User")
							.targetId("1")
							.targetName("Platform Administrator")
							.ipAddress("192.168.0.7")
							.details("Assigned multi-role root privileges: ROLE_ADMIN, ROLE_MANAGER.")
							.success(true)
							.createdAt(LocalDateTime.now().minusHours(18))
							.build());

					auditLogRepository.save(AuditLog.builder()
							.operationType(AuditOperationType.CREATE)
							.category(AuditCategory.STUDIO_MANAGEMENT)
							.action("STUDIO_BRANCH_REGISTERED")
							.description("Registered Vela Muse Flagship Studio & Academy (Salon #1)")
							.actorEmail("admin@velamuse.com")
							.actorName("Platform Administrator")
							.actorRole("ROLE_ADMIN")
							.targetEntity("Salon")
							.targetId("1")
							.targetName("Vela Muse Flagship Studio and Academy")
							.ipAddress("192.168.0.7")
							.details("Created hybrid studio & academy facility in Beverly Hills.")
							.success(true)
							.createdAt(LocalDateTime.now().minusHours(12))
							.build());

					auditLogRepository.save(AuditLog.builder()
							.operationType(AuditOperationType.AUTH)
							.category(AuditCategory.AUTHENTICATION)
							.action("JWT_AUTH_GATEWAY_ARMED")
							.description("JWT security gateway armed with 24-hour expiration token policy")
							.actorEmail("system@velamuse.com")
							.actorName("Security Subsystem")
							.actorRole("ROLE_ADMIN")
							.targetEntity("SecurityPolicy")
							.targetName("Vela Token Policy")
							.ipAddress("127.0.0.1")
							.details("Activated BCrypt password hasher and Bearer token validator.")
							.success(true)
							.createdAt(LocalDateTime.now().minusHours(6))
							.build());

					System.out.println("Seeded 4 default Vela Muse audit records!");
				}
			} catch (Exception e) {
				System.err.println("Audit seed warning: " + e.getMessage());
			}
		};
	}
}
