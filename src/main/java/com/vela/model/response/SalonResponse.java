package com.vela.model.response;

import com.vela.entity.Salon;
import lombok.*;

import java.time.LocalDateTime;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SalonResponse {

    private Long salonId;
    private String name;
    private String salonType;
    private String address;
    private String phone;
    private String imageUrl;
    private Double latitude;
    private Double longitude;
    private String timeZone;
    private boolean active;
    private LocalDateTime createdAt;
    private long memberCount;

    public static SalonResponse fromEntity(Salon salon) {
        if (salon == null) return null;
        return SalonResponse.builder()
                .salonId(salon.getSalonId())
                .name(salon.getName())
                .salonType(salon.getSalonType() != null ? salon.getSalonType() : "SALON")
                .address(salon.getAddress())
                .phone(salon.getPhone())
                .imageUrl(salon.getImageUrl())
                .latitude(salon.getLatitude())
                .longitude(salon.getLongitude())
                .timeZone(com.vela.config.UsTimeZones.orDefault(salon.getTimeZone()))
                .active(salon.isActive())
                .createdAt(salon.getCreatedAt())
                .memberCount(0)
                .build();
    }

    public static SalonResponse fromEntity(Salon salon, long memberCount) {
        if (salon == null) return null;
        return SalonResponse.builder()
                .salonId(salon.getSalonId())
                .name(salon.getName())
                .salonType(salon.getSalonType() != null ? salon.getSalonType() : "SALON")
                .address(salon.getAddress())
                .phone(salon.getPhone())
                .imageUrl(salon.getImageUrl())
                .latitude(salon.getLatitude())
                .longitude(salon.getLongitude())
                .timeZone(com.vela.config.UsTimeZones.orDefault(salon.getTimeZone()))
                .active(salon.isActive())
                .createdAt(salon.getCreatedAt())
                .memberCount(memberCount)
                .build();
    }
}
