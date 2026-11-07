package com.vela.service.impl;

import com.vela.entity.AuditCategory;
import com.vela.entity.AuditLog;
import com.vela.entity.AuditOperationType;
import com.vela.model.response.AuditLogResponse;
import com.vela.model.response.AuditPageResponse;
import com.vela.model.response.AuditSummaryStats;
import com.vela.repository.AuditLogRepository;
import com.vela.service.AuditLogService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuditLogServiceImpl implements AuditLogService {

    private final AuditLogRepository auditLogRepository;

    @Override
    @Transactional
    public void log(
            AuditOperationType operationType,
            AuditCategory category,
            String action,
            String description,
            Long actorUserId,
            String actorEmail,
            String actorName,
            String actorRole,
            String targetEntity,
            String targetId,
            String targetName,
            String ipAddress,
            String details,
            boolean success
    ) {
        log(operationType, category, action, description, actorUserId, actorEmail, actorName, actorRole,
                targetEntity, targetId, targetName, ipAddress, null, details, success);
    }

    @Override
    @Transactional
    public void log(
            AuditOperationType operationType,
            AuditCategory category,
            String action,
            String description,
            Long actorUserId,
            String actorEmail,
            String actorName,
            String actorRole,
            String targetEntity,
            String targetId,
            String targetName,
            String ipAddress,
            String deviceName,
            String details,
            boolean success
    ) {
        try {
            // Auto-resolve device name and client IP from HTTP context if not explicitly provided
            if (deviceName == null || deviceName.trim().isEmpty() || ipAddress == null || ipAddress.trim().isEmpty()) {
                try {
                    ServletRequestAttributes attributes = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
                    if (attributes != null && attributes.getRequest() != null) {
                        HttpServletRequest request = attributes.getRequest();
                        if (deviceName == null || deviceName.trim().isEmpty()) {
                            String hdrDevice = request.getHeader("X-Device-Name");
                            if (hdrDevice != null && !hdrDevice.trim().isEmpty()) {
                                deviceName = hdrDevice.trim();
                            } else {
                                String ua = request.getHeader("User-Agent");
                                if (ua != null && !ua.trim().isEmpty()) {
                                    deviceName = ua.trim();
                                }
                            }
                        }
                        if (ipAddress == null || ipAddress.trim().isEmpty()) {
                            String forwarded = request.getHeader("X-Forwarded-For");
                            ipAddress = (forwarded != null && !forwarded.trim().isEmpty())
                                    ? forwarded.split(",")[0].trim()
                                    : request.getRemoteAddr();
                        }
                    }
                } catch (Exception ignored) {}
            }

            AuditLog auditLog = AuditLog.builder()
                    .operationType(operationType)
                    .category(category)
                    .action(action)
                    .description(description)
                    .actorUserId(actorUserId)
                    .actorEmail(actorEmail)
                    .actorName(actorName)
                    .actorRole(actorRole)
                    .targetEntity(targetEntity)
                    .targetId(targetId)
                    .targetName(targetName)
                    .ipAddress(ipAddress)
                    .deviceName(deviceName)
                    .details(details)
                    .success(success)
                    .createdAt(LocalDateTime.now())
                    .build();

            auditLogRepository.save(auditLog);
            log.info("🛡️ [AUDIT] {} - {} on [{}] by user: {}", operationType, action,
                    deviceName != null ? deviceName : "device",
                    actorEmail != null ? actorEmail : "system");
        } catch (Exception e) {
            log.error("Failed to write audit log: {}", e.getMessage(), e);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public AuditPageResponse getAuditLogs(
            String search,
            AuditOperationType operationType,
            AuditCategory category,
            Long actorUserId,
            int page,
            int size
    ) {
        Pageable pageable = PageRequest.of(Math.max(0, page), Math.max(1, size), Sort.by(Sort.Direction.DESC, "createdAt"));

        Specification<AuditLog> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();

            if (operationType != null) {
                predicates.add(cb.equal(root.get("operationType"), operationType));
            }

            if (category != null) {
                predicates.add(cb.equal(root.get("category"), category));
            }

            if (actorUserId != null) {
                predicates.add(cb.equal(root.get("actorUserId"), actorUserId));
            }

            if (search != null && !search.trim().isEmpty()) {
                String term = "%" + search.trim().toLowerCase() + "%";
                Predicate searchPred = cb.or(
                        cb.like(cb.lower(root.get("description")), term),
                        cb.like(cb.lower(root.get("action")), term),
                        cb.like(cb.lower(root.get("actorEmail")), term),
                        cb.like(cb.lower(root.get("actorName")), term),
                        cb.like(cb.lower(root.get("targetName")), term),
                        cb.like(cb.lower(root.get("deviceName")), term)
                );
                predicates.add(searchPred);
            }

            return cb.and(predicates.toArray(new Predicate[0]));
        };

        Page<AuditLog> pageResult = auditLogRepository.findAll(spec, pageable);
        List<AuditLogResponse> logs = pageResult.getContent().stream()
                .map(AuditLogResponse::fromEntity)
                .toList();

        AuditSummaryStats stats = getSummaryStats(actorUserId);

        return AuditPageResponse.builder()
                .logs(logs)
                .pageNumber(pageResult.getNumber())
                .pageSize(pageResult.getSize())
                .totalElements(pageResult.getTotalElements())
                .totalPages(pageResult.getTotalPages())
                .first(pageResult.isFirst())
                .last(pageResult.isLast())
                .hasNext(pageResult.hasNext())
                .hasPrevious(pageResult.hasPrevious())
                .summaryStats(stats)
                .build();
    }

    @Override
    @Transactional(readOnly = true)
    public AuditSummaryStats getSummaryStats(Long actorUserId) {
        long total = auditLogRepository.countTotal(actorUserId);
        long create = auditLogRepository.countByOperationType(AuditOperationType.CREATE, actorUserId);
        long update = auditLogRepository.countByOperationType(AuditOperationType.UPDATE, actorUserId);
        long delete = auditLogRepository.countByOperationType(AuditOperationType.DELETE, actorUserId);
        long auth = auditLogRepository.countByOperationType(AuditOperationType.AUTH, actorUserId);
        long security = auditLogRepository.countByOperationType(AuditOperationType.SECURITY, actorUserId);

        return AuditSummaryStats.builder()
                .totalLogs(total)
                .createCount(create)
                .updateCount(update)
                .deleteCount(delete)
                .authCount(auth)
                .securityCount(security)
                .build();
    }
}
