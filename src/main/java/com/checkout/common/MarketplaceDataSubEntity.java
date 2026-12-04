package com.checkout.common;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * A sub-entity of the marketplace data of a payment. Not part of the API specification.
 *
 * @deprecated Not part of the API specification. Use {@link AmountAllocations} instead. This class will
 * be removed in the next major version.
 */
@Deprecated
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public final class MarketplaceDataSubEntity {

    /**
     * The id of the sub-entity.
     * [Optional]
     */
    private String id;

    /**
     * The split amount, in the minor currency unit.
     * [Optional]
     */
    private Long amount;

    /**
     * A reference you can later use to identify this split.
     * [Optional]
     */
    private String reference;

    /**
     * The commission to collect from this split.
     * [Optional]
     */
    private MarketplaceCommission commission;

    /**
     * The commission of a marketplace sub-entity. Not part of the API specification.
     *
     * @deprecated Not part of the API specification. Use {@link Commission} instead. This class will be
     * removed in the next major version.
     */
    @Deprecated
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static final class MarketplaceCommission {

        /**
         * The fixed amount of commission to collect, in the minor currency unit.
         * [Optional]
         */
        private Long amount;

        /**
         * The percentage of commission to collect.
         * [Optional]
         */
        private Double percentage;

    }
}
