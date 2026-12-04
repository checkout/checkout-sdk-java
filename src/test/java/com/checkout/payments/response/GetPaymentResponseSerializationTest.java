package com.checkout.payments.response;

import com.checkout.GsonSerializer;
import com.checkout.common.AmountAllocations;
import com.checkout.common.MarketplaceData;
import com.checkout.common.MarketplaceDataSubEntity;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class GetPaymentResponseSerializationTest {

    private final GsonSerializer serializer = new GsonSerializer();

    // GetPaymentResponse (GET /payments/{id}): deprecated marketplace next to amount_allocations

    @Test
    @SuppressWarnings("deprecation")
    void shouldReadSameAllocationFromMarketplaceAndAmountAllocations() {
        // The API still returns the former marketplace object next to amount_allocations.
        final String json = "{\"id\":\"pay_mbabizu24mvu3mela5njyhpit4\",\"amount\":10,\"currency\":\"EUR\","
                + "\"marketplace\":{\"sub_entity_id\":\"ent_ocw5i74vowfg2edpy66izhts2u\","
                + "\"sub_entities\":[{\"amount\":10,\"id\":\"ent_ocw5i74vowfg2edpy66izhts2u\"}]},"
                + "\"amount_allocations\":[{\"amount\":10,\"id\":\"ent_ocw5i74vowfg2edpy66izhts2u\"}]}";

        final GetPaymentResponse response = serializer.fromJson(json, GetPaymentResponse.class);

        final MarketplaceData marketplace = response.getMarketplace();
        assertEquals("ent_ocw5i74vowfg2edpy66izhts2u", marketplace.getSubEntityId());
        assertEquals(1, marketplace.getSubEntities().size());
        assertEquals(1, response.getAmountAllocations().size());
        final MarketplaceDataSubEntity subEntity = marketplace.getSubEntities().get(0);
        final AmountAllocations allocation = response.getAmountAllocations().get(0);
        assertEquals("ent_ocw5i74vowfg2edpy66izhts2u", allocation.getId());
        assertEquals(10L, allocation.getAmount());
        assertEquals(allocation.getId(), subEntity.getId());
        assertEquals(allocation.getAmount(), subEntity.getAmount());
        assertNull(allocation.getReference());
        assertNull(subEntity.getReference());
    }

}
