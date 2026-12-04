package com.checkout.payments;

import com.checkout.common.AmountAllocations;
import com.checkout.common.MarketplaceData;
import com.checkout.payments.request.PaymentCustomerRequest;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Request to capture a payment (POST /payments/{id}/captures).
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public final class CaptureRequest {

    /**
     * The amount to capture. If not specified, the full payment amount will be captured.
     * [Optional]
     * Format: int64
     * min 0
     * max 9999999999
     */
    private Long amount;

    /**
     * The type of capture. If set to Final, the remaining available-to-capture balance will be voided.
     * [Optional]
     */
    private CaptureType captureType;

    /**
     * A reference you can later use to identify this capture request. For Amex, the string limit is 30 characters.
     * [Optional]
     * max 80 characters
     */
    private String reference;

    /**
     * The customer's details. Required if source.type is tamara.
     * [Optional]
     */
    private PaymentCustomerRequest customer;

    /**
     * A description of the payment.
     * [Optional]
     * max 100 characters
     */
    private String description;

    /**
     * An optional description that is displayed on the customer's statement identifying a purchase.
     * [Optional]
     */
    private BillingDescriptor billingDescriptor;

    /**
     * The shipping details.
     * [Optional]
     */
    private ShippingDetails shipping;

    /**
     * The order's line items.
     * [Optional]
     */
    private List<ProductRequest> items;

    /**
     * The marketplace data of the capture. Not part of the API specification.
     * [Optional]
     *
     * @deprecated Not part of the API specification. Use {@link CaptureRequest#amountAllocations}
     * instead. This property will be removed in the next major version.
     */
    @Deprecated
    private MarketplaceData marketplace;

    /**
     * The sub-entities that the payment is being processed on behalf of.
     * [Optional]
     */
    private List<AmountAllocations> amountAllocations;

    /**
     * Use the processing object to influence or override the data sent during card processing.
     * [Optional]
     */
    private ProcessingSettings processing;

    /**
     * A set of key-value pairs to attach to the authorization request. You can use this to store additional
     * information in a structured format. The metadata object only supports primitive data types. Objects and
     * arrays are not supported.
     * [Optional]
     */
    @Builder.Default
    private Map<String, Object> metadata = new HashMap<>();

}
