package com.checkout.common;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * The marketplace data of a payment. Not part of the API specification.
 *
 * @deprecated Not part of the API specification. Use {@link AmountAllocations} instead. This class will
 * be removed in the next major version.
 */
@Deprecated
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public final class MarketplaceData {

    /**
     * The sub-entity that the payment is being processed on behalf of.
     * [Optional]
     */
    private String subEntityId;

    /**
     * The sub-entities that the payment is being processed on behalf of.
     * [Optional]
     */
    private List<MarketplaceDataSubEntity> subEntities;

}
