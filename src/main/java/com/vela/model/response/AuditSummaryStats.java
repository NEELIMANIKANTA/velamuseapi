package com.vela.model.response;

import lombok.*;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AuditSummaryStats {
    private long totalLogs;
    private long createCount;
    private long updateCount;
    private long deleteCount;
    private long authCount;
    private long securityCount;
}
