package com.checkout.payments;

import com.checkout.common.AmountAllocations;
import com.checkout.common.MarketplaceData;
import com.checkout.common.Resource;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * An action of a payment, as returned by GET /payments/{id}/actions.
 */
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
public final class PaymentAction extends Resource {

    /**
     * The unique identifier of the payment action.
     * [Required]
     * Pattern: ^(act)_(\w{26})$
     * max 30 characters
     * min 30 characters
     */
    private String id;

    /**
     * The type of action.
     * [Required]
     */
    private ActionType type;

    /**
     * The date/time the action was processed.
     * [Required]
     * Format: date-time
     */
    private Instant processedOn;

    /**
     * The action amount.
     * [Required]
     */
    private Long amount;

    /**
     * Whether the action was successful.
     * [Optional]
     */
    private Boolean approved;

    /**
     * The issuer authorization code for cards. Only applicable for payins.
     * [Optional]
     */
    private String authCode;

    /**
     * The Gateway response code.
     * [Required]
     */
    private String responseCode;

    /**
     * The Gateway response summary.
     * [Optional]
     */
    private String responseSummary;

    /**
     * The authorization type. Only applicable for payins.
     * [Optional]
     */
    private AuthorizationType authorizationType;

    /**
     * Your reference for the action. Only applicable for payins.
     * [Optional]
     */
    private String reference;

    /**
     * The marketplace data of the action. Not part of the API specification.
     * [Optional]
     *
     * @deprecated Not part of the API specification. Use {@link PaymentAction#amountAllocations}
     * instead. This property will be removed in the next major version.
     */
    @Deprecated
    private MarketplaceData marketplace;

    /**
     * The sub-entities that the payment is being processed on behalf of. Only applicable for payins.
     * [Optional]
     */
    private List<AmountAllocations> amountAllocations;

    /**
     * Returns information related to the processing of the payment. Only applicable for payins.
     * [Optional]
     */
    private Processing processing;

    /**
     * The order's line item or product that is being purchased. Only applicable for payins.
     * [Optional]
     */
    private List<ProductResponse> items;

    /**
     * A set of key-value pairs that you can attach to an action. Only applicable for payins.
     * [Optional]
     */
    private Map<String, Object> metadata = new HashMap<>();

}
