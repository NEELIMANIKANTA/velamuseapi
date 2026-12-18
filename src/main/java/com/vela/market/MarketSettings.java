package com.vela.market;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** One row (id 1): the Admin's marketplace settings. */
@Entity
@Table(name = "market_settings")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class MarketSettings {
    public static final long SINGLETON_ID = 1L;

    @Id
    private Long id;

    /** The platform's cut of each educator sale, in percent. */
    @Column(name = "platform_fee_percent")
    private Integer platformFeePercent;
}
