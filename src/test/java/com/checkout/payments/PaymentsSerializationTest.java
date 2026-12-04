package com.checkout.payments;

import com.checkout.GsonSerializer;
import com.checkout.common.Address;
import com.checkout.common.AmountAllocations;
import com.checkout.common.Commission;
import com.checkout.common.CountryCode;
import com.checkout.common.MarketplaceData;
import com.checkout.common.MarketplaceDataSubEntity;
import com.checkout.common.Phone;
import com.checkout.payments.request.ItemSubType;
import com.checkout.payments.request.ItemType;
import com.checkout.payments.request.PaymentCustomerRequest;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PaymentsSerializationTest {

    private final GsonSerializer serializer = new GsonSerializer();

    // CaptureRequest (POST /payments/{id}/captures)

    @Test
    void shouldSerializeEmptyCaptureRequest() {
        final String json = serializer.toJson(CaptureRequest.builder().build());

        assertEquals("{\"metadata\":{}}", json);
    }

    @Test
    void shouldRoundTripCaptureRequestWithAllProperties() {
        final CaptureRequest original = createFullCaptureRequest();

        final String json = serializer.toJson(original);
        final JsonObject wire = JsonParser.parseString(json).getAsJsonObject();
        for (final String name : new String[]{"amount", "capture_type", "reference", "customer", "description",
                "billing_descriptor", "shipping", "items", "amount_allocations", "processing", "metadata"}) {
            assertTrue(wire.has(name), name);
        }
        assertEquals("NonFinal", wire.get("capture_type").getAsString());
        assertEquals("ent_w4jelhppmfiufdnatam37wrfc4",
                wire.getAsJsonArray("amount_allocations").get(0).getAsJsonObject().get("id").getAsString());
        assertFalse(wire.has("marketplace"));

        final CaptureRequest deserialized = serializer.fromJson(json, CaptureRequest.class);

        assertEquals(original.getAmount(), deserialized.getAmount());
        assertEquals(original.getCaptureType(), deserialized.getCaptureType());
        assertEquals(original.getReference(), deserialized.getReference());
        assertEquals(original.getCustomer(), deserialized.getCustomer());
        assertEquals(original.getDescription(), deserialized.getDescription());
        assertEquals(original.getBillingDescriptor(), deserialized.getBillingDescriptor());
        assertEquals(original.getShipping(), deserialized.getShipping());
        assertEquals(original.getItems(), deserialized.getItems());
        assertEquals(original.getAmountAllocations(), deserialized.getAmountAllocations());
        assertEquals(original.getProcessing(), deserialized.getProcessing());
        assertEquals(original.getMetadata(), deserialized.getMetadata());
    }

    @Test
    @SuppressWarnings("deprecation")
    void shouldKeepSerializingDeprecatedMarketplaceInCaptureRequest() {
        final CaptureRequest request = CaptureRequest.builder()
                .marketplace(MarketplaceData.builder().subEntityId("ent_w4jelhppmfiufdnatam37wrfc4").build())
                .build();

        final String json = serializer.toJson(request);

        assertEquals("{\"marketplace\":{\"sub_entity_id\":\"ent_w4jelhppmfiufdnatam37wrfc4\"},\"metadata\":{}}", json);
        assertEquals("ent_w4jelhppmfiufdnatam37wrfc4",
                serializer.fromJson(json, CaptureRequest.class).getMarketplace().getSubEntityId());
    }

    // PaymentAction (GET /payments/{id}/actions)

    @Test
    void shouldDeserializePaymentActionWithAllProperties() {
        final String json = "{"
                + "\"id\":\"act_y3oqhf46pyzuxjbcn2giaqnb44\","
                + "\"type\":\"Authorization\","
                + "\"processed_on\":\"2018-01-17T09:30:48Z\","
                + "\"amount\":6540,"
                + "\"approved\":true,"
                + "\"auth_code\":\"643381\","
                + "\"response_code\":\"10000\","
                + "\"response_summary\":\"Approved\","
                + "\"authorization_type\":\"Estimated\","
                + "\"reference\":\"ORD-5023-4E89\","
                + "\"amount_allocations\":[{\"id\":\"ent_w4jelhppmfiufdnatam37wrfc4\",\"amount\":6540,"
                + "\"reference\":\"ORD-5023-4E89\",\"commission\":{\"amount\":1000,\"percentage\":1.125}}],"
                + "\"processing\":{\"retrieval_reference_number\":\"909913440644\","
                + "\"acquirer_reference_number\":\"24021219099007452440793\","
                + "\"acquirer_transaction_id\":\"440644309099499894406\"},"
                + "\"items\":[{\"name\":\"Kevlar batterang\",\"quantity\":2,\"unit_price\":50,"
                + "\"reference\":\"858818ac\",\"total_amount\":100}],"
                + "\"metadata\":{\"coupon_code\":\"NY2018\"},"
                + "\"_links\":{\"self\":{\"href\":\"https://api.checkout.com/payments/pay_1/actions\"}}"
                + "}";

        final PaymentAction action = serializer.fromJson(json, PaymentAction.class);

        assertEquals("act_y3oqhf46pyzuxjbcn2giaqnb44", action.getId());
        assertEquals(ActionType.AUTHORIZATION, action.getType());
        assertEquals(Instant.parse("2018-01-17T09:30:48Z"), action.getProcessedOn());
        assertEquals(6540L, action.getAmount());
        assertEquals(Boolean.TRUE, action.getApproved());
        assertEquals("643381", action.getAuthCode());
        assertEquals("10000", action.getResponseCode());
        assertEquals("Approved", action.getResponseSummary());
        assertEquals(AuthorizationType.ESTIMATED, action.getAuthorizationType());
        assertEquals("ORD-5023-4E89", action.getReference());
        assertEquals(1, action.getAmountAllocations().size());
        final AmountAllocations allocation = action.getAmountAllocations().get(0);
        assertEquals("ent_w4jelhppmfiufdnatam37wrfc4", allocation.getId());
        assertEquals(6540L, allocation.getAmount());
        assertEquals("ORD-5023-4E89", allocation.getReference());
        assertEquals(1000L, allocation.getCommission().getAmount());
        assertEquals(1.125, allocation.getCommission().getPercentage());
        assertEquals("909913440644", action.getProcessing().getRetrievalReferenceNumber());
        assertEquals("24021219099007452440793", action.getProcessing().getAcquirerReferenceNumber());
        assertEquals("440644309099499894406", action.getProcessing().getAcquirerTransactionId());
        assertEquals(1, action.getItems().size());
        final ProductResponse item = action.getItems().get(0);
        assertEquals("Kevlar batterang", item.getName());
        assertEquals(2L, item.getQuantity());
        assertEquals(50L, item.getUnitPrice());
        assertEquals("858818ac", item.getReference());
        assertEquals(100L, item.getTotalAmount());
        assertEquals("NY2018", action.getMetadata().get("coupon_code"));
        assertNotNull(action.getLink("self"));

        final PaymentAction roundTripped = serializer.fromJson(serializer.toJson(action), PaymentAction.class);
        assertEquals(action, roundTripped);
    }

    @Test
    void shouldDeserializePaymentActionsSwaggerExample() {
        // The spec example sends auth_code, response_code and the processing identifiers as JSON numbers
        // although the schema types them as strings; the SDK reads them as strings.
        final String json = "[{\"id\":\"act_fd3h6evhpn3uxdoqbuu3lqnqbm\",\"type\":\"Refund\","
                + "\"processed_on\":\"2018-01-20T10:30:48.0000000+00:00\",\"amount\":1000,\"approved\":true,"
                + "\"response_code\":10000,\"response_summary\":\"Approved\"},"
                + "{\"id\":\"act_gefycn3jcvuupboxfmqrhk2aym\",\"type\":\"Capture\","
                + "\"processed_on\":\"2018-01-17T10:30:48.0000000+00:00\",\"amount\":6540,\"approved\":true,"
                + "\"response_code\":10000,\"response_summary\":\"Approved\","
                + "\"processing\":{\"acquirer_reference_number\":2.402121909900745E+22,"
                + "\"acquirer_transaction_id\":745244079},\"metadata\":{\"shipping_ref\":\"MQIBN2\"}},"
                + "{\"id\":\"act_y3oqhf46pyzuxjbcn2giaqnb44\",\"type\":\"Authorization\","
                + "\"processed_on\":\"2018-01-17T09:30:48.0000000+00:00\",\"amount\":6540,\"approved\":true,"
                + "\"auth_code\":643381,\"response_code\":10000,\"response_summary\":\"Approved\","
                + "\"reference\":\"ORD-5023-4E89\",\"processing\":{\"retrieval_reference_number\":909913440644,"
                + "\"acquirer_transaction_id\":440644309099499900000}}]";

        final PaymentAction[] actions = serializer.fromJson(json, PaymentAction[].class);

        assertEquals(3, actions.length);
        assertEquals("act_fd3h6evhpn3uxdoqbuu3lqnqbm", actions[0].getId());
        assertEquals(ActionType.REFUND, actions[0].getType());
        assertEquals(Instant.parse("2018-01-20T10:30:48Z"), actions[0].getProcessedOn());
        assertEquals(1000L, actions[0].getAmount());
        assertEquals("10000", actions[0].getResponseCode());
        assertNull(actions[0].getProcessing());
        assertEquals(ActionType.CAPTURE, actions[1].getType());
        assertEquals("745244079", actions[1].getProcessing().getAcquirerTransactionId());
        assertEquals("MQIBN2", actions[1].getMetadata().get("shipping_ref"));
        assertEquals(ActionType.AUTHORIZATION, actions[2].getType());
        assertEquals("643381", actions[2].getAuthCode());
        assertEquals("ORD-5023-4E89", actions[2].getReference());
        assertEquals("909913440644", actions[2].getProcessing().getRetrievalReferenceNumber());
    }

    @Test
    @SuppressWarnings("deprecation")
    void shouldKeepDeserializingDeprecatedMarketplaceInPaymentAction() {
        final PaymentAction action = serializer.fromJson(
                "{\"marketplace\":{\"sub_entity_id\":\"ent_w4jelhppmfiufdnatam37wrfc4\"}}", PaymentAction.class);

        assertEquals("ent_w4jelhppmfiufdnatam37wrfc4", action.getMarketplace().getSubEntityId());
    }

    @Test
    @SuppressWarnings("deprecation")
    void shouldReadSameAllocationFromMarketplaceAndAmountAllocationsInPaymentAction() {
        final String json = "{\"id\":\"act_y3oqhf46pyzuxjbcn2giaqnb44\",\"type\":\"Authorization\","
                + "\"marketplace\":{\"sub_entity_id\":\"ent_ocw5i74vowfg2edpy66izhts2u\","
                + "\"sub_entities\":[{\"amount\":10,\"id\":\"ent_ocw5i74vowfg2edpy66izhts2u\"}]},"
                + "\"amount_allocations\":[{\"amount\":10,\"id\":\"ent_ocw5i74vowfg2edpy66izhts2u\"}]}";

        final PaymentAction action = serializer.fromJson(json, PaymentAction.class);

        final MarketplaceDataSubEntity subEntity = action.getMarketplace().getSubEntities().get(0);
        final AmountAllocations allocation = action.getAmountAllocations().get(0);
        assertEquals("ent_ocw5i74vowfg2edpy66izhts2u", action.getMarketplace().getSubEntityId());
        assertEquals(allocation.getId(), subEntity.getId());
        assertEquals(allocation.getAmount(), subEntity.getAmount());
        assertEquals(10L, allocation.getAmount());
    }

    private static CaptureRequest createFullCaptureRequest() {
        final Map<String, Object> metadata = new HashMap<>();
        metadata.put("coupon_code", "NY2018");
        final List<ProductRequest> items = Collections.singletonList(ProductRequest.builder()
                .type(ItemType.DIGITAL)
                .subType(ItemSubType.BLOCKCHAIN)
                .name("Kevlar batterang")
                .quantity(2L)
                .unitPrice(50L)
                .reference("858818ac")
                .commodityCode("DEF123")
                .unitOfMeasure("metres")
                .totalAmount(100L)
                .taxRate(2000L)
                .taxAmount(20L)
                .discountAmount(10L)
                .wxpayGoodsId("1001")
                .imageUrl("https://example.com/image.png")
                .url("https://example.com/item")
                .sku("SKU-1")
                .serviceEndsOn(LocalDate.parse("2026-12-31"))
                .purchaseCountry(CountryCode.GB)
                .foreignRetailerAmount(5L)
                .build());
        return CaptureRequest.builder()
                .amount(6540L)
                .captureType(CaptureType.NON_FINAL)
                .reference("ORD-5023-4E89")
                .customer(PaymentCustomerRequest.builder()
                        .id("cus_y3oqhf46pyzuxjbcn2giaqnb44")
                        .email("brucewayne@gmail.com")
                        .name("Bruce Wayne")
                        .taxNumber("1350693505279")
                        .phone(Phone.builder().countryCode("+1").number("415 555 2671").build())
                        .build())
                .description("Set of 3 masks")
                .billingDescriptor(BillingDescriptor.builder()
                        .name("SUPERHEROES.COM")
                        .city("GOTHAM")
                        .reference("ORD-5023-4E89")
                        .build())
                .shipping(ShippingDetails.builder()
                        .firstName("Bruce")
                        .lastName("Wayne")
                        .email("brucewayne@gmail.com")
                        .address(Address.builder()
                                .addressLine1("Checkout.com")
                                .addressLine2("90 Tottenham Court Road")
                                .city("London")
                                .state("London")
                                .zip("W1T 4TJ")
                                .country(CountryCode.GB)
                                .build())
                        .phone(Phone.builder().countryCode("+1").number("415 555 2671").build())
                        .fromAddressZip("10014")
                        .build())
                .items(items)
                .amountAllocations(Collections.singletonList(AmountAllocations.builder()
                        .id("ent_w4jelhppmfiufdnatam37wrfc4")
                        .amount(6540L)
                        .reference("ORD-5023-4E89")
                        .commission(Commission.builder().amount(1000L).percentage(1.125).build())
                        .build()))
                .processing(ProcessingSettings.builder()
                        .orderId("123456789")
                        .taxAmount(3000.0)
                        .discountAmount(0.0)
                        .dutyAmount(0.0)
                        .shippingAmount(300.0)
                        .shippingTaxAmount(100.0)
                        .build())
                .metadata(metadata)
                .build();
    }

}
